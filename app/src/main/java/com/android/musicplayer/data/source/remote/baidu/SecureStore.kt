package com.android.musicplayer.data.source.remote.baidu

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 可替换的加密存储接口：生产环境使用 Android Keystore，单元测试可用内存实现。 */
interface SecureSecretStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String): Boolean
    fun remove(key: String)
}

/**
 * 用 Android Keystore 中的不可导出 AES-256 密钥加密少量登录数据。
 * SharedPreferences 里只保存密文；明文 token 不落盘、不进日志、不参与自动备份。
 */
class SecureStore(context: Context) : SecureSecretStore {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    // 某些精简/Robolectric 环境没有 AndroidKeyStore：此时降级为“未登录”，绝不让 App 启动崩溃。
    private val keyStore: KeyStore? by lazy { openKeyStore() }

    private fun openKeyStore(): KeyStore? = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (e: Exception) {
        Log.w(TAG, "AndroidKeyStore is unavailable; cloud session storage is disabled")
        null
    }

    @Synchronized
    override fun getString(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        val store = keyStore ?: return null
        return try {
            val secretKey = (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (secretKey == null) {
                prefs.edit().remove(key).apply()
                return null
            }
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= IV_SIZE) {
                prefs.edit().remove(key).apply()
                return null
            }
            val iv = payload.copyOfRange(0, IV_SIZE)
            val ciphertext = payload.copyOfRange(IV_SIZE, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, iv))
            }
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            // Keystore 密钥失效（例如系统恢复备份到新设备）时丢弃旧密文，回到未登录状态。
            Log.w(TAG, "Unable to read encrypted session data; clearing it")
            prefs.edit().remove(key).apply()
            null
        }
    }

    @Synchronized
    override fun putString(key: String, value: String): Boolean {
        return try {
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, secretKey)
            }
            val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val payload = cipher.iv + ciphertext
            prefs.edit().putString(key, Base64.encodeToString(payload, Base64.NO_WRAP)).apply()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to persist encrypted session data")
            false
        }
    }

    @Synchronized
    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    @Synchronized
    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = keyStore ?: throw IllegalStateException("AndroidKeyStore is unavailable")
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        const val PREFS_NAME = "meow_cloud_auth"
        private const val TAG = "SecureStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "meow_cloud_auth_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
        private const val TAG_BITS = 128
    }
}
