package com.asuna.chat

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object Verificador {
    private fun derivar(texto: String, sal: ByteArray): ByteArray {
        val clave = PBEKeySpec(texto.toCharArray(), sal, 210000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(clave).encoded
        } finally {
            clave.clearPassword()
        }
    }

    fun crear(texto: String): String {
        val sal = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return Base64.getEncoder().encodeToString(sal + derivar(texto, sal))
    }

    fun valido(texto: String, dato: String): Boolean {
        val bytes = runCatching { Base64.getDecoder().decode(dato) }.getOrNull() ?: return false
        return bytes.size == 48 &&
            MessageDigest.isEqual(bytes.copyOfRange(16, 48), derivar(texto, bytes.copyOf(16)))
    }
}
