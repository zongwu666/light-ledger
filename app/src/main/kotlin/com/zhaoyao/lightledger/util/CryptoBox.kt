package com.zhaoyao.lightledger.util

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 字段级加密（v1.17 信封加密，解决批量导入/启动时逐字段调用 Keystore 导致卡死 ANR 的问题）：
 *
 *  - 旧版 `enc1:`：每个字段都直接调用 Android Keystore 做 AES-256-GCM。2370 笔账单会产生
 *    四千多次跨进程 Keystore 调用，主线程直接卡死（ANR）。`enc1:` 仍可解密，首次启动会在
 *    后台一次性迁移成 `enc2:`。
 *  - 新版 `enc2:`：随机生成一把 32 字节数据密钥（DEK），只用 Android Keystore 包一次（存
 *    在 settings 的 `field_dek_wrap_v2`，密钥不可导出），之后每个字段用内存里的 DEK 做
 *    AES-256-GCM，纯软件加解密，毫秒级完成。
 *
 * 存储格式：
 *  - enc2: Base64(12 字节随机 IV + 密文 + 16 字节认证标签)
 *  - enc1: 同上，但由 Keystore 里的 `lightledger_field_aes_v1` 密钥直接加密
 *
 * 只用于加密商户名、备注、模板备注这些不需要参与 SQL 查询/排序的字段。
 */
object CryptoBox {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    /** v1.7 起使用的旧字段密钥（只用于解密/迁移遗留 enc1 数据） */
    private const val LEGACY_ALIAS = "lightledger_field_aes_v1"
    /** v1.17 起用于包裹数据密钥（DEK）的 Keystore 密钥 */
    private const val WRAP_ALIAS = "lightledger_dek_wrap_v1"
    private const val PREF_WRAP = "field_dek_wrap_v2"

    const val PREFIX_V1 = "enc1:"
    const val PREFIX = "enc2:"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val DEK_BYTES = 32

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var cachedLegacyKey: SecretKey? = null

    @Volatile
    private var cachedDek: SecretKey? = null

    @Volatile
    private var dekFailed: Boolean = false

    /** 在 Application.onCreate 里尽早调用一次；没初始化时退回旧版 Keystore 单次加密，保证不崩 */
    fun init(context: Context) {
        appContext = context.applicationContext
        dekFailed = false
    }

    fun isEncrypted(value: String): Boolean =
        value.startsWith(PREFIX) || value.startsWith(PREFIX_V1)

    /** 后台迁移用：把旧的 enc1 密文解密后改用 enc2 重新加密；失败时原样返回，绝不丢数据 */
    fun reencryptLegacy(value: String): String {
        if (!value.startsWith(PREFIX_V1)) return value
        val plain = decryptLegacy(value) ?: return value
        return encrypt(plain)
    }

    /** 后台迁移能否进行（Keystore + 信封密钥可用） */
    fun canUseEnvelope(): Boolean = envelopeKey() != null

