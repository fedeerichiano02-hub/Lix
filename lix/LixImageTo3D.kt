package com.example.llama

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri

/** Image-to-3D remains offline-only; never uploads a user's image to a cloud provider. */
object LixImageTo3D {
    fun isRequest(prompt: String): Boolean {
        val q = prompt.lowercase()
        return q.contains("3d") && listOf("imagen", "foto", "fotografía").any { q.contains(it) }
    }

    fun start(activity: Activity, imageUri: Uri, prompt: String) {
        AlertDialog.Builder(activity).setTitle("Conversión de imagen a 3D")
            .setMessage("El motor local de reconstrucción de imagen a malla todavía no está integrado. Lix no enviará tu imagen a Meshy ni a otro servicio externo. Podés generar geometría procedural desde texto.")
            .setPositiveButton("Entendido", null).show()
    }
}
