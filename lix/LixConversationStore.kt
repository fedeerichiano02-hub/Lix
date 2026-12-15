package com.example.llama

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Small persistent transcript store, separate from Lix's explicit long-term memory. */
object LixConversationStore {
    data class Entry(val role: String, val content: String, val createdAt: Long)

    private const val PREFS = "lix_conversation"
    private const val KEY_MESSAGES = "messages"
    private const val MAX_MESSAGES = 120

    @Synchronized
    fun load(context: Context, limit: Int = MAX_MESSAGES): List<Entry> {
        val source = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MESSAGES, "[]"))
        }.getOrDefault(JSONArray())
        val result = ArrayList<Entry>(minOf(source.length(), limit))
        val start = (source.length() - limit).coerceAtLeast(0)
        for (i in start until source.length()) {
            val item = source.optJSONObject(i) ?: continue
            val role = item.optString("role")
            if (role != "user" && role != "assistant") continue
            result += Entry(role, item.optString("content"), item.optLong("createdAt"))
        }
        return result
    }

    @Synchronized
    fun append(context: Context, role: String, content: String) {
        require(role == "user" || role == "assistant")
        if (content.isBlank()) return
        val all = runCatching {
            JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MESSAGES, "[]"))
        }.getOrDefault(JSONArray())
        all.put(JSONObject()
            .put("role", role)
            .put("content", content)
            .put("createdAt", System.currentTimeMillis()))
        val trimmed = JSONArray()
        val start = (all.length() - MAX_MESSAGES).coerceAtLeast(0)
        for (i in start until all.length()) trimmed.put(all.getJSONObject(i))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MESSAGES, trimmed.toString()).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_MESSAGES).apply()
    }
}