    /** 加密；空串原样返回；已经是密文不重复加密；Keystore 不可用时回退明文（保证记账功能不被锁死） */
    fun encrypt(plain: String): String {
        if (plain.isEmpty() || isEncrypted(plain)) return plain
        val k = envelopeKey()
        if (k != null) {
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, k)
                val iv = cipher.iv
                val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
                val out = ByteArray(iv.size + ct.size)
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(ct, 0, out, iv.size, ct.size)
                return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
            } catch (t: Throwable) {
                Log.w("CryptoBox", "信封加密失败，尝试旧版：${t.javaClass.simpleName}")
            }
        }
        return encryptLegacy(plain)
    }

    /** 解密；非密文原样返回；解密失败返回空串（不把密文当明文显示） */
    fun decrypt(value: String): String {
        if (value.startsWith(PREFIX)) {
            val k = envelopeKey() ?: return ""
            return decryptWith(value, k, PREFIX) ?: ""
        }
        if (value.startsWith(PREFIX_V1)) {
            return decryptLegacy(value) ?: ""
        }
        return value
    }

    // ------------------------------------------------------------------ 信封密钥（DEK）

    private fun envelopeKey(): SecretKey? {
        cachedDek?.let { return it }
        if (dekFailed) return null
        synchronized(this) {
            cachedDek?.let { return it }
            if (dekFailed) return null
            val ctx = appContext
            if (ctx == null) {
                dekFailed = true
                return null
            }
            try {
                val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                val wrapKey = wrapKey() ?: run {
                    dekFailed = true
                    return null
                }
                var stored = prefs.getString(PREF_WRAP, null)
                if (stored.isNullOrBlank()) {
                    val raw = ByteArray(DEK_BYTES).also { SecureRandom().nextBytes(it) }
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.ENCRYPT_MODE, wrapKey)
                    val iv = c.iv
                    val wrapped = c.doFinal(raw)
                    val out = ByteArray(iv.size + wrapped.size)
                    System.arraycopy(iv, 0, out, 0, iv.size)
                    System.arraycopy(wrapped, 0, out, iv.size, wrapped.size)
                    stored = Base64.encodeToString(out, Base64.NO_WRAP)
                    prefs.edit().putString(PREF_WRAP, stored).commit()
                }
                val blob = Base64.decode(stored, Base64.NO_WRAP)
                if (blob.size <= IV_BYTES + 1) {
                    dekFailed = true
                    return null
                }
                val iv = blob.copyOfRange(0, IV_BYTES)
                val ct = blob.copyOfRange(IV_BYTES, blob.size)
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(TAG_BITS, iv))
                val raw = c.doFinal(ct)
                val k = SecretKeySpec(raw, "AES")
                cachedDek = k
                return k
            } catch (t: Throwable) {
                Log.w("CryptoBox", "初始化信封密钥失败：${t.javaClass.simpleName}")
                dekFailed = true
                return null
            }
        }
    }

    private fun wrapKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(WRAP_ALIAS, null) as? SecretKey
            existing ?: run {
                val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                gen.init(
                    KeyGenParameterSpec.Builder(
                        WRAP_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build()
                )
                gen.generateKey()
            }
        } catch (t: Throwable) {
            Log.w("CryptoBox", "Keystore 不可用：${t.javaClass.simpleName}")
            null
        }
    }

    private fun decryptWith(value: String, key: SecretKey, prefix: String): String? {
        return try {
            val raw = Base64.decode(value.substring(prefix.length), Base64.NO_WRAP)
            if (raw.size <= IV_BYTES) return ""
            val iv = raw.copyOfRange(0, IV_BYTES)
            val ct = raw.copyOfRange(IV_BYTES, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (t: Throwable) {
            Log.w("CryptoBox", "解密失败：${t.javaClass.simpleName}")
            null
        }
    }

    // ------------------------------------------------------------------ 旧版 enc1 兼容

    private fun legacyKey(): SecretKey? {
        cachedLegacyKey?.let { return it }
        synchronized(this) {
            cachedLegacyKey?.let { return it }
            try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = ks.getKey(LEGACY_ALIAS, null) as? SecretKey
                val k = existing ?: run {
                    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                    gen.init(
                        KeyGenParameterSpec.Builder(
                            LEGACY_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .setRandomizedEncryptionRequired(true)
                            .build()
                    )
                    gen.generateKey()
                }
                cachedLegacyKey = k
                return k
            } catch (t: Throwable) {
                Log.w("CryptoBox", "Keystore 不可用：${t.javaClass.simpleName}")
                return null
            }
        }
    }

    private fun encryptLegacy(plain: String): String {
        if (plain.isEmpty() || isEncrypted(plain)) return plain
        val k = legacyKey() ?: return plain
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val out = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ct, 0, out, iv.size, ct.size)
            PREFIX_V1 + Base64.encodeToString(out, Base64.NO_WRAP)
        } catch (t: Throwable) {
            Log.w("CryptoBox", "加密失败：${t.javaClass.simpleName}")
            plain
        }
    }

    private fun decryptLegacy(value: String): String? {
        val k = legacyKey() ?: return null
        return decryptWith(value, k, PREFIX_V1)
    }
}