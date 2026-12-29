package com.example.llama

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import java.io.File

/**
 * Local Qwen runtime. The GGUF is bundled in the APK and copied once to private storage.
 * No cloud API key or external inference service is required for chat.
 */
object LixModelRouter {
    private const val MODEL_ASSET = "models/lix-qwen3-1.7b-q4_k_m.gguf"
    private const val MODEL_FILE = "lix-qwen3-1.7b-q4_k_m.gguf"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    @Volatile private var engine: InferenceEngine? = null
    @Volatile private var loading = false
    private val waiters = mutableListOf<(Result<Unit>) -> Unit>()

    data class Config(val endpoint: String, val model: String, val apiKey: String)

    // Kept for compatibility with older settings screens; local Qwen does not use these values.
    fun getConfig(context: Context): Config {
        val p = context.getSharedPreferences("lix_model_router", Context.MODE_PRIVATE)
        return Config(p.getString("endpoint", "") ?: "", p.getString("model", "Qwen3-1.7B local") ?: "", "")
    }

    fun saveConfig(context: Context, endpoint: String, model: String, apiKey: String) {
        // Local-first mode intentionally does not persist cloud credentials.
        require(model.isNotBlank()) { "Ingresá un nombre de modelo." }
    }

    fun initialize(context: Context, callback: (Result<Unit>) -> Unit = {}) {
        if (engine != null) {
            main.post { callback(Result.success(Unit)) }
            return
        }
        synchronized(lock) {
            waiters.add(callback)
            if (loading) return
            loading = true
        }
        val app = context.applicationContext
        scope.launch {
            val result = runCatching {
                val inference = AiChat.getInferenceEngine(app)
                val modelFile = File(app.filesDir, "models/$MODEL_FILE")
                if (!modelFile.exists() || modelFile.length() == 0L) {
                    modelFile.parentFile?.mkdirs()
                    app.assets.open(MODEL_ASSET).use { input ->
                        modelFile.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
                    }
                }
                require(modelFile.exists() && modelFile.length() > 100_000_000L) {
                    "El archivo local de Qwen está incompleto."
                }
                inference.loadModel(modelFile.absolutePath)
                engine = inference
            }
            val callbacks = synchronized(lock) {
                loading = false
                waiters.toList().also { waiters.clear() }
            }
            main.post { callbacks.forEach { it(result) } }
        }
    }

    fun isReady(): Boolean = engine != null

    fun needsWebSearch(prompt: String): Boolean {
        val q = prompt.lowercase(java.util.Locale.ROOT)
        val triggers = listOf("buscá", "busca", "googleá", "googlea", "investigá", "investiga",
            "en internet", "navegá", "navega", "últimas noticias", "ultimas noticias",
            "noticias de hoy", "hoy", "actualmente", "actualizado", "precio actual",
            "cotización", "cotizacion", "clima", "pronóstico", "pronostico")
        return triggers.any { q.contains(it) }
    }

    fun askStream(
        context: Context,
        prompt: String,
        onToken: (String) -> Unit,
        onComplete: (Result<String>) -> Unit
    ) {
        if (prompt.isBlank()) {
            onComplete(Result.failure(IllegalArgumentException("Escribí un mensaje.")))
            return
        }
        initialize(context) { initialized ->
            if (initialized.isFailure) {
                onComplete(Result.failure(initialized.exceptionOrNull() ?: IllegalStateException("No se pudo cargar Qwen.")))
                return@initialize
            }
            scope.launch {
                val result = runCatching {
                    val output = StringBuilder()
                    val active = engine ?: error("El motor Qwen no está disponible.")
                    val webContext = if (needsWebSearch(prompt)) {
                        runCatching { LixWebSearch.searchBlocking(prompt) }
                            .getOrElse { "La búsqueda web falló: ${it.message ?: "sin detalles"}" }
                    } else ""
                    val moduleContext = runCatching { LixModuleManager.activeInstructions(context) }.getOrDefault("")
                    val basePrompt = if (moduleContext.isNotBlank()) {
                        "CAPACIDADES INSTALADAS EN LIX:\\n$moduleContext\\n\\nCONSULTA DEL USUARIO: $prompt"
                    } else prompt
                    val enrichedPrompt = if (webContext.isNotBlank()) {
                        "Respondé usando estos resultados web. Diferenciá datos confirmados de inferencias y citá los enlaces.\\n\\nCONSULTA: $basePrompt\\n\\nRESULTADOS WEB:\\n$webContext"
                    } else basePrompt
                    active.sendUserPrompt(enrichedPrompt).collect { token ->
                        output.append(token)
                        main.post { onToken(token) }
                    }
                    output.toString()
                }
                main.post { onComplete(result) }
            }
        }
    }
}
