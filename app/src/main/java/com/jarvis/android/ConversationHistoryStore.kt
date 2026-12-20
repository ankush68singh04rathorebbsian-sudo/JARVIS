package com.jarvis.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class JarvisChatTurn(
    val role: String,
    val text: String
)

internal object ConversationHistoryStore {
    private const val PREFS = "jarvis_local_history"
    private const val DATA = "encrypted_history"
    private const val IV = "history_iv"
    private const val MAX_TURNS = 40

    fun load(context: Context): List<JarvisChatTurn> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(DATA, null) ?: return emptyList()
        val iv = prefs.getString(IV, null) ?: return emptyList()
        val raw = ProviderConfigStore.decryptLocal(encrypted, iv) ?: return emptyList()
        return runCatching {
            val json = JSONArray(raw)
            (0 until json.length()).mapNotNull { index ->
                val item = json.optJSONObject(index) ?: return@mapNotNull null
                val role = item.optString("role")
                val text = item.optString("text")
                if (role !in setOf("user", "assistant") || text.isBlank()) null
                else JarvisChatTurn(role, text)
            }.takeLast(MAX_TURNS)
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, turns: List<JarvisChatTurn>) {
        val json = JSONArray()
        turns.takeLast(MAX_TURNS).forEach { turn ->
            json.put(JSONObject().put("role", turn.role).put("text", turn.text))
        }
        val (encrypted, iv) = ProviderConfigStore.encryptLocal(json.toString())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(DATA, encrypted)
            .putString(IV, iv)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
