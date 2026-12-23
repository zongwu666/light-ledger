package com.zhaoyao.lightledger.util

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 字段级加密：密钥由 Android Keystore 生成并保管（AES-256-GCM，不可导出），
 * 存储格式为 "enc1:" + Base64(12 字节随机 IV + 密文 + 16 字节认证标签)。
 * 只用于加密商户名、备注、模板备注和 PIN 摘要这些不需要参与 SQL 查询/排序的字段。
 */
object CryptoBox {

    private const val ALIAS = "lightledger_field_aes_v1"
    const val PREFIX = "enc1:"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    @Volatile
    private var cachedKey: SecretKey? = null

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    private fun key(): SecretKey? {
        cachedKey?.let { return it }
        synchronized(this) {
            cachedKey?.let { return it }
            try {
                val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                val existing = ks.getKey(ALIAS, null) as? SecretKey
                val k = existing ?: run {
                    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                    gen.init(
                        KeyGenParameterSpec.Builder(
                            ALIAS,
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
                cachedKey = k
                return k
            } catch (t: Throwable) {
                Log.w("CryptoBox", "Keystore 不可用：${t.javaClass.simpleName}")
                return null
            }
        }
    }

    /** 加密；空串原样返回；已经是密文不重复加密；Keystore 不可用时回退明文（保证记账功能不被锁死） */
    fun encrypt(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        val k = key() ?: return plain
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k)
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val out = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ct, 0, out, iv.size, ct.size)
            PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
        } catch (t: Throwable) {
            Log.w("CryptoBox", "加密失败：${t.javaClass.simpleName}")
            plain
        }
    }

    /** 解密；非密文原样返回；解密失败返回空串（不把密文当明文显示） */
    fun decrypt(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        val k = key() ?: return ""
        return try {
            val raw = Base64.decode(value.substring(PREFIX.length), Base64.NO_WRAP)
            if (raw.size <= IV_BYTES) return ""
            val iv = raw.copyOfRange(0, IV_BYTES)
            val ct = raw.copyOfRange(IV_BYTES, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (t: Throwable) {
            Log.w("CryptoBox", "解密失败：${t.javaClass.simpleName}")
            ""
        }
    }
}