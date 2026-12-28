package com.example.llama

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast

/** Offline procedural character generator. The GDScript source is bundled in the APK. */
object LixTextTo3D {
    private const val GENERATOR_PATH = "addons/lix/LixProceduralModelFactory.gd"
    private const val ASSET_PATH = "godot/addons/lix/LixProceduralModelFactory.gd"

    fun isRequest(prompt: String): Boolean {
        val q = prompt.lowercase()
        val has3d = q.contains("3d") || q.contains("tres dimensiones") || q.contains("modelo")
        val create = listOf("crea", "creá", "crear", "hacé", "hace", "hacer", "generá", "genera", "generar", "modelá", "modela").any { q.contains(it) }
        return has3d && create
    }

    fun start(activity: Activity, prompt: String) {
        if (!LixProjectManager.hasAuthorizedProject(activity)) {
            AlertDialog.Builder(activity).setTitle("Generador 3D local")
                .setMessage("Primero autorizá una carpeta de proyecto Godot. Lix instalará ahí el generador procedural incluido en la aplicación, sin Meshy ni internet.")
                .setPositiveButton("Abrir herramientas") { _, _ -> LixFeatureHub.show(activity) }
                .setNegativeButton("Cerrar", null).show()
            return
        }

        val source = try {
            activity.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (error: Exception) {
            Toast.makeText(activity, "No se encontró el motor 3D incluido: ${error.message}", Toast.LENGTH_LONG).show()
            return
        }
        if (source.isBlank()) {
            Toast.makeText(activity, "El archivo del motor 3D está vacío.", Toast.LENGTH_LONG).show()
            return
        }

        val saved = LixProjectManager.writeAuthorizedFile(activity, GENERATOR_PATH, source)
        val verified = saved && LixProjectManager.readAuthorizedFile(activity, GENERATOR_PATH, source.length + 64)?.trim() == source.trim()
        if (!verified) {
            Toast.makeText(activity, "No pude escribir o verificar el generador en el proyecto Godot.", Toast.LENGTH_LONG).show()
            return
        }

        val kind = characterKind(prompt)
        val scene = """[gd_scene load_steps=2 format=3]

[ext_resource type="Script" path="res://$GENERATOR_PATH" id="1"]

[node name="LixGeneratedCharacter" type="Node3D"]
script = ExtResource("1")
character_type = "$kind"
"""
        val scenePath = "LixGeneratedCharacter.tscn"
        val sceneSaved = LixProjectManager.writeAuthorizedFile(activity, scenePath, scene)
        val sceneVerified = sceneSaved && LixProjectManager.readAuthorizedFile(activity, scenePath, scene.length + 64)?.trim() == scene.trim()
        val message = if (sceneVerified) {
            "Motor procedural instalado y verificado. Escena: res://$scenePath. Perfil: $kind. Genera un personaje modular low-poly con piezas articuladas y movimiento procedural. Funciona localmente en Godot."
        } else {
            "El motor quedó instalado y verificado en res://$GENERATOR_PATH, pero no pude crear la escena automáticamente."
        }
        AlertDialog.Builder(activity).setTitle(if (sceneVerified) "Generador 3D local instalado" else "Generador 3D instalado parcialmente")
            .setMessage(message + "\n\nPedido: " + prompt.take(240)).setPositiveButton("Cerrar", null).show()
    }

    private fun characterKind(prompt: String): String {
        val q = prompt.lowercase()
        return when {
            listOf("infectado", "zombi", "zombie", "mutante").any { q.contains(it) } -> "infected"
            listOf("robot", "androide", "mecánico", "mecanico").any { q.contains(it) } -> "robot"
            listOf("soldado", "militar", "ejército", "ejercito", "táctico", "tactico").any { q.contains(it) } -> "soldier"
            else -> "civilian"
        }
    }
}
