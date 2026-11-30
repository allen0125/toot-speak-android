package com.allen0125.tootspeak.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.allen0125.tootspeak.model.LessonJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AISettingsState(
    val providerID: String = "anthropic",
    val configs: Map<String, AIProviderConfig> = emptyMap(),
    /** 0 = let the AI judge the material; 1…4 = beginner … advanced explanations */
    val explanationLevel: Int = 0,
    val sharingGrant: LessonSharingGrant? = null,
    val maxConcurrency: Int = 2,
    /** Bumped when a key changes so views that show "configured" refresh */
    val keyRevision: Int = 0,
    /** Set when the Keystore refused to store a key */
    val keyError: String? = null,
)

/**
 * Provider choice and per-provider config (SharedPreferences), API keys (encrypted with an
 * Android Keystore key that never leaves the device), and the lesson-sharing consent.
 */
class AISettingsStore(context: Context, private val baseClient: OkHttpClient) {
    private val prefs = context.getSharedPreferences("ai_settings", Context.MODE_PRIVATE)
    private val vault = KeyVault(context)
    private val configsSerializer = MapSerializer(String.serializer(), AIProviderConfig.serializer())

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AISettingsState> = _state.asStateFlow()
    val current: AISettingsState get() = _state.value

    @Volatile private var lessonClient: OkHttpClient? = null

    private fun load(): AISettingsState {
        val providerID = prefs.getString("provider", null) ?: "anthropic"
        val configs = prefs.getString("configs", null)
            ?.let { runCatching { LessonJson.decodeFromString(configsSerializer, it) }.getOrNull() }
            ?: emptyMap()
        val grant = prefs.getString("grant", null)
            ?.let { runCatching { LessonJson.decodeFromString(LessonSharingGrant.serializer(), it) }.getOrNull() }
        var state = AISettingsState(
            providerID = providerID,
            configs = configs,
            explanationLevel = prefs.getInt("level", 0),
            sharingGrant = grant,
            maxConcurrency = prefs.getInt("concurrency", 2),
        )
        // A grant only covers the recipient it was given for
        if (grant != null && grant.recipient != AIRecipient(providerID, config(providerID, state).baseURL)) {
            state = state.copy(sharingGrant = null)
            prefs.edit { remove("grant") }
        }
        return state
    }

    private fun persist() {
        val s = _state.value
        prefs.edit {
            putString("provider", s.providerID)
            putString("configs", LessonJson.encodeToString(configsSerializer, s.configs))
            putInt("level", s.explanationLevel)
            putInt("concurrency", s.maxConcurrency)
            if (s.sharingGrant != null) {
                putString("grant", LessonJson.encodeToString(LessonSharingGrant.serializer(), s.sharingGrant))
            } else {
                remove("grant")
            }
        }
    }

    // MARK: - Provider & config

    fun selectProvider(id: String) {
        if (id == current.providerID) return
        revokeLessonSharing()
        _state.update { it.copy(providerID = id) }
        persist()
    }

    fun setExplanationLevel(level: Int) {
        _state.update { it.copy(explanationLevel = level.coerceIn(0, 4)) }
        persist()
    }

    fun setMaxConcurrency(value: Int) {
        _state.update { it.copy(maxConcurrency = value.coerceIn(1, 4)) }
        persist()
    }

    fun config(id: String, state: AISettingsState = current): AIProviderConfig {
        state.configs[id]?.let { return it }
        val p = AIProviderPreset.preset(id)
        return AIProviderConfig(p.defaultBaseURL, p.defaultModel, p.wire)
    }

    fun setConfig(config: AIProviderConfig, id: String) {
        val grant = current.sharingGrant
        if (grant != null && grant.recipient.providerID == id && grant.recipient.baseURL != config.baseURL) {
            revokeLessonSharing()
        }
        _state.update { it.copy(configs = it.configs + (id to config)) }
        persist()
    }

    fun apiKey(id: String): String = vault.read(id) ?: ""

