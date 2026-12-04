package com.bzrkr.raspisanie.data

import android.util.Base64
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Расшифровка/шифрование обёртки {__encrypted:true, salt, iv, data} —
 * тот же формат (PBKDF2-SHA256 + AES-GCM), что использует веб-версия (download.html / script.js).
 */
object Crypto {
    const val DEFAULT_PASSPHRASE = "b23avqbq*Mxf)y#D"

    private const val MIN_ITERATIONS = 1_000
    private const val MAX_ITERATIONS = 1_000_000

    fun isEncrypted(o: JSONObject): Boolean = o.optBoolean("__encrypted", false)

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try {
            val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Возвращает расшифрованный JSON-текст. */
    fun decrypt(wrapper: JSONObject, password: String = DEFAULT_PASSPHRASE): String {
        require(isEncrypted(wrapper)) { "Not encrypted wrapper" }
        val iterations = wrapper.optInt("iterations", 100_000)
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsupported PBKDF2 iteration count" }
        val salt = Base64.decode(wrapper.getString("salt"), Base64.DEFAULT)
        val iv = Base64.decode(wrapper.getString("iv"), Base64.DEFAULT)
        val data = Base64.decode(wrapper.getString("data"), Base64.DEFAULT)
        require(salt.isNotEmpty()) { "Empty salt" }
        require(iv.size in 12..16) { "Invalid GCM IV length" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }
}
