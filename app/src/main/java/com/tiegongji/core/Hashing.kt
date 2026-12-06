package com.tiegongji.core

import java.security.MessageDigest

object Hashing {
    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun short(text: String, length: Int = 16): String = sha256Hex(text).take(length)
}
