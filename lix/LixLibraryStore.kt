package com.example.llama

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Html
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Private, offline document library for Lix.
 * Originals remain in filesDir; extracted text is chunked and indexed with SQLite FTS4.
 */
object LixLibraryStore {
    private const val DATABASE_NAME = "lix_library.db"
    private const val DATABASE_VERSION = 1
    private const val MAX_FILE_BYTES = 256L * 1024L * 1024L
    private const val MAX_EXTRACTED_CHARS = 8_000_000
    private const val CHUNK_CHARS = 1100
    private const val CHUNK_OVERLAP = 180
    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "markdown", "json", "jsonl", "csv", "html", "htm", "xml",
        "gd", "tscn", "tres", "gdshader", "gdextension", "godot", "cfg", "ini",
        "yaml", "yml", "toml", "properties", "py", "kt", "java", "c", "cpp",
        "h", "hpp", "js", "ts", "css", "sql", "log", "sh", "gradle", "kts"
    )

    data class Document(
        val id: String,
        val title: String,
        val extension: String,
        val language: String,
        val topic: String,
        val importedAt: Long,
        val sizeBytes: Long,
        val extractedChars: Int,
        val status: String,
        val error: String
    )

    data class ImportResult(
        val success: Boolean,
        val document: Document?,
        val message: String
    )

    data class SearchHit(
        val documentId: String,
        val title: String,
        val language: String,
        val topic: String,
        val content: String
    )

    private class LibraryDb(context: Context) : SQLiteOpenHelper(
        context.applicationContext,
        DATABASE_NAME,
        null,
        DATABASE_VERSION
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE documents (
                    id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    file_path TEXT NOT NULL,
                    extension TEXT NOT NULL,
                    language TEXT NOT NULL,
                    topic TEXT NOT NULL,
                    imported_at INTEGER NOT NULL,
                    size_bytes INTEGER NOT NULL,
                    sha256 TEXT NOT NULL,
                    extracted_chars INTEGER NOT NULL,
                    status TEXT NOT NULL,
                    error TEXT NOT NULL
                )""".trimIndent()
            )
            db.execSQL("CREATE INDEX documents_sha256_idx ON documents(sha256)")
            db.execSQL(
                "CREATE VIRTUAL TABLE library_chunks USING fts4(document_id UNINDEXED, title, body, tokenize=unicode61)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Migrations must be explicit so a library upgrade never silently deletes user files.
        }
    }

    @Volatile private var helper: LibraryDb? = null

    private fun database(context: Context): SQLiteDatabase {
        val instance = helper ?: synchronized(this) {
            helper ?: LibraryDb(context).also { helper = it }
        }
        return instance.writableDatabase
    }

    suspend fun importDocument(
        context: Context,
        uri: Uri,
        language: String = "auto",
        topic: String = "general"
    ): ImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val originalName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.takeIf { it.isNotBlank() }
            ?: "documento-importado"
        val extension = originalName.substringAfterLast('.', "").lowercase()
        val supported = TEXT_EXTENSIONS + setOf("pdf", "docx", "zip")
        if (extension !in supported) {
            return@withContext ImportResult(
                false, null,
                "Formato .$extension no compatible todavía. Se admiten TXT, MD, JSON, CSV, HTML, XML, PDF y DOCX."
            )
        }

        val directory = File(context.filesDir, "library/originals")
        if (!directory.exists() && !directory.mkdirs()) {
            return@withContext ImportResult(false, null, "No se pudo crear la biblioteca privada.")
        }

        val id = UUID.randomUUID().toString()
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(90).ifBlank { "documento" }
        val target = File(directory, "${id}_$safeName")
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L

        try {
            val input = resolver.openInputStream(uri)
                ?: return@withContext ImportResult(false, null, "Android no pudo abrir el archivo seleccionado.")
            input.use { source ->
                FileOutputStream(target).buffered(256 * 1024).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > MAX_FILE_BYTES) {
                            throw IllegalArgumentException("El archivo supera el límite de 256 MB por documento.")
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
        } catch (error: Exception) {
            target.delete()
            return@withContext ImportResult(false, null, error.message ?: "No se pudo copiar el archivo.")
        }

        val sha256 = digest.digest().toHex()
        val db = database(context)
        val duplicateId = db.rawQuery(
            "SELECT id FROM documents WHERE sha256 = ? AND status = 'ready' LIMIT 1",
            arrayOf(sha256)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        if (duplicateId != null) {
            target.delete()
            val existing = getDocument(context, duplicateId)
            return@withContext ImportResult(true, existing, "Ese archivo ya estaba importado y listo en la biblioteca.")
        }

        val extracted = try {
            extractText(context, target, extension)
                .replace('\u0000', ' ')
                .replace(Regex("[ \\t]+"), " ")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
                .take(MAX_EXTRACTED_CHARS)
        } catch (error: Exception) {
            val failed = Document(
                id, originalName, extension, language, topic,
                System.currentTimeMillis(), size, 0, "failed",
                error.message ?: "No se pudo extraer texto."
            )
            saveDocument(db, failed, target.absolutePath, sha256, emptyList())
            return@withContext ImportResult(false, failed, failed.error)
        }

        if (extracted.isBlank()) {
            val failed = Document(
                id, originalName, extension, language, topic,
                System.currentTimeMillis(), size, 0, "failed",
                "El archivo no contiene texto seleccionable para indexar."
            )
            saveDocument(db, failed, target.absolutePath, sha256, emptyList())
            return@withContext ImportResult(false, failed, failed.error)
        }

        val chunks = splitIntoChunks(extracted)
        val document = Document(
            id, originalName, extension, language, topic,
            System.currentTimeMillis(), size, extracted.length, "ready", ""
        )
        saveDocument(db, document, target.absolutePath, sha256, chunks)
        ImportResult(true, document, "¡Listo! El archivo quedó guardado e indexado en la memoria de Lix.")
    }

    private fun saveDocument(
        db: SQLiteDatabase,
        document: Document,
        path: String,
        sha256: String,
        chunks: List<String>
    ) {
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("id", document.id)
                put("title", document.title)
                put("file_path", path)
                put("extension", document.extension)
                put("language", document.language)
                put("topic", document.topic)
                put("imported_at", document.importedAt)
                put("size_bytes", document.sizeBytes)
                put("sha256", sha256)
                put("extracted_chars", document.extractedChars)
                put("status", document.status)
                put("error", document.error)
            }
            db.insertOrThrow("documents", null, values)
            chunks.forEach { chunk ->
                db.insertOrThrow(
                    "library_chunks",
                    null,
                    ContentValues().apply {
                        put("document_id", document.id)
                        put("title", document.title)
                        put("body", chunk)
                    }
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listDocuments(context: Context): List<Document> {
        val result = mutableListOf<Document>()
        database(context).query(
            "documents",
            arrayOf("id", "title", "extension", "language", "topic", "imported_at",
                "size_bytes", "extracted_chars", "status", "error"),
            null, null, null, null, "imported_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += Document(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getLong(5),
                    cursor.getLong(6), cursor.getInt(7), cursor.getString(8), cursor.getString(9)
                )
            }
        }
        return result
    }

    fun getDocument(context: Context, id: String): Document? =
        listDocuments(context).firstOrNull { it.id == id }

    fun search(context: Context, query: String, limit: Int = 5): List<SearchHit> {
        val terms = Regex("[\\p{L}\\p{N}_]{2,}")
            .findAll(query.lowercase())
            .map { it.value }
            .distinct()
            .take(12)
            .toList()
        if (terms.isEmpty()) return emptyList()
        val match = terms.joinToString(" OR ") { "\"$it\"" }
        val result = mutableListOf<SearchHit>()
        database(context).rawQuery(
            """SELECT library_chunks.document_id, library_chunks.title, library_chunks.body, d.language, d.topic
               FROM library_chunks
               JOIN documents AS d ON d.id = library_chunks.document_id
               WHERE library_chunks MATCH ? AND d.status = 'ready'
               LIMIT ?""".trimIndent(),
            arrayOf(match, limit.coerceIn(1, 12).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += SearchHit(
                    cursor.getString(0), cursor.getString(1), cursor.getString(3),
                    cursor.getString(4), cursor.getString(2)
                )
            }
        }
        return result
    }

    fun contextForPrompt(context: Context, query: String, maxChars: Int = 4200): String {
        val hits = search(context, query, 5)
        if (hits.isEmpty()) return ""
        val builder = StringBuilder("Fragmentos encontrados en la biblioteca local de Lix:\n")
        for (hit in hits) {
            if (builder.length >= maxChars) break
            builder.append("\n[Fuente: ").append(hit.title)
                .append(" | idioma: ").append(hit.language)
                .append(" | tema: ").append(hit.topic).append("]\n")
                .append(hit.content).append('\n')
        }
        return builder.toString().take(maxChars)
    }

    fun deleteDocument(context: Context, id: String): Boolean {
        val db = database(context)
        val path = db.rawQuery(
            "SELECT file_path FROM documents WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: return false
        db.beginTransaction()
        try {
            db.delete("library_chunks", "document_id = ?", arrayOf(id))
            db.delete("documents", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        File(path).delete()
        return true
    }

    /**
     * Exports all original documents and a manifest to one ZIP archive.
     * Optionally includes the locally installed Qwen GGUF for future PC migration.
     */
    fun exportArchive(context: Context, destination: Uri, includeModel: Boolean): Int {
        val docs = listDocuments(context).filter { it.status == "ready" }
        val model = File(context.filesDir, "models/lix-qwen3-1.7b-q4_k_m.gguf")
        if (includeModel && !model.isFile) {
            throw IllegalStateException("El modelo Qwen todavía no está instalado en el almacenamiento privado de Lix.")
        }
        val output = context.contentResolver.openOutputStream(destination)
            ?: throw IllegalStateException("Android no pudo crear el archivo de exportación.")
        var exported = 0
        ZipOutputStream(output.buffered(256 * 1024)).use { zip ->
            val manifest = JSONObject()
                .put("format", "lix-library-export")
                .put("version", 1)
                .put("createdAt", System.currentTimeMillis())
            val entries = org.json.JSONArray()

            for (document in docs) {
                val record = database(context).rawQuery(
                    "SELECT file_path, sha256 FROM documents WHERE id = ? LIMIT 1",
                    arrayOf(document.id)
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) to cursor.getString(1) else null
                } ?: throw IllegalStateException("Falta el registro del archivo ${document.title}.")

                val original = File(record.first)
                if (!original.isFile) {
                    throw IllegalStateException("No se encuentra el original de ${document.title}; exportación cancelada.")
                }
                val safeName = document.title.replace(Regex("[^A-Za-z0-9._-]"), "_").take(90)
                zip.putNextEntry(ZipEntry("library/originals/${document.id}_$safeName"))
                original.inputStream().buffered(256 * 1024).use { it.copyTo(zip, 256 * 1024) }
                zip.closeEntry()

                entries.put(JSONObject()
                    .put("id", document.id)
                    .put("name", document.title)
                    .put("extension", document.extension)
                    .put("language", document.language)
                    .put("topic", document.topic)
                    .put("sha256", record.second)
                    .put("sizeBytes", document.sizeBytes))
                exported++
            }

            manifest.put("documents", entries)
            manifest.put("modelIncluded", includeModel && model.isFile)
            zip.putNextEntry(ZipEntry("library_manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            if (includeModel) {
                if (!model.isFile) {
                    throw IllegalStateException("El modelo Qwen todavía no está instalado en el almacenamiento privado de Lix.")
                }
                zip.putNextEntry(ZipEntry("model/Qwen3-1.7B-Q4_K_M.gguf"))
                model.inputStream().buffered(1024 * 1024).use { it.copyTo(zip, 1024 * 1024) }
                zip.closeEntry()
            }
            zip.finish()
        }
        return exported
    }

    private fun extractText(context: Context, file: File, extension: String): String = when (extension) {
        "pdf" -> {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val stripper = PDFTextStripper()
                val output = StringBuilder()
                for (page in 1..document.numberOfPages) {
                    stripper.startPage = page
                    stripper.endPage = page
                    val pageText = stripper.getText(document)
                    val remaining = MAX_EXTRACTED_CHARS - output.length
                    if (remaining <= 0) break
                    output.append(pageText.take(remaining))
                    if (output.length >= MAX_EXTRACTED_CHARS) break
                }
                output.toString()
            }
        }
        "docx" -> extractDocx(file)
        "zip" -> extractZip(file)
        "html", "htm" -> Html.fromHtml(readTextLimited(file), Html.FROM_HTML_MODE_COMPACT).toString()
        "xml" -> extractXml(file)
        else -> readTextLimited(file)
    }

    private fun readTextLimited(file: File, maxChars: Int = MAX_EXTRACTED_CHARS): String =
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val output = StringBuilder(minOf(maxChars, 64 * 1024))
            val buffer = CharArray(8192)
            while (output.length < maxChars) {
                val count = reader.read(buffer, 0, minOf(buffer.size, maxChars - output.length))
                if (count <= 0) break
                output.append(buffer, 0, count)
            }
            output.toString().removePrefix("\uFEFF")
        }

    private fun extractZip(file: File): String {
        val output = StringBuilder()
        ZipFile(file).use { archive ->
            val entries = archive.entries()
            var processed = 0
            while (entries.hasMoreElements() && processed < 120 && output.length < MAX_EXTRACTED_CHARS) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val extension = entry.name.substringAfterLast('.', "").lowercase()
                if (extension !in TEXT_EXTENSIONS) continue

                output.append("\n\n--- ").append(entry.name.take(180)).append(" ---\n")
                val remaining = MAX_EXTRACTED_CHARS - output.length
                val reader = archive.getInputStream(entry).bufferedReader(Charsets.UTF_8)
                reader.use {
                    val buffer = CharArray(8192)
                    var left = remaining
                    while (left > 0) {
                        val count = it.read(buffer, 0, minOf(buffer.size, left))
                        if (count <= 0) break
                        output.append(buffer, 0, count)
                        left -= count
                    }
                }
                processed++
            }
        }
        return output.toString()
    }

    private fun extractDocx(file: File): String {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml")
                ?: throw IllegalArgumentException("El DOCX no contiene word/document.xml.")
            return zip.getInputStream(entry).use { parseXmlText(it) }
        }
    }

    private fun extractXml(file: File): String =
        file.inputStream().use { parseXmlText(it) }

    private fun parseXmlText(input: InputStream): String {
        val parser = Xml.newPullParser()
        parser.setInput(input, "UTF-8")
        val text = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && text.length < MAX_EXTRACTED_CHARS) {
            when (event) {
                XmlPullParser.TEXT -> {
                    val remaining = MAX_EXTRACTED_CHARS - text.length
                    text.append(parser.text.take(remaining)).append(' ')
                }
                XmlPullParser.END_TAG -> if (parser.name == "p" || parser.name == "row") text.append('\n')
            }
            event = parser.next()
        }
        return text.toString()
    }

    private fun splitIntoChunks(text: String): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(text.length, start + CHUNK_CHARS)
            if (end < text.length) {
                val boundary = text.lastIndexOf('\n', end)
                if (boundary > start + CHUNK_CHARS / 2) end = boundary
            }
            val chunk = text.substring(start, end).trim()
            if (chunk.isNotEmpty()) chunks += chunk
            if (end >= text.length) break
            start = (end - CHUNK_OVERLAP).coerceAtLeast(start + 1)
        }
        return chunks
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte) }
}
