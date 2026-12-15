package com.example.llama

import android.content.Context
import android.content.Intent

/** Opens the real Godot tools screen instead of showing disconnected demo controls. */
object LixFeatureHub {
    fun show(context: Context) {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
