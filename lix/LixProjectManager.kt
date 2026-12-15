package com.example.llama

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.security.MessageDigest
import java.util.Locale

/** Godot workspace bridge. The user explicitly authorizes a project folder through SAF. */
object LixProjectManager {
    data class ProjectSnapshot(val projectFile: String, val scripts: List<String>, val scenes: List<String>, val assets: List<String>, val other: List<String>)

    fun hasAuthorizedProject(context: Context): Boolean = context.getSharedPreferences("lix", Context.MODE_PRIVATE).getString(LixAutomation.PREF_TREE_URI, null) != null

    fun writeAuthorizedFile(context: Context, relativePath: String, content: String): Boolean {
        val tree = treeUri(context) ?: return false
        return try {
            val parts = safeParts(relativePath); if (parts.isEmpty()) return false
            var parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            for (part in parts.dropLast(1)) {
                parent = findChild(context, tree, parent, part, true)
                    ?: DocumentsContract.createDocument(
                        context.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, part
                    ) ?: return false
            }
            val name = parts.last()
            var file = findChild(context, tree, parent, name, false)
            if (file == null) file = DocumentsContract.createDocument(context.contentResolver, parent, mimeFor(name), name)
            if (file == null) return false
            context.contentResolver.openOutputStream(file, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) } ?: return false
            true
        } catch (_: Exception) { false }
    }

    fun readAuthorizedFile(context: Context, relativePath: String, maxChars: Int = 12000): String? {
        val tree = treeUri(context) ?: return null
        return try {
            val parts = safeParts(relativePath); if (parts.isEmpty()) return null
            var current = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            for (index in parts.indices) {
                val part = parts[index]
                current = findChild(context, tree, current, part, index < parts.lastIndex) ?: return null
            }
            context.contentResolver.openInputStream(current)?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(maxChars) }
        } catch (_: Exception) { null }
    }

    /** Copies a selected binary asset into the authorized project's res://assets folder and verifies the saved bytes. */
    fun importAuthorizedAsset(context: Context, sourceUri: Uri): String? {
        val tree = treeUri(context) ?: return null
        val originalName = context.contentResolver.query(
            sourceUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.takeIf { it.isNotBlank() } ?: "asset_${System.currentTimeMillis()}"
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
            .ifBlank { "asset_${System.currentTimeMillis()}" }

        return try {
            var parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            val folder = "assets"
            parent = findChild(context, tree, parent, folder, true)
                ?: DocumentsContract.createDocument(
                    context.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, folder
                ) ?: return null

            val dot = safeName.lastIndexOf('.')
            val baseName = if (dot > 0) safeName.substring(0, dot) else safeName
            val extension = if (dot > 0) safeName.substring(dot) else ""
            var uniqueName = safeName
            var suffix = 2
            while (findChild(context, tree, parent, uniqueName, false) != null && suffix < 1000) {
                uniqueName = "${baseName}_${suffix}${extension}"
                suffix++
            }
            if (suffix >= 1000) return null
            val mime = context.contentResolver.getType(sourceUri) ?: mimeFor(uniqueName)
            val destination = DocumentsContract.createDocument(context.contentResolver, parent, mime, uniqueName)
                ?: return null

            val sourceDigest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                context.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        sourceDigest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                } ?: return null
            } ?: return null

            val savedDigest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(destination)?.use { saved ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = saved.read(buffer)
                    if (count < 0) break
                    savedDigest.update(buffer, 0, count)
                }
            } ?: return null

            if (!MessageDigest.isEqual(sourceDigest.digest(), savedDigest.digest())) return null
            "$folder/$uniqueName"
        } catch (_: Exception) {
            null
        }
    }

    /** Reads the project configuration and a prompt-relevant subset of existing scripts/scenes. */
    fun detailedSnapshotForPrompt(
        context: Context,
        userPrompt: String,
        maxChars: Int = 5800
    ): String {
        val snapshot = scanAuthorizedProject(context)
            ?: return "No hay un proyecto Godot autorizado."
        val output = StringBuilder("GODOT WORKSPACE ACTIVO\n")
        if (snapshot.projectFile.isNotBlank()) {
            output.append("project.godot:\n")
                .append(readAuthorizedFile(context, snapshot.projectFile, 1500).orEmpty())
                .append("\n")
        }
        output.append("Scripts disponibles:\n").append(snapshot.scripts.take(20).joinToString("\n"))
            .append("\nEscenas y recursos:\n").append(snapshot.scenes.take(20).joinToString("\n"))
            .append("\nAssets:\n").append(snapshot.assets.take(12).joinToString("\n"))

        val terms = Regex("[\\p{L}\\p{N}_]{3,}")
            .findAll(userPrompt.lowercase(Locale.ROOT))
            .map { it.value }
            .distinct()
            .take(12)
            .toList()
        val candidates = (snapshot.scripts + snapshot.scenes).distinct()
            .sortedByDescending { path -> terms.count { term -> path.lowercase(Locale.ROOT).contains(term) } }
            .take(8)

        for (path in candidates) {
            if (output.length >= maxChars - 100) break
            val remaining = maxChars - output.length
            val content = readAuthorizedFile(context, path, minOf(900, remaining - 80)).orEmpty()
            if (content.isNotBlank()) {
                output.append("\n\nARCHIVO EXISTENTE: ").append(path).append("\n")
                    .append(content)
            }
        }
        return output.toString().take(maxChars)
    }

    fun scanAuthorizedProject(context: Context, maxEntries: Int = 120): ProjectSnapshot? {
        val tree = treeUri(context) ?: return null
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val scripts = mutableListOf<String>(); val scenes = mutableListOf<String>(); val assets = mutableListOf<String>(); val other = mutableListOf<String>()
        val queue = ArrayDeque<Pair<Uri, String>>(); queue.add(root to "")
        while (queue.isNotEmpty() && scripts.size + scenes.size + assets.size + other.size < maxEntries) {
            val (parent, prefix) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
            context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID); val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME); val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (c.moveToNext() && scripts.size + scenes.size + assets.size + other.size < maxEntries) {
                    val name = c.getString(nameCol); val id = c.getString(idCol); val mime = c.getString(mimeCol); val rel = if (prefix.isBlank()) name else "$prefix/$name"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) queue.add(DocumentsContract.buildDocumentUriUsingTree(tree, id) to rel)
                    else when {
                        name.equals("project.godot", true) -> other += rel
                        name.endsWith(".gd", true) || name.endsWith(".gdshader", true) -> scripts += rel
                        name.endsWith(".tscn", true) || name.endsWith(".tres", true) -> scenes += rel
                        name.endsWith(".glb", true) || name.endsWith(".gltf", true) || name.endsWith(".png", true) || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> assets += rel
                        else -> other += rel
                    }
                }
            }
        }
        return ProjectSnapshot(other.firstOrNull { it.equals("project.godot", true) } ?: "", scripts, scenes, assets, other.take(30))
    }

    fun snapshotForPrompt(context: Context): String {
        val s = scanAuthorizedProject(context) ?: return "No hay un proyecto Godot autorizado."
        val project = if (s.projectFile.isBlank()) "" else readAuthorizedFile(context, s.projectFile, 5000).orEmpty()
        return buildString {
            append("GODOT WORKSPACE ACTIVO\n")
            append("project.godot:\n").append(project).append("\n")
            append("Scripts:\n").append(s.scripts.take(30).joinToString("\n")).append("\n")
            append("Escenas:\n").append(s.scenes.take(30).joinToString("\n")).append("\n")
            append("Assets:\n").append(s.assets.take(30).joinToString("\n"))
        }.take(12000)
    }

    private fun treeUri(context: Context): Uri? = context.getSharedPreferences("lix", Context.MODE_PRIVATE).getString(LixAutomation.PREF_TREE_URI, null)?.let(Uri::parse)
    private fun safeParts(path: String) = path.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }

    private fun findChild(context: Context, tree: Uri, parent: Uri, name: String, directory: Boolean): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID); val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME); val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (c.moveToNext()) if (c.getString(nameCol).equals(name, true)) {
                val mime = c.getString(mimeCol)
                if (!directory || mime == DocumentsContract.Document.MIME_TYPE_DIR) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(idCol))
            }
        }
        return null
    }

    private fun mimeFor(name: String): String = when {
        name.lowercase(Locale.ROOT).endsWith(".json") -> "application/json"
        name.lowercase(Locale.ROOT).endsWith(".gd") || name.lowercase(Locale.ROOT).endsWith(".tscn") || name.lowercase(Locale.ROOT).endsWith(".tres") -> "text/plain"
        else -> "text/plain"
    }
}
