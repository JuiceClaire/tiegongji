package com.tiegongji88.core

import java.security.MessageDigest

/** 统一的 SHA-256 工具；日志只存短前缀，去重/指纹存完整十六进制。 */
object Hashing {
    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))

    fun shortHash(text: String, chars: Int = 8): String = sha256(text).take(chars)

    fun shortHash(bytes: ByteArray, chars: Int = 8): String = sha256(bytes).take(chars)

    /**
     * 同一张截图里第 index 条订单的稳定指纹。
     * 不再把模型输出金额/商户拼进指纹：否则模型两次措辞不同会绕过去重，重复生成草稿。
     */
    fun ocrSlotFingerprint(imageHash: String, index: Int): String =
        sha256("ocr:$imageHash#$index")

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}