    fun setAPIKey(key: String, id: String) {
        val trimmed = key.trim()
        val error = if (trimmed.isEmpty()) {
            vault.delete(id)
            null
        } else {
            vault.write(id, trimmed)
        }
        _state.update { it.copy(keyRevision = it.keyRevision + 1, keyError = error) }
    }

    /** The active provider, or null while required fields are missing. */
    val resolved: ResolvedAIConfig? get() = resolve(current.providerID)

    val isConfigured: Boolean get() = resolved != null

    val summary: String get() = resolved?.let { "${it.providerName} · ${it.model}" } ?: "未配置"

    fun resolve(id: String): ResolvedAIConfig? {
        val preset = AIProviderPreset.preset(id)
        val cfg = config(id)
        val key = apiKey(id)
        val base = cfg.baseURL.trim()
        val model = cfg.model.trim()
        if (model.isEmpty() || !isUsableBaseURL(base)) return null
        if (preset.keyRequired && key.isEmpty()) return null
        return ResolvedAIConfig(
            providerID = id,
            providerName = preset.name,
            wire = if (id == "custom") cfg.wire else preset.wire,
            baseURL = base,
            model = model,
            apiKey = key,
            jsonMode = cfg.jsonMode,
        )
    }

    // MARK: - Lesson-sharing consent

    val automaticAnalysisGrantID: String?
        get() = current.sharingGrant?.takeIf { it.automaticImports }?.id

    fun allowLessonSharing(recipient: AIRecipient): String? {
        if (resolved?.recipient != recipient) return null
        current.sharingGrant?.let { if (it.recipient == recipient) return it.id }
        revokeLessonSharing()
        val grant = LessonSharingGrant(UUID.randomUUID().toString(), recipient)
        _state.update { it.copy(sharingGrant = grant) }
        persist()
        return grant.id
    }

    fun setAutomaticAnalysis(enabled: Boolean) {
        val grant = current.sharingGrant ?: return
        _state.update { it.copy(sharingGrant = grant.copy(automaticImports = enabled)) }
        persist()
    }

    fun revokeLessonSharing() {
        _state.update { it.copy(sharingGrant = null) }
        persist()
        lessonClient?.dispatcher?.cancelAll()
        lessonClient = null
    }

    /**
     * Every lesson request (parallel chunks and retries included) is checked against the live grant,
     * and a network interceptor stops redirects that would carry lesson text elsewhere.
     */
    fun lessonTransport(grantID: String): AITransport {
        return AITransport { request ->
            val grant = current.sharingGrant
            if (grant == null || grant.id != grantID) throw AIException.PermissionRequired()
            if (!RecipientGuard.allows(grant.recipient.baseURL, request.url.toString())) throw AIException.PermissionRequired()
            val client = lessonClient ?: baseClient.newBuilder()
                .addNetworkInterceptor(RecipientGuard(grant.recipient.baseURL))
                .build()
                .also { lessonClient = it }
            OkHttpTransport(client).execute(request)
        }
    }

    companion object {
        fun isUsableBaseURL(base: String): Boolean {
            val url = base.toHttpUrlOrNull() ?: return false
            return url.host.isNotEmpty() && url.username.isEmpty() && url.password.isEmpty() &&
                url.query == null && url.fragment == null
        }
    }
}

/** AES-GCM encryption with a non-exportable Android Keystore key. */
private class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("ai_keys", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    fun read(account: String): String? = runCatching {
        val stored = prefs.getString(account, null) ?: return null
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()

    /** Returns an error message, or null on success. */
    fun write(account: String, value: String): String? = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit { putString(account, Base64.encodeToString(sealed, Base64.NO_WRAP)) }
        null
    } catch (e: Exception) {
        "API Key 没能加密保存（${e.javaClass.simpleName}）"
    }

    fun delete(account: String) = prefs.edit { remove(account) }

    companion object {
        private const val ALIAS = "tootspeak.ai-keys"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
