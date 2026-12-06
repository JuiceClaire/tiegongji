package com.tiegongji.domain.parse

import java.security.MessageDigest

/**
 * 去重指纹：sha256(pkg + 归一化文本 + 金额 + 分钟桶) 取前 16 位 hex。
 * 同一支付页面在 1 分钟内重复上报只入一笔。
 */
object Fingerprint {

    fun of(pkg: String?, normalizedText: String, amountCents: Long, occurredAt: Long): String {
        val raw = buildString {
            append(pkg.orEmpty())
            append('\u0001')
            append(normalizedText)
            append('\u0001')
            append(amountCents)
            append('\u0001')
            append(occurredAt / 60_000L)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { byte ->
            "%02x".format(byte.toInt() and 0xFF)
        }
    }
}
