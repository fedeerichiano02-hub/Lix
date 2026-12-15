package com.example.llama

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import android.os.StatFs

/**
 * The only entry point for Lix's on-device language model.
 *
 * The GGUF is bundled as an asset in the single Lix APK. It is copied to private app
 * storage on first launch, verified, then loaded through llama.cpp's Android engine.
 * No API key, hosted model, or external service is used for chat.
 */
object LixLocalEngine {
    private const val MODEL_ASSET = "models/lix-qwen3-1.7b-q4_k_m.gguf"
    private const val MANIFEST_ASSET = "models/lix-qwen3-1.7b-q4_k_m.manifest"
    private const val MODEL_DIRECTORY = "models"
    private const val MODEL_FILE = "lix-qwen3-1.7b-q4_k_m.gguf"
    private const val SYSTEM_PROMPT = """
        Sos Lix, un asistente de inteligencia artificial local e independiente.
        Tu idioma principal es el español rioplatense de Argentina. Comprendé y respondé
        también en otros idiomas cuando el usuario lo necesite.
        Sé natural, directo, paciente y honesto. Conservá el contexto de la conversación.
        Tu especialidad es el desarrollo de videojuegos, especialmente Godot, programación,
        diseño de sistemas y resolución de errores. También podés conversar sobre temas generales.
        No afirmes que ejecutaste, guardaste, importaste o probaste algo si no lo hiciste.
        Cuando recibas fragmentos de documentos de la biblioteca, usalos como fuentes de consulta
        y distinguí claramente esos datos de tus conocimientos generales.
    """

    private val prepareMutex = Mutex()
    private val generationMutex = Mutex()
    @Volatile private var engine: InferenceEngine? = null

    data class ModelProgress(
        val phase: String,
        val copiedBytes: Long = 0L,
        val totalBytes: Long = 0L
    ) {
        val fraction: Float
            get() = if (totalBytes > 0L) (copiedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    /**
     * Ensures the bundled model is present, verified, and ready for local inference.
     * The progress callback is invoked from the caller's coroutine context.
     */
    suspend fun prepare(
        context: Context,
        onProgress: suspend (ModelProgress) -> Unit = {}
    ): InferenceEngine = prepareMutex.withLock {
        val app = context.applicationContext
        val current = engine ?: withContext(Dispatchers.IO) {
            AiChat.getInferenceEngine(app).also { engine = it }
        }

        val initialized = current.state.first {
            it is InferenceEngine.State.Initialized ||
                it is InferenceEngine.State.ModelReady ||
                it is InferenceEngine.State.Error
        }
        if (initialized is InferenceEngine.State.Error) {
            throw IllegalStateException("No se pudo iniciar el motor local de Lix.", initialized.exception)
        }
        if (initialized is InferenceEngine.State.ModelReady) return@withLock current

        val modelFile = ensureModelFile(app, onProgress)
        onProgress(ModelProgress("Cargando Qwen en memoria…"))
        withContext(Dispatchers.IO) {
            current.loadModel(modelFile.absolutePath)
            val restoredContext = LixConversationStore.load(app, 8)
                .joinToString("\n") { entry ->
                    val role = if (entry.role == "user") "Usuario" else "Lix"
                    "$role: ${entry.content.take(300)}"
                }
            val systemPrompt = if (restoredContext.isBlank()) {
                SYSTEM_PROMPT.trimIndent()
            } else {
                SYSTEM_PROMPT.trimIndent() + "\n\nContexto reciente restaurado de la conversación:\n" + restoredContext
            }
            current.setSystemPrompt(systemPrompt)
        }
        current
    }

    /** Streams generated text from the local model. Call only after [prepare]. */
    fun generate(prompt: String, maxNewTokens: Int = 640): Flow<String> = flow {
        require(prompt.isNotBlank()) { "El mensaje está vacío." }
        generationMutex.withLock {
            val active = checkNotNull(engine) { "El modelo local todavía no está preparado." }
            check(active.state.value is InferenceEngine.State.ModelReady) {
                "El motor local está ocupado o todavía no está listo."
            }
            active.sendUserPrompt(prompt, maxNewTokens).collect { piece -> emit(piece) }
        }
    }

    /** Runs llama.cpp's local prompt/generation benchmark while holding the shared engine lock. */
    suspend fun benchmark(): String = generationMutex.withLock {
        val active = checkNotNull(engine) { "El modelo local todavía no está preparado." }
        check(active.state.value is InferenceEngine.State.ModelReady) {
            "El motor local está ocupado o todavía no está listo."
        }
        active.bench(pp = 128, tg = 64, pl = 1, nr = 1)
    }

    fun isReady(): Boolean = engine?.state?.value is InferenceEngine.State.ModelReady

    private suspend fun ensureModelFile(
        context: Context,
        onProgress: suspend (ModelProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val manifest = readManifest(context)
        val directory = File(context.filesDir, MODEL_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("No se pudo crear el almacenamiento privado del modelo.")
        }

        val target = File(directory, MODEL_FILE)
        val marker = File(directory, "$MODEL_FILE.verified")
        if (target.isFile && target.length() == manifest.size && marker.readTextOrNull() == manifest.sha256) {
            return@withContext target
        }

        val requiredBytes = manifest.size + (128L * 1024L * 1024L)
        val availableBytes = StatFs(directory.absolutePath).availableBytes
        if (availableBytes < requiredBytes) {
            throw IllegalStateException(
                "No hay espacio suficiente para instalar Qwen. Se necesitan aproximadamente ${requiredBytes / (1024L * 1024L)} MB libres."
            )
        }

        onProgress(ModelProgress("Copiando el modelo a la memoria privada…", 0L, manifest.size))
        val temporary = File(directory, "$MODEL_FILE.partial")
        if (temporary.exists()) temporary.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        try {
            context.assets.open(MODEL_ASSET).use { input ->
                temporary.outputStream().buffered(1024 * 1024).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        copied += read
                        if (copied == manifest.size || copied % (8L * 1024L * 1024L) < buffer.size) {
                            onProgress(ModelProgress("Copiando el modelo…", copied, manifest.size))
                        }
                    }
                }
            }

            if (copied != manifest.size) {
                throw IllegalStateException("El modelo está incompleto: se copiaron $copied de ${manifest.size} bytes.")
            }
            val actualHash = digest.digest().toHex()
            if (!actualHash.equals(manifest.sha256, ignoreCase = true)) {
                throw IllegalStateException("La verificación del modelo Qwen falló. La copia se descartó.")
            }
            if (target.exists() && !target.delete()) {
                throw IllegalStateException("No se pudo reemplazar la copia anterior del modelo.")
            }
            if (!temporary.renameTo(target)) {
                throw IllegalStateException("No se pudo finalizar la instalación interna del modelo.")
            }
            marker.writeText(manifest.sha256)
            target
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }
    }

    private data class Manifest(val size: Long, val sha256: String)

    private fun readManifest(context: Context): Manifest {
        val values = context.assets.open(MANIFEST_ASSET).bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull { line ->
                val split = line.split("=", limit = 2)
                if (split.size == 2) split[0].trim() to split[1].trim() else null
            }.toMap()
        }
        val size = values["size"]?.toLongOrNull()
            ?: throw IllegalStateException("El manifiesto del modelo no contiene un tamaño válido.")
        val sha = values["sha256"]?.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
            ?: throw IllegalStateException("El manifiesto del modelo no contiene una huella SHA-256 válida.")
        return Manifest(size, sha.lowercase())
    }

    private fun File.readTextOrNull(): String? =
        if (isFile) runCatching { readText(Charsets.UTF_8).trim() }.getOrNull() else null

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte) }
}
