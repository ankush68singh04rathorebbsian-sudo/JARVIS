package com.jarvis.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.jarvis.android.actioncore.Mode
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GeminiKeySlot(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val secret: String,
    val enabled: Boolean = true
)

data class GeminiProviderSettings(
    val keys: List<GeminiKeySlot> = emptyList(),
    val models: List<String> = DEFAULT_MODELS,
    val selectedModel: String = DEFAULT_MODELS.first(),
    val keyFailoverEnabled: Boolean = true,
    val modelFailoverEnabled: Boolean = true,
    val cooldownSeconds: Long = 60,
    val autoSpeakResponses: Boolean = true,
    val defaultAgentMode: String = Mode.DRY_RUN.id,
    val maxAgentTurns: Int = 100,
    val agentTimeoutSeconds: Int = 600,
    val visionEnabled: Boolean = false,
    val selectedVoiceName: String = "",
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val plainLanguageOnly: Boolean = true
) {
    companion object {
        const val MAX_ALLOWED_TURNS = 1000
        const val MAX_ALLOWED_TIMEOUT_SECONDS = 1800
        val DEFAULT_MODELS = listOf(
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite"
        )
    }
}

/**
 * Encrypted provider configuration and shared Android Keystore AES-256-GCM helper.
 * Public visibility allows the Capacitor bridge plugin to store state encrypted at rest.
 */
object ProviderConfigStore {
    private const val PREFS = "jarvis_provider_config"
    private const val DATA = "encrypted_settings"
    private const val IV = "settings_iv"
    private const val KEY_ALIAS = "jarvis_provider_config_aes_v1"
    private const val KEYSTORE = "AndroidKeyStore"

    fun load(context: Context): GeminiProviderSettings {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ciphertext = prefs.getString(DATA, null)
        val iv = prefs.getString(IV, null)
        if (ciphertext != null && iv != null) {
            val decoded = decryptLocal(ciphertext, iv)
            if (decoded != null) {
                return runCatching { decodeJson(decoded) }.getOrElse { GeminiProviderSettings() }
            }
        }

        // One-time migration from the original single-key foundation.
        val legacy = SecureKeyStore.read(context)
        if (!legacy.isNullOrBlank()) {
            val migrated = GeminiProviderSettings(
                keys = listOf(GeminiKeySlot(label = "Key 1", secret = legacy))
            )
            save(context, migrated)
            SecureKeyStore.clear(context)
            return migrated
        }
        return GeminiProviderSettings()
    }

    fun encryptLocal(value: String): Pair<String, String> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(encrypted, Base64.NO_WRAP) to
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
    }

    fun decryptLocal(ciphertext: String, iv: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
        )
        String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
    }.getOrNull()

    fun save(context: Context, settings: GeminiProviderSettings) {
        val json = encodeJson(settings)
        val (encrypted, iv) = encryptLocal(json)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(DATA, encrypted)
            .putString(IV, iv)
            .apply()
    }

    internal fun encodeJson(settings: GeminiProviderSettings): String {
        val keys = JSONArray()
        settings.keys.forEach { slot ->
            keys.put(
                JSONObject()
                    .put("id", slot.id)
                    .put("label", slot.label.trim().ifBlank { "Key" })
                    .put("secret", slot.secret)
                    .put("enabled", slot.enabled)
            )
        }
        val models = JSONArray()
        settings.models.forEach(models::put)
        return JSONObject()
            .put("keys", keys)
            .put("models", models)
            .put("selectedModel", settings.selectedModel)
            .put("keyFailoverEnabled", settings.keyFailoverEnabled)
            .put("modelFailoverEnabled", settings.modelFailoverEnabled)
            .put("cooldownSeconds", settings.cooldownSeconds.coerceIn(10, 86_400))
            .put("autoSpeakResponses", settings.autoSpeakResponses)
            .put("defaultAgentMode", Mode.of(settings.defaultAgentMode).id)
            .put("maxAgentTurns", settings.maxAgentTurns.coerceIn(5, GeminiProviderSettings.MAX_ALLOWED_TURNS))
            .put("agentTimeoutSeconds", settings.agentTimeoutSeconds.coerceIn(60, GeminiProviderSettings.MAX_ALLOWED_TIMEOUT_SECONDS))
            .put("visionEnabled", settings.visionEnabled)
            .put("selectedVoiceName", settings.selectedVoiceName)
            .put("speechRate", settings.speechRate.coerceIn(0.75f, 1.4f).toDouble())
            .put("speechPitch", settings.speechPitch.coerceIn(0.75f, 1.3f).toDouble())
            .put("plainLanguageOnly", settings.plainLanguageOnly)
            .toString()
    }

    internal fun decodeJson(raw: String): GeminiProviderSettings {
        val root = JSONObject(raw)
        val keysJson = root.optJSONArray("keys") ?: JSONArray()
        val seenSecrets = HashSet<String>()
        val keys = (0 until keysJson.length()).mapNotNull { index ->
            val item = keysJson.optJSONObject(index) ?: return@mapNotNull null
            val secret = item.optString("secret").trim()
            if (secret.isBlank() || !seenSecrets.add(secret)) return@mapNotNull null
            GeminiKeySlot(
                id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                label = item.optString("label").trim().ifBlank { "Key ${index + 1}" },
                secret = secret,
                enabled = item.optBoolean("enabled", true)
            )
        }
        val modelsJson = root.optJSONArray("models") ?: JSONArray()
        val models = (0 until modelsJson.length())
            .map { modelsJson.optString(it).trim() }
            .filter { it.matches(Regex("[A-Za-z0-9._-]{2,100}")) }
            .distinct()
            .ifEmpty { GeminiProviderSettings.DEFAULT_MODELS }
        val selected = root.optString("selectedModel").takeIf { it in models } ?: models.first()
        val defaultMode = Mode.of(root.optString("defaultAgentMode", Mode.DRY_RUN.id)).id
        return GeminiProviderSettings(
            keys = keys,
            models = models,
            selectedModel = selected,
            keyFailoverEnabled = root.optBoolean("keyFailoverEnabled", true),
            modelFailoverEnabled = root.optBoolean("modelFailoverEnabled", true),
            cooldownSeconds = root.optLong("cooldownSeconds", 60).coerceIn(10, 86_400),
            autoSpeakResponses = root.optBoolean("autoSpeakResponses", true),
            defaultAgentMode = defaultMode,
            maxAgentTurns = root.optInt("maxAgentTurns", 100).coerceIn(5, GeminiProviderSettings.MAX_ALLOWED_TURNS),
            agentTimeoutSeconds = root.optInt("agentTimeoutSeconds", 600).coerceIn(60, GeminiProviderSettings.MAX_ALLOWED_TIMEOUT_SECONDS),
            visionEnabled = root.optBoolean("visionEnabled", false),
            selectedVoiceName = root.optString("selectedVoiceName", ""),
            speechRate = root.optDouble("speechRate", 1.0).toFloat().coerceIn(0.75f, 1.4f),
            speechPitch = root.optDouble("speechPitch", 1.0).toFloat().coerceIn(0.75f, 1.3f),
            plainLanguageOnly = root.optBoolean("plainLanguageOnly", true)
        )
    }

    @Volatile private var cachedSecretKey: SecretKey? = null

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        cachedSecretKey?.let { return it }
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let {
            cachedSecretKey = it
            return it
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey().also { cachedSecretKey = it }
    }
}
