package com.rtshell.aiworkbench.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface KeyCipher {
    fun encrypt(plain: String): String
    fun decrypt(cipherText: String): String
}

class Base64FallbackCipher : KeyCipher {
    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val encoded = Base64.getEncoder().encodeToString(plain.toByteArray(StandardCharsets.UTF_8))
        return "b64:$encoded"
    }

    override fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        if (!cipherText.startsWith("b64:")) return cipherText
        val raw = cipherText.removePrefix("b64:")
        return runCatching {
            String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8)
        }.getOrDefault(cipherText)
    }
}

class AndroidKeystoreCipher(
    private val alias: String = "rt_shell_ai_key_v1"
) : KeyCipher {

    private val fallback = Base64FallbackCipher()

    override fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.getEncoder().encodeToString(iv)
            val dataB64 = Base64.getEncoder().encodeToString(encrypted)
            "aks:$ivB64:$dataB64"
        }.getOrElse {
            fallback.encrypt(plain)
        }
    }

    override fun decrypt(cipherText: String): String {
        if (cipherText.isEmpty()) return ""
        if (cipherText.startsWith("b64:")) {
            return fallback.decrypt(cipherText)
        }
        if (!cipherText.startsWith("aks:")) {
            return cipherText
        }
        return runCatching {
            val parts = cipherText.split(":")
            if (parts.size != 3) return@runCatching cipherText
            val iv = Base64.getDecoder().decode(parts[1])
            val data = Base64.getDecoder().decode(parts[2])
            val key = getOrCreateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}

object SecretMasker {
    fun mask(secret: String): String {
        val trimmed = secret.trim()
        if (trimmed.isEmpty()) return "(未配置)"
        if (trimmed.length <= 6) return "*".repeat(trimmed.length)
        if (trimmed.length <= 12) {
            return trimmed.take(2) + "****" + trimmed.takeLast(2)
        }
        return trimmed.take(4) + "****" + trimmed.takeLast(4)
    }
}
