package com.example.llama

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** In-app importer and offline searchable library. */
class LixLibraryActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var documentsPanel: LinearLayout
    private lateinit var resultsPanel: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var languageInput: EditText
    private lateinit var topicInput: EditText
    private lateinit var importButton: TextView
    private var importing = false
    private var pendingIncludeModel = false

    private val saveExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) exportLibrary(uri, pendingIncludeModel)
    }

    private val openFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
        }
        if (uris.isNotEmpty()) importFiles(uris)
    }

    private val dp: (Int) -> Int
        get() = { value -> (value * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshDocuments()
    }

    private fun panel(color: Int, border: Int = Color.rgb(39, 78, 100)) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), border)
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(5, 9, 17), Color.rgb(8, 16, 28), Color.rgb(11, 10, 24))
            )
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleBox.addView(TextView(this).apply {
            text = "BIBLIOTECA LIX"
            textSize = 19f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(226, 247, 255))
            setTypeface(typeface, Typeface.BOLD)
        })
        titleBox.addView(TextView(this).apply {
            text = "CONOCIMIENTO PRIVADO · SIN CONEXIÓN"
            textSize = 9f
            letterSpacing = 0.09f
            setTextColor(Color.rgb(66, 198, 232))
        })
        header.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(chip("EXPORTAR") { startExport() })
        header.addView(chip("VOLVER") { finish() })
        root.addView(header)

        status = TextView(this).apply {
            text = "Los archivos que importes quedarán guardados dentro de Lix."
            textSize = 11f
            setTextColor(Color.rgb(177, 205, 220))
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = panel(Color.rgb(10, 21, 33))
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12)
            bottomMargin = dp(10)
        })

        languageInput = field("Idioma (auto, es, en, pt…)")
        topicInput = field("Tema (general, Godot, programación…)")
        root.addView(languageInput, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(7) })
        root.addView(topicInput, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(9) })

        importButton = chip("＋  IMPORTAR ARCHIVOS") {
            if (!importing) openFiles.launch(arrayOf("*/*"))
        }.apply {
            textSize = 12f
            setTextColor(Color.rgb(4, 19, 27))
            background = panel(Color.rgb(71, 214, 244), Color.rgb(102, 232, 255))
        }
        root.addView(importButton, LinearLayout.LayoutParams(-1, dp(48)).apply {
            bottomMargin = dp(16)
        })

        root.addView(label("BUSCAR EN TU BIBLIOTECA"))
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchInput = field("Preguntá por un tema o concepto…")
        searchRow.addView(searchInput, LinearLayout.LayoutParams(0, dp(48), 1f))
        searchRow.addView(chip("BUSCAR") { runSearch() }, LinearLayout.LayoutParams(dp(86), dp(48)).apply {
            marginStart = dp(7)
        })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(7)
            bottomMargin = dp(15)
        })

        val scroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_NEVER }
        val sections = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sections.addView(label("ARCHIVOS GUARDADOS"))
        documentsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, dp(16))
        }
        sections.addView(documentsPanel)
        sections.addView(label("RESULTADOS DE CONSULTA"))
        resultsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(7), 0, dp(24))
        }
        sections.addView(resultsPanel)
        scroll.addView(sections)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun field(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            textSize = 12f
            setSingleLine(true)
            setTextColor(Color.rgb(230, 242, 250))
            setHintTextColor(Color.rgb(111, 137, 155))
            setPadding(dp(13), 0, dp(13), 0)
            background = panel(Color.rgb(10, 19, 31))
        }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 10f
        letterSpacing = 0.11f
        setTextColor(Color.rgb(68, 197, 232))
        setTypeface(typeface, Typeface.BOLD)
    }

    private fun chip(text: String, action: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 10f
        gravity = Gravity.CENTER
        letterSpacing = 0.06f
        setTextColor(Color.rgb(111, 223, 249))
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = panel(Color.rgb(10, 25, 39))
        setOnClickListener { action() }
    }

    private fun startExport() {
        val includeModel = CheckBox(this).apply {
            text = "Incluir el modelo Qwen (archivo grande)"
            textSize = 12f
            setTextColor(Color.rgb(208, 229, 240))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Exportar biblioteca de Lix")
            .setMessage("Se guardará un ZIP con los archivos originales y sus categorías. También podés incluir el modelo local para trasladarlo a una PC.")
            .setView(includeModel)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Crear ZIP") { _, _ ->
                pendingIncludeModel = includeModel.isChecked
                saveExport.launch("Lix_Biblioteca.zip")
            }
            .show()
    }

    private fun exportLibrary(destination: Uri, includeModel: Boolean) {
        status.text = "Preparando archivo de exportación…"
        lifecycleScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    LixLibraryStore.exportArchive(this@LixLibraryActivity, destination, includeModel)
                }
                status.text = "Exportación completa: $count archivo(s) original(es)" +
                    if (includeModel) " y modelo Qwen." else "."
            } catch (error: Exception) {
                status.text = "No se pudo exportar: ${error.message ?: "error desconocido"}"
            }
        }
    }

    private fun importFiles(uris: List<Uri>) {
        if (importing) return
        importing = true
        importButton.isEnabled = false
        val language = languageInput.text.toString().trim().ifBlank { "auto" }
        val topic = topicInput.text.toString().trim().ifBlank { "general" }
        status.text = "Importando ${uris.size} archivo(s)…"
        lifecycleScope.launch {
            var successes = 0
            val errors = mutableListOf<String>()
            for ((index, uri) in uris.withIndex()) {
                status.text = "Procesando archivo ${index + 1} de ${uris.size}…"
                val result = withContext(Dispatchers.IO) {
                    LixLibraryStore.importDocument(this@LixLibraryActivity, uri, language, topic)
                }
                if (result.success) successes++ else errors += result.message
                refreshDocuments(updateStatus = false)
            }
            importing = false
            importButton.isEnabled = true
            refreshDocuments(updateStatus = false)
            status.text = if (errors.isEmpty()) {
                "¡Listo! Ya tengo los archivos guardados e indexados. Estoy preparado para consultarlos."
            } else {
                "$successes de ${uris.size} archivo(s) quedaron listos. ${errors.joinToString(" · ")}"
            }
            Toast.makeText(this@LixLibraryActivity, status.text, Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshDocuments(updateStatus: Boolean = true) {
        lifecycleScope.launch {
            val docs = withContext(Dispatchers.IO) { LixLibraryStore.listDocuments(this@LixLibraryActivity) }
            documentsPanel.removeAllViews()
            if (docs.isEmpty()) {
                documentsPanel.addView(info("Todavía no importaste archivos."))
                return@launch
            }
            val readyCount = docs.count { it.status == "ready" }
            status.text = "$readyCount archivo(s) listos · ${docs.size} registro(s) en la biblioteca"
            docs.forEach { document ->
                val card = LinearLayout(this@LixLibraryActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(13), dp(11), dp(13), dp(11))
                    background = panel(Color.rgb(11, 20, 32))
                }
                card.addView(TextView(this@LixLibraryActivity).apply {
                    text = document.title
                    textSize = 13f
                    setTextColor(Color.rgb(221, 240, 250))
                    setTypeface(typeface, Typeface.BOLD)
                })
                card.addView(TextView(this@LixLibraryActivity).apply {
                    text = if (document.status == "ready") {
                        ".${document.extension} · ${document.language} · ${document.topic} · ${document.extractedChars} caracteres"
                    } else {
                        "No indexado · ${document.error}"
                    }
                    textSize = 10f
                    setTextColor(if (document.status == "ready") Color.rgb(114, 182, 202) else Color.rgb(240, 160, 135))
                    setPadding(0, dp(4), 0, dp(5))
                })
                card.addView(chip("ELIMINAR") { confirmDelete(document) })
                documentsPanel.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8)
                })
            }
        }
    }

    private fun confirmDelete(document: LixLibraryStore.Document) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Eliminar archivo")
            .setMessage("¿Querés eliminar ${document.title} de la biblioteca de Lix?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                lifecycleScope.launch {
                    val removed = withContext(Dispatchers.IO) {
                        LixLibraryStore.deleteDocument(this@LixLibraryActivity, document.id)
                    }
                    status.text = if (removed) "Archivo eliminado de la biblioteca." else "No se pudo eliminar el archivo."
                    refreshDocuments()
                }
            }
            .show()
    }

    private fun runSearch() {
        val query = searchInput.text.toString().trim()
        if (query.isBlank()) {
            Toast.makeText(this, "Escribí qué querés buscar.", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Buscando en los archivos instalados…"
        lifecycleScope.launch {
            val hits = withContext(Dispatchers.IO) {
                LixLibraryStore.search(this@LixLibraryActivity, query, 10)
            }
            resultsPanel.removeAllViews()
            if (hits.isEmpty()) {
                resultsPanel.addView(info("No encontré fragmentos relacionados. Probá con otras palabras."))
            } else {
                hits.forEach { hit ->
                    val card = LinearLayout(this@LixLibraryActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(13), dp(11), dp(13), dp(11))
                        background = panel(Color.rgb(11, 20, 32))
                    }
                    card.addView(TextView(this@LixLibraryActivity).apply {
                        text = hit.title
                        textSize = 12f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(Color.rgb(105, 220, 248))
                    })
                    card.addView(TextView(this@LixLibraryActivity).apply {
                        text = hit.content
                        textSize = 12f
                        setTextColor(Color.rgb(208, 226, 238))
                        setPadding(0, dp(6), 0, 0)
                    })
                    resultsPanel.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                        bottomMargin = dp(8)
                    })
                }
                status.text = "Encontré ${hits.size} fragmento(s) en tu biblioteca local."
            }
        }
    }

    private fun info(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(Color.rgb(151, 172, 188))
        setPadding(dp(4), dp(7), dp(4), dp(12))
    }
}
