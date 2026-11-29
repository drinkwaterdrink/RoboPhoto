package com.example.data.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * AES-256-GCM Local Encrypted Cache for:
 * 1) Perceptual hash (dHash/pHash) + Laplacian sharpness + exposure metrics per image revision
 * 2) Multimodal AI inspection & OCR results keyed by perceptual hash so duplicate scans cost 0 tokens
 * 3) BYOK API keys and custom endpoint profiles (explicitly excluded from Android Auto Backup & Device Transfer)
 */
class EncryptedMediaCache(private val context: Context) {

    private val mutex = Mutex()
    private val memoryCache = ConcurrentHashMap<String, String>()
    private val cacheFile = File(context.filesDir, VAULT_FILE_NAME)

    @Volatile
    var cacheHits: Int = 0
        private set

    @Volatile
    var cacheMisses: Int = 0
        private set

    @Volatile
    var isHardwareKeystoreBacked: Boolean = false
        private set

    private val secretKey: SecretKey by lazy {
        getOrCreateKeystoreOrFallbackKey()
    }

    init {
        loadFromDiskSync()
        // Remove any legacy budget key if present from older builds
        memoryCache.remove("byok_budget_usd")
    }

    private fun getOrCreateKeystoreOrFallbackKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existingKey != null) {
                isHardwareKeystoreBacked = true
                existingKey
            } else {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    "AndroidKeyStore"
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                val generated = keyGenerator.generateKey()
                isHardwareKeystoreBacked = true
                generated
            }
        } catch (_: Exception) {
            isHardwareKeystoreBacked = false
            val prefs = context.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            val existingBase64 = prefs.getString("aes_raw", null)
            val keyBytes = if (existingBase64 != null) {
                Base64.decode(existingBase64, Base64.NO_WRAP)
            } else {
                ByteArray(32).also {
                    SecureRandom().nextBytes(it)
                    prefs.edit().putString("aes_raw", Base64.encodeToString(it, Base64.NO_WRAP)).apply()
                }
            }
            SecretKeySpec(keyBytes, "AES")
        }
    }

    /**
     * Accurately reports whether encryption uses Android Keystore or local app-private fallback storage.
     */
    fun securityStorageDescription(): String {
        // Trigger lazy key initialization if not yet accessed
        secretKey.algorithm
        return if (isHardwareKeystoreBacked) {
            "Encrypted with Android Keystore AES-256-GCM key (excluded from cloud backup)."
        } else {
            "Encrypted with app-private local AES-256-GCM key (excluded from cloud backup)."
        }
    }

    private fun encryptBytes(plainBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainBytes)
        val output = ByteArray(1 + iv.size + cipherText.size)
        output[0] = iv.size.toByte()
        System.arraycopy(iv, 0, output, 1, iv.size)
        System.arraycopy(cipherText, 0, output, 1 + iv.size, cipherText.size)
        return output
    }

    private fun decryptBytes(encryptedPayload: ByteArray): ByteArray {
        val ivLen = encryptedPayload[0].toInt() and 0xFF
        val iv = encryptedPayload.copyOfRange(1, 1 + ivLen)
        val cipherText = encryptedPayload.copyOfRange(1 + ivLen, encryptedPayload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
        return cipher.doFinal(cipherText)
    }

    private fun tempCacheFile(): File {
        val parent = cacheFile.parentFile ?: context.filesDir
        return File(parent, "$VAULT_FILE_NAME.tmp")
    }

    private fun loadFromDiskSync() {
        try {
            val strayTemp = tempCacheFile()
            if (strayTemp.exists()) {
                strayTemp.delete()
            }
            if (!cacheFile.exists()) return
            val encrypted = cacheFile.readBytes()
            if (encrypted.size <= 13) return
            val jsonStr = String(decryptBytes(encrypted), Charsets.UTF_8)
            val json = JSONObject(jsonStr)
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                memoryCache[k] = json.optString(k, "")
            }
        } catch (_: Exception) {
            memoryCache.clear()
        }
    }

    private suspend fun persistToDisk() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val tempFile = tempCacheFile()
            try {
                val json = JSONObject()
                for ((k, v) in memoryCache.entries) {
                    json.put(k, v)
                }
                val plainBytes = json.toString().toByteArray(Charsets.UTF_8)
                val encrypted = encryptBytes(plainBytes)

                tempFile.parentFile?.mkdirs()
                FileOutputStream(tempFile).use { fos ->
                    fos.write(encrypted)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        Files.move(
                            tempFile.toPath(),
                            cacheFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(
                            tempFile.toPath(),
                            cacheFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                } else {
                    if (!tempFile.renameTo(cacheFile)) {
                        tempFile.copyTo(cacheFile, overwrite = true)
                    }
                }
            } catch (_: Exception) {
                // Ignore IO error if storage is full; existing cacheFile stays intact
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
        }
    }

    fun get(key: String): String? {
        val value = memoryCache[key]
        if (value != null) {
            cacheHits++
        } else {
            cacheMisses++
        }
        return value
    }

    fun peekWithoutStats(key: String): String? = memoryCache[key]

    suspend fun remove(key: String) {
        memoryCache.remove(key)
        persistToDisk()
    }

    suspend fun put(key: String, value: String) {
        memoryCache[key] = value
        persistToDisk()
    }

    suspend fun putBatch(entries: Map<String, String>) {
        memoryCache.putAll(entries)
        persistToDisk()
    }

    suspend fun clearAnalysisCacheKeepKeys() {
        val keysToKeep = memoryCache.filterKeys { it.startsWith("byok_") && it != "byok_budget_usd" }
        memoryCache.clear()
        memoryCache.putAll(keysToKeep)
        cacheHits = 0
        cacheMisses = 0
        persistToDisk()
    }

    fun entryCount(): Int = memoryCache.size

    fun encryptedSizeBytes(): Long = if (cacheFile.exists()) cacheFile.length() else 0L

    fun hitRatePercent(): Int {
        val total = cacheHits + cacheMisses
        return if (total == 0) 0 else ((cacheHits * 100f) / total).toInt().coerceIn(0, 100)
    }

    companion object {
        private const val KEY_ALIAS = "lumina_clean_aes256_master_key"
        const val VAULT_FILE_NAME = "lumina_encrypted_vault_v1.bin"
        const val FALLBACK_PREFS_NAME = "lumina_fallback_key"

        /**
         * Returns a masked representation of an API key so full secrets are never displayed or logged.
         */
        fun maskApiKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.isEmpty()) return "Not configured"
            if (trimmed.length <= 8) return "••••••••"
            val prefix = trimmed.take(3)
            val suffix = trimmed.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}
