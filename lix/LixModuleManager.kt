package com.example.llama

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Lix capability packs are declarative knowledge, not executable code.
 * They can be installed/removed without replacing the APK. Native features still require
 * a reviewed app update; this manager never executes downloaded code.
 */
object LixModuleManager {
    private const val PREFS = "lix_module_manager"
    private const val CATALOG_ASSET = "lix/modules/catalog.json"
    private const val CATALOG_URL = "https://raw.githubusercontent.com/fedeerichiano02-hub/Lix/lix-rapid-autonomous/lix/modules/catalog.json"
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    data class Module(val id: String, val title: String, val description: String, val prompt: String)

    private fun parse(raw: String): List<Module> {
        val a = JSONArray(raw)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Module(o.getString("id"), o.getString("title"), o.optString("description"), o.optString("prompt"))
        }
    }

    fun catalog(context: Context): List<Module> {
        val cached = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("catalog", null)
        if (!cached.isNullOrBlank()) return runCatching { parse(cached) }.getOrElse { bundled(context) }
        return bundled(context)
    }

    private fun bundled(context: Context): List<Module> =
        context.assets.open(CATALOG_ASSET).bufferedReader().use { parse(it.readText()) }

    fun refresh(context: Context, callback: (Result<Int>) -> Unit = {}) {
        val app = context.applicationContext
        executor.execute {
            val result = runCatching {
                val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 9000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) error("Catálogo HTTP $code")
                    val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val modules = parse(raw)
                    require(modules.isNotEmpty()) { "El catálogo está vacío." }
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("catalog", raw).apply()
                    modules.size
                } finally { conn.disconnect() }
            }
            main.post { callback(result) }
        }
    }

    fun install(context: Context, id: String): Boolean {
        val module = catalog(context).firstOrNull { it.id == id } ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val installed = try { JSONArray(prefs.getString("installed", "[]")) } catch (_: Exception) { JSONArray() }
        val ids = (0 until installed.length()).map { installed.optString(it) }.toMutableSet()
        ids.add(module.id)
        val out = JSONArray()
        ids.sorted().forEach { out.put(it) }
        prefs.edit().putString("installed", out.toString()).apply()
        return true
    }

    fun uninstall(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val installed = try { JSONArray(prefs.getString("installed", "[]")) } catch (_: Exception) { JSONArray() }
        val out = JSONArray()
        for (i in 0 until installed.length()) if (installed.optString(i) != id) out.put(installed.optString(i))
        prefs.edit().putString("installed", out.toString()).apply()
    }

    fun activeInstructions(context: Context): String {
        val selected = installedIds(context)
        if (selected.isEmpty()) return ""
        return catalog(context).filter { it.id in selected }
            .joinToString("\n") { "- ${it.title}: ${it.prompt}" }
            .take(5000)
    }

    fun show(context: Context) {
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 16, 22, 12) }
        root.addView(TextView(context).apply {
            text = "MÓDULOS DE LIX\nInstalá e instalá paquetes de conocimiento sin descargar otra APK."
            textSize = 16f
            setPadding(0, 0, 0, 14)
        })
        val scroll = ScrollView(context)
        val items = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            items.removeAllViews()
            catalog(context).forEach { module ->
                val active = module.id in installedIds(context)
                items.addView(TextView(context).apply {
                    text = (if (active) "✓ " else "+ ") + module.title + "\n" + module.description +
                        "\n" + if (active) "Tocá para desinstalar" else "Tocá para instalar"
                    textSize = 14f
                    setPadding(14, 13, 14, 13)
                    setOnClickListener {
                        if (active) uninstall(context, module.id) else install(context, module.id)
                        render()
                        Toast.makeText(context, if (active) "Módulo desinstalado." else "Módulo instalado en la memoria de Lix.", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
        render()
        scroll.addView(items)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        AlertDialog.Builder(context)
            .setTitle("🧬 Evolución de Lix")
            .setView(root)
            .setNeutralButton("Actualizar catálogo") { _, _ ->
                refresh(context) { result ->
                    Toast.makeText(context, result.fold({ "Catálogo actualizado: $it módulos." }, { "No se pudo actualizar: ${it.message}" }), Toast.LENGTH_LONG).show()
                }
            }
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun installedIds(context: Context): Set<String> {
        val a = try { JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("installed", "[]")) } catch (_: Exception) { JSONArray() }
        return (0 until a.length()).map { a.optString(it) }.toSet()
    }
}
