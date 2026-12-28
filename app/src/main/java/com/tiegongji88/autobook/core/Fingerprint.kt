package com.tiegongji88.autobook.core

import com.tiegongji88.autobook.model.SceneType
import java.security.MessageDigest
import java.nio.charset.StandardCharsets
import java.text.Normalizer

/**
 * 事件指纹（文档 6.5）：SHA-256("包名|场景|规范化文本")，小写 hex。
 * 同一页面同一内容必然同指纹，这是内存 in-flight 锁与持久化去重的唯一键。
 */
object Fingerprint {

    /** NFKC 统一全角半角 → 去掉所有空白 → 拉丁字母小写。 */
    fun normalizeForFingerprint(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        return nfkc.filterNot { it.isWhitespace() }.lowercase()
    }

    /** 第三个参数按约定传入（已规范化的）文本；这里再规范化一次也无妨，操作幂等。 */
    fun compute(packageName: String, scene: SceneType, normalizedText: String): String {
        val payload = "$packageName|${scene.name}|${normalizeForFingerprint(normalizedText)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}