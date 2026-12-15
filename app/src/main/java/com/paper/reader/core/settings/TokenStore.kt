package com.paper.reader.core.settings

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.paper.reader.BuildConfig
import com.paper.reader.core.network.PaperJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypted token storage interface for the media-server bearer token.
 * Tokens must never be logged or placed in plaintext DataStore/Room.
 */
interface TokenStore {
    val publicTokenFlow: StateFlow<String>

    fun getPublicToken(): String
    fun setPublicToken(token: String)

    /** Password or key for an added server; blank when none is stored. */
    fun getSecret(name: String): String
    fun setSecret(name: String, value: String)
}

/**
 * Exportable/restorable server connection bundle for one-tap backup to Downloads/Documents
 * (survives any uninstall, wipe, or device switch).
 */
@Serializable
data class SavedServerConnection(
    val serverUrl: String,
    val token: String
) {
    fun toJson(): String = PaperJson.instance.encodeToString(this)

    companion object {
        fun fromJson(raw: String): SavedServerConnection =
            PaperJson.instance.decodeFromString<SavedServerConnection>(raw.trim())
    }
}

/**
 * Resolves the initial bearer token across normal updates, Android E2E Auto Backup restores,
 * and fresh reinstalls with local build defaults (`paper.local.properties`), while respecting
 * explicit user clears inside the current install.
 */
internal object TokenPersistenceResolver {
    fun resolveInitialToken(
        keystoreToken: String,
        explicitlyCleared: Boolean,
        backupRestoredToken: String,
        buildDefaultToken: String
    ): Pair<String, Boolean> {
        val primary = keystoreToken.trim()
        if (primary.isNotEmpty()) return primary to false
        if (explicitlyCleared) return "" to false

        val backup = backupRestoredToken.trim()
        if (backup.isNotEmpty()) return backup to true

        val seeded = buildDefaultToken.trim()
        if (seeded.isNotEmpty()) return seeded to true

        return "" to false
    }
}

/**
 * Android Keystore AES-256-GCM backed token store with durable synchronous commits,
 * E2E-encrypted Auto Backup / device-transfer recovery (`paper_connection_backup.xml`),
 * and optional build-time default seeding from gitignored `paper.local.properties`.
 */
class AndroidKeystoreTokenStore(
    context: Context,
    private val defaultSeedToken: String = BuildConfig.DEFAULT_SERVER_TOKEN
) : TokenStore {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "paper_token_aes_gcm_key"
        private const val PREFS_NAME = "paper_secure_tokens"
        private const val BACKUP_PREFS_NAME = "paper_connection_backup"
        private const val KEY_PUBLIC_TOKEN = "mediaServerToken"
        private const val KEY_TOKEN_EXPLICITLY_CLEARED = "mediaServerTokenCleared"
        private const val KEY_BACKUP_TOKEN = "backupServerToken"
        private const val KEY_SECRET_PREFIX = "secret."
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val backupPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)

    private val _publicToken = MutableStateFlow(loadInitialToken())
    override val publicTokenFlow: StateFlow<String> = _publicToken.asStateFlow()

    override fun getPublicToken(): String = _publicToken.value

    override fun setPublicToken(token: String) {
        val cleaned = token.trim()
        runCatching { writeEncrypted(KEY_PUBLIC_TOKEN, cleaned) }
        prefs.edit()
            .putBoolean(KEY_TOKEN_EXPLICITLY_CLEARED, cleaned.isEmpty())
            .commit()
        writeBackupToken(cleaned)
        _publicToken.value = cleaned
    }

    override fun getSecret(name: String): String = readDecrypted(KEY_SECRET_PREFIX + name)

    override fun setSecret(name: String, value: String) {
        runCatching { writeEncrypted(KEY_SECRET_PREFIX + name, value) }
    }

    private fun loadInitialToken(): String {
        val (resolved, shouldPersistToKeystore) = TokenPersistenceResolver.resolveInitialToken(
            keystoreToken = readDecrypted(KEY_PUBLIC_TOKEN),
            explicitlyCleared = prefs.getBoolean(KEY_TOKEN_EXPLICITLY_CLEARED, false),
            backupRestoredToken = backupPrefs.getString(KEY_BACKUP_TOKEN, "").orEmpty(),
            buildDefaultToken = defaultSeedToken
        )
        if (shouldPersistToKeystore && resolved.isNotEmpty()) {
            runCatching { writeEncrypted(KEY_PUBLIC_TOKEN, resolved) }
            writeBackupToken(resolved)
        }
        return resolved
    }

    private fun writeBackupToken(cleaned: String) {
        val editor = backupPrefs.edit()
        if (cleaned.isEmpty()) {
            editor.remove(KEY_BACKUP_TOKEN)
        } else {
            editor.putString(KEY_BACKUP_TOKEN, cleaned)
        }
        editor.commit()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun writeEncrypted(prefKey: String, plaintext: String) {
        if (plaintext.isEmpty()) {
            prefs.edit().remove(prefKey).commit()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        prefs.edit().putString(prefKey, encoded).commit()
    }

    private fun readDecrypted(prefKey: String): String {
        val encoded = prefs.getString(prefKey, null) ?: return ""
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH_BYTES) return ""
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrDefault("")
    }
}

class InMemoryTokenStore(
    initialPublic: String = ""
) : TokenStore {
    private val _public = MutableStateFlow(initialPublic)
    override val publicTokenFlow: StateFlow<String> = _public.asStateFlow()

    override fun getPublicToken(): String = _public.value
    override fun setPublicToken(token: String) { _public.value = token.trim() }

    private val secrets = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun getSecret(name: String): String = secrets[name].orEmpty()
    override fun setSecret(name: String, value: String) {
        if (value.isEmpty()) secrets.remove(name) else secrets[name] = value
    }
}
