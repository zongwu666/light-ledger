package com.zhaoyao.lightledger.util

import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupPasswordRequired : Exception()
class BackupWrongPassword : Exception()

/**
 * 账本备份的外层保护（v1.17）：
 *  - 不填密码：导出普通 JSON（兼容旧版备份，方便自己电脑上查看/编辑）；
 *  - 填了密码：用 PBKDF2-HMAC-SHA256（12 万次迭代）从密码派生 AES-256 密钥，再用 AES-GCM
 *    加密整份备份（随机盐 + 随机 IV + 认证标签）。文件发到另一台手机后，没有密码无法恢复。
 */
object BackupCodec {

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val IV_BYTES = 12
    private const val SALT_BYTES = 16
    private const val TAG_BITS = 128

    /** 看起来是不是轻记的备份文件（普通或加密） */
    fun looksLikeBackup(text: String): Boolean {
        val root = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return false
        if (root.optString("app") != "lightledger") return false
        return root.optBoolean("encrypted", false) ||
            root.has("transactions") || root.has("categories") || root.has("budgets")
    }

    fun isEncrypted(text: String): Boolean {
        val root = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return false
        return root.optString("app") == "lightledger" && root.optBoolean("encrypted", false)
    }

    fun protect(plainJson: String, password: String): String {
        if (password.isEmpty()) return plainJson
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val key = derive(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return JSONObject().apply {
            put("app", "lightledger")
            put("version", 2)
            put("encrypted", true)
            put("kdf", KDF)
            put("iterations", ITERATIONS)
            put("cipher", "AES-256-GCM")
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(ct, Base64.NO_WRAP))
        }.toString(2)
    }

    /**
     * 把备份文本还原成明文 JSON。
     * @throws BackupPasswordRequired 加密备份但没给密码
     * @throws BackupWrongPassword 密码不对 / 文件被改动
     */
    fun unprotect(text: String, password: String): String {
        val root = try {
            JSONObject(text.trim())
        } catch (_: Exception) {
            throw IllegalArgumentException("bad json")
        }
        if (root.optString("app") != "lightledger") throw IllegalArgumentException("not a lightledger backup")
        if (!root.optBoolean("encrypted", false)) return text
        if (password.isEmpty()) throw BackupPasswordRequired()
        if (root.optString("kdf") != KDF) throw IllegalArgumentException("unsupported kdf")
        val iterations = root.optInt("iterations", ITERATIONS).coerceIn(10_000, 500_000)
        val salt = Base64.decode(root.optString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(root.optString("iv"), Base64.NO_WRAP)
        val data = Base64.decode(root.optString("data"), Base64.NO_WRAP)
        if (iv.size != IV_BYTES || salt.isEmpty() || data.isEmpty()) throw IllegalArgumentException("corrupt backup")
        val key = derive(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            throw BackupWrongPassword()
        }
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int = ITERATIONS): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        val factory = SecretKeyFactory.getInstance(KDF)
        val raw = factory.generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }
}