package com.tiegongji88.diagnostics

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Collections
import java.util.IdentityHashMap

/**
 * 88铁公鸡的纯本地诊断日志。
 *
 * 目标不是记录“用户做了什么”，而是在不泄露账单、OCR、通知、商户和金额的前提下，
 * 给 AI/开发者留下可复现的链路元数据（阶段、耗时、计数、包名、错误码、后端等）。
 * 因此这里只落盘脱敏后的 JSON Lines，不提供上传能力，也不依赖网络。
 *
 * 安全约定：
 * - 敏感键（raw/text/merchant/amount/content/title/body/output/prompt 等）的值一律不落盘，
 *   只存 SHA-256 前 8 位与长度（length 对字符串按字符数、对字节串按字节数）；
 * - 无论键名是什么，含换行/控制字符或超过 80 字符的字符串也只存摘要；
 * - 6 位及以上的连续数字串做等长星号掩码；少量白名单数值元数据（durationMs/count 等）保留原值；
 * - 文件位于 App 私有 filesDir/diagnostics/events.jsonl，默认最多 256KB，超限淘汰最旧行；
 * - 所有读写异常都在本模块内消化，诊断日志永远不能把主业务带崩。
 *
 * 调用方只应传入安全元数据；敏感值即便误传，也会在写盘前被脱敏。
 */
object DiagnosticLog {

    /** 默认容量上限：256KB。JSON Lines 足够保留一段可定位问题的上下文，又不会无限膨胀。 */
    const val DEFAULT_MAX_BYTES: Long = 256L * 1024L

    private const val DIRECTORY_NAME = "diagnostics"
    private const val FILE_NAME = "events.jsonl"

    // 80 字符足够容纳包名、后端名、状态码等元数据；再长就可能是原文/通知内容，直接摘要化。
    private const val MAX_INLINE_STRING_CHARS = 80
    private const val MAX_IDENTIFIER_CHARS = 64
    private const val MAX_KEY_CHARS = 48
    private const val MAX_DETAIL_FIELDS = 48
    private const val MAX_COLLECTION_ITEMS = 24
    private const val MAX_NESTING_DEPTH = 3

    // 单行上限 4KB，避免某个异常大的 details 把 256KB 环形日志一次挤爆。
    private const val MAX_ENTRY_BYTES = 4 * 1024
    private const val MIN_DIGITS_TO_MASK = 6
    private const val HEX_DIGITS = "0123456789abcdef"

    private val lock = Any()
    private var targetFile: File? = null
    private var capacityBytes: Long = DEFAULT_MAX_BYTES

    private val SAFE_IDENTIFIER = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,${MAX_IDENTIFIER_CHARS - 1}}")
    private val SAFE_KEY = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,${MAX_KEY_CHARS - 1}}")
    private val LONG_DIGIT_RUN = Regex("[0-9]{6,}")
    private val JSON_NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    /**
     * 这些键名本身就代表正文/金额/商户，哪怕值很短也不能明文落盘。
     * 规范化后去掉下划线、连字符和点，所以 rawText/raw_text/merchantName 都会命中。
     */
    private val SENSITIVE_EXACT_KEYS = setOf(
        "raw", "text", "ocr", "merchant", "amount", "content", "title", "body",
        "output", "prompt", "message", "msg", "note", "notes", "name", "lines",
        "line", "notification", "payee", "payer", "shop", "store", "remark",
        "memo", "account", "phone", "mobile", "email", "address", "fullname",
        "cardnumber", "orderid", "orderno", "transactionid", "tradeno", "txnid",
        "sender", "recipient", "subject", "question", "answer",
    )

    private val SENSITIVE_KEY_PARTS = listOf(
        "raw", "ocr", "merchant", "amount", "content", "title", "body", "output",
        "prompt", "notification", "message", "payee", "payer", "shop", "store",
        "account", "phone", "mobile", "email", "address", "remark", "memo",
        "orderid", "orderno", "transactionid", "tradeno", "txnid", "cardnumber",
        "fullname",
    )

    /** 这些数值字段是排障必需且不含账单内容，6 位以上也保留原值。 */
    private val TRUSTED_NUMERIC_KEYS = setOf(
        "count", "code", "score", "index", "attempts", "durationms", "elapsedms",
        "latencyms", "sizebytes", "length", "tokencount", "charcount", "linecount",
        "versioncode", "sdkint", "bytes", "size",
    )

    /**
     * 初始化本地日志文件：[context].filesDir/diagnostics/events.jsonl。
     *
     * 重复调用会切换目标文件；初始化失败时静默降级，后续调用也不会抛异常。
     */
    fun init(context: Context, maxBytes: Long = DEFAULT_MAX_BYTES) {
        try {
            val appContext = context.applicationContext ?: context
            val file = File(File(appContext.filesDir, DIRECTORY_NAME), FILE_NAME)
            initialize(file, maxBytes)
        } catch (_: Throwable) {
            // 诊断模块不能因为文件系统或系统 Context 异常影响主流程。
        }
    }

    /** 纯 JVM 单测入口；生产代码使用 [init]。 */
    internal fun initForTest(file: File, maxBytes: Long = DEFAULT_MAX_BYTES) {
        initialize(file, maxBytes)
    }

    /**
     * 追加一条诊断事件。
     *
     * [component] 和 [event] 应是稳定的英文短标识（如 screenshot / parse_done）；
     * [details] 只放安全元数据。任何原始文本、商户、金额都应放在敏感键下，或不要传入。
     */
    fun append(
        component: String,
        event: String,
        details: Map<String, Any?> = emptyMap(),
    ) {
        synchronized(lock) {
            try {
                val file = targetFile ?: return
                val cap = capacityBytes
                if (cap <= 0L) {
                    clearLocked(file)
                    return
                }

                val now = System.currentTimeMillis()
                val safeComponent = sanitizeIdentifier(component)
                val safeEvent = sanitizeIdentifier(event)
                val entry = buildEntry(now, safeComponent, safeEvent, details)
                val bytes = (entry + "\n").toByteArray(Charsets.UTF_8)
                // 连摘要行都塞不进当前容量时，宁可少记一条，也绝不突破容量硬上限。
                if (bytes.size.toLong() > cap) return

                ensureParent(file)
                val existingBytes = if (file.isFile) file.length() else 0L
                val canAppendDirectly =
                    existingBytes + bytes.size <= cap && endsWithNewline(file)

                if (canAppendDirectly) {
                    FileOutputStream(file, true).use { it.write(bytes) }
                } else {
                    rotateAndAppend(file, entry, cap)
                }
            } catch (_: Throwable) {
                // 满了、没权限、存储异常都静默跳过；主业务不感知诊断日志失败。
            }
        }
    }

    /** [append] 的别名，调用方可按语义选择 log/append。 */
    fun log(
        component: String,
        event: String,
        details: Map<String, Any?> = emptyMap(),
    ) = append(component, event, details)

    /** 按时间顺序返回当前保留的全部 JSON Lines。读取失败返回空列表。 */
    fun readAll(): List<String> = synchronized(lock) {
        try {
            val file = targetFile ?: return emptyList()
            readLines(file)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 返回末尾 [limit] 行，保持从旧到新的顺序；limit <= 0 时返回空列表。 */
    fun recentLines(limit: Int): List<String> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        try {
            val file = targetFile ?: return emptyList()
            val lines = readLines(file)
            if (lines.size <= limit) lines else lines.takeLast(limit)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 清空当前日志文件；文件删除失败时尝试截断。任何异常都不会外抛。 */
    fun clear() {
        synchronized(lock) {
            try {
                val file = targetFile ?: return
                clearLocked(file)
            } catch (_: Throwable) {
                // 清理失败也只能降级，不能影响业务。
            }
        }
    }

    /** 当前日志文件占用字节数；未初始化或读取失败返回 0。 */
    fun sizeBytes(): Long = synchronized(lock) {
        try {
            val file = targetFile ?: return 0L
            if (!file.isFile) return 0L
            file.length().coerceAtLeast(0L)
        } catch (_: Throwable) {
            0L
        }
    }

    private fun initialize(file: File, maxBytes: Long) {
        synchronized(lock) {
            targetFile = file
            capacityBytes = maxBytes.coerceAtLeast(0L)
            try {
                ensureParent(file)
                if (capacityBytes <= 0L) {
                    clearLocked(file)
                } else if (file.isFile && file.length() > capacityBytes) {
                    trimFileLocked(file, capacityBytes)
                }
            } catch (_: Throwable) {
                // 保留已设置的目标路径，后续单次操作继续各自降级。
            }
        }
    }

    private fun trimFileLocked(file: File, cap: Long) {
        val lines = readLines(file)
        val kept = selectNewestLines(lines, cap, trimTarget(cap))
        writeLinesAtomically(file, kept)
    }

    private fun rotateAndAppend(file: File, entryLine: String, cap: Long) {
        val candidates = readLines(file) + entryLine
        val kept = selectNewestLines(candidates, cap, trimTarget(cap))
        writeLinesAtomically(file, kept)
    }

    /**
     * 从新到旧保留一整段连续日志：超限后直接回收到目标容量的 75%，
     * 避免每次追加都重写近 256KB 文件，同时保证最新一条一定优先保留。
     */
    private fun selectNewestLines(lines: List<String>, cap: Long, target: Long): List<String> {
        if (cap <= 0L) return emptyList()
        val newestFirst = ArrayList<String>()
        var used = 0L
        for (line in lines.asReversed()) {
            if (line.isBlank()) continue
            val lineBytes = line.toByteArray(Charsets.UTF_8).size.toLong() + 1L
            if (lineBytes > cap) continue
            if (used == 0L) {
                newestFirst.add(line)
                used = lineBytes
            } else if (used + lineBytes <= target) {
                newestFirst.add(line)
                used += lineBytes
            } else {
                // 保留连续后缀，避免中间挖洞让日志顺序失真。
                break
            }
        }
        newestFirst.reverse()
        return newestFirst
    }

    private fun trimTarget(cap: Long): Long = (cap - cap / 4L).coerceAtLeast(1L)

    private fun buildEntry(
        now: Long,
        component: String,
        event: String,
        details: Map<String, Any?>,
    ): String {
        val safeDetails = sanitizeMapEntries(
            map = details,
            depth = 0,
            rootSeen = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>()).also {
                it.add(details)
            },
        )
        val full = encodeEntry(now, component, event, safeDetails)
        val fullBytes = full.toByteArray(Charsets.UTF_8).size + 1
        if (fullBytes <= MAX_ENTRY_BYTES) return full

        // 防止超多嵌套字段把单行撑到 4KB 以上；只保留大小与错误标记，不保留任何 details 内容。
        val overflowDetails = linkedMapOf<String, Any?>(
            "stage" to "diagnostic_overflow",
            "ok" to false,
            "count" to fullBytes,
        )
        return encodeEntry(now, component, event, overflowDetails)
    }

    private fun encodeEntry(
        now: Long,
        component: String,
        event: String,
        details: Map<String, Any?>,
    ): String {
        val sb = StringBuilder(192)
        sb.append("{\"ts\":").append(now)
        sb.append(",\"component\":")
        appendJsonString(sb, component)
        sb.append(",\"event\":")
        appendJsonString(sb, event)
        sb.append(",\"details\":")
        appendJsonValue(sb, details)
        sb.append('}')
        return sb.toString()
    }

    private fun sanitizeMapEntries(
        map: Map<*, *>,
        depth: Int,
        rootSeen: MutableSet<Any>,
    ): LinkedHashMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val total = try {
            map.size
        } catch (_: Throwable) {
            0
        }
        var emitted = 0
        for ((rawKeyValue, rawValue) in map) {
            if (emitted >= MAX_DETAIL_FIELDS) {
                out["_omittedFields"] = (total - emitted).coerceAtLeast(0)
                break
            }
            emitted += 1

            val rawKey = when (rawKeyValue) {
                null -> "null"
                is String -> rawKeyValue
                else -> safeToString(rawKeyValue)
            }
            // 键名同样不能夹带 6 位以上数字（如把订单号当动态键名）；含长数字就直接摘要化。
            val keyIsSafe =
                rawKey.isNotEmpty() && !LONG_DIGIT_RUN.containsMatchIn(rawKey) && SAFE_KEY.matches(rawKey)
            val outputKey = if (keyIsSafe) {
                rawKey
            } else {
                "redacted_key_${digestPrefix(rawKey.toByteArray(Charsets.UTF_8))}"
            }
            val normalized = normalizeKey(rawKey)

            out[outputKey] = when {
                // 非法键名本身可能夹带原文；键和值都只留可机器解析的摘要。
                !keyIsSafe -> fingerprintValue(rawValue)
                isSensitiveKey(normalized) -> fingerprintValue(rawValue)
                else -> sanitizeValue(rawValue, normalized, depth + 1, rootSeen)
            }
        }
        return out
    }

    private fun sanitizeValue(
        value: Any?,
        normalizedKey: String,
        depth: Int,
        seen: MutableSet<Any>,
    ): Any? {
        return when (value) {
            null -> null
            is Boolean -> value
            is Byte, is Short, is Int, is Long -> sanitizeWholeNumber((value as Number).toLong(), normalizedKey)
            is Float -> sanitizeDecimalValue(value.isFinite(), value.toString(), normalizedKey, value)
            is Double -> sanitizeDecimalValue(value.isFinite(), value.toString(), normalizedKey, value)
            is Number -> sanitizeOtherNumber(value, normalizedKey)
            is Char -> sanitizeInlineText(value.toString())
            is CharSequence -> sanitizeInlineText(value.toString())
            is Enum<*> -> sanitizeInlineText(value.name)
            is ByteArray -> fingerprintBytes(value)
            is Map<*, *> -> sanitizeNestedMap(value, depth, seen)
            is Array<*> -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is IntArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is LongArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is ShortArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is FloatArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is DoubleArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is BooleanArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is CharArray -> sanitizeCollection(value, value.asIterable(), normalizedKey, depth, seen)
            is Iterable<*> -> sanitizeCollection(value, value, normalizedKey, depth, seen)
            else -> fingerprintValue(value)
        }
    }

    private fun sanitizeWholeNumber(value: Long, normalizedKey: String): Any {
        if (isTrustedNumericKey(normalizedKey)) return value
        val digits = value.toString().removePrefix("-")
        return if (digits.length >= MIN_DIGITS_TO_MASK) {
            // 未知字段里的长整数可能是账号/订单号，统一遮住，不冒泄露风险。
            "*".repeat(digits.length)
        } else {
            value
        }
    }

    private fun sanitizeDecimalValue(
        finite: Boolean,
        text: String,
        normalizedKey: String,
        original: Number,
    ): Any {
        if (!finite || !JSON_NUMBER.matches(text)) return fingerprint(text)
        if (isTrustedNumericKey(normalizedKey)) return original
        val masked = maskLongDigitRuns(text)
        return if (masked == text) original else masked
    }

    private fun sanitizeOtherNumber(value: Number, normalizedKey: String): Any {
        val text = safeToString(value)
        if (!JSON_NUMBER.matches(text)) return fingerprint(text)
        if (isTrustedNumericKey(normalizedKey)) {
            return text.toLongOrNull() ?: text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fingerprint(text)
        }
        val masked = maskLongDigitRuns(text)
        if (masked != text) return masked
        return text.toLongOrNull() ?: text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fingerprint(text)
    }

    private fun sanitizeInlineText(raw: String): Any {
        val hasControlChar = raw.any { ch ->
            ch == '\n' || ch == '\r' || ch.code < 0x20 || ch.code == 0x7f
        }
        if (hasControlChar || raw.length > MAX_INLINE_STRING_CHARS) {
            return fingerprint(raw)
        }
        return maskLongDigitRuns(raw)
    }

    private fun sanitizeNestedMap(
        map: Map<*, *>,
        depth: Int,
        seen: MutableSet<Any>,
    ): Any? {
        if (depth > MAX_NESTING_DEPTH) return linkedMapOf("_omitted" to "max_depth")
        if (!seen.add(map)) return linkedMapOf("_omitted" to "cycle")
        return try {
            sanitizeMapEntries(map, depth, seen)
        } finally {
            seen.remove(map)
        }
    }

    private fun sanitizeCollection(
        container: Any,
        items: Iterable<*>,
        normalizedKey: String,
        depth: Int,
        seen: MutableSet<Any>,
    ): Any? {
        if (depth > MAX_NESTING_DEPTH) return linkedMapOf("_omitted" to "max_depth")
        if (!seen.add(container)) return linkedMapOf("_omitted" to "cycle")
        return try {
            val out = ArrayList<Any?>()
            var emitted = 0
            var omitted = 0
            for (item in items) {
                if (emitted < MAX_COLLECTION_ITEMS) {
                    out.add(sanitizeValue(item, normalizedKey, depth + 1, seen))
                    emitted += 1
                } else {
                    omitted += 1
                }
            }
            if (omitted > 0) out.add(linkedMapOf("_omittedItems" to omitted))
            out
        } finally {
            seen.remove(container)
        }
    }

    private fun isSensitiveKey(normalized: String): Boolean {
        if (normalized in SENSITIVE_EXACT_KEYS) return true
        if (SENSITIVE_KEY_PARTS.any { normalized.contains(it) }) return true
        if (normalized == "context") return false
        return normalized.startsWith("text") ||
            normalized.endsWith("text") ||
            normalized.endsWith("lines") ||
            normalized.startsWith("msg") ||
            normalized.endsWith("msg")
    }

    private fun isTrustedNumericKey(normalized: String): Boolean {
        if (normalized in TRUSTED_NUMERIC_KEYS) return true
        return normalized.endsWith("ms") ||
            normalized.endsWith("count") ||
            normalized.endsWith("bytes") ||
            normalized.endsWith("length") ||
            normalized.endsWith("size")
    }

    private fun normalizeKey(key: String): String = buildString(key.length) {
        for (ch in key) {
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9') {
                append(ch.lowercaseChar())
            }
        }
    }

    private fun sanitizeIdentifier(value: String): String {
        if (value.isNotEmpty() && value.length <= MAX_IDENTIFIER_CHARS && SAFE_IDENTIFIER.matches(value)) {
            // 即使是合法标识符，6 位以上连续数字也要遮住，避免有人把订单号塞进 event 名。
            return maskLongDigitRuns(value)
        }
        return "redacted_${digestPrefix(value.toByteArray(Charsets.UTF_8))}_${value.length}"
    }

    private fun fingerprintValue(value: Any?): Any? {
        if (value == null) return null
        return when (value) {
            is String -> fingerprint(value)
            is ByteArray -> fingerprintBytes(value)
            else -> fingerprint(safeToString(value))
        }
    }

    private fun fingerprint(raw: String): Map<String, Any> = linkedMapOf(
        "sha256" to digestPrefix(raw.toByteArray(Charsets.UTF_8)),
        "length" to raw.length,
    )

    private fun fingerprintBytes(bytes: ByteArray): Map<String, Any> = linkedMapOf(
        "sha256" to digestPrefix(bytes),
        "length" to bytes.size,
    )

    private fun safeToString(value: Any): String = try {
        value.toString()
    } catch (_: Throwable) {
        "<unprintable>"
    }

    private fun maskLongDigitRuns(input: String): String =
        LONG_DIGIT_RUN.replace(input) { match -> "*".repeat(match.value.length) }

    private fun digestPrefix(bytes: ByteArray): String = try {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(8)
        for (i in 0 until 4) {
            val b = digest[i].toInt() and 0xff
            sb.append(HEX_DIGITS[b ushr 4]).append(HEX_DIGITS[b and 0x0f])
        }
        sb.toString()
    } catch (_: Throwable) {
        "00000000"
    }

    private fun appendJsonValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(value)
            is String -> appendJsonString(sb, value)
            is Int, is Long, is Short, is Byte -> sb.append(value.toString())
            is Float -> if (value.isFinite() && JSON_NUMBER.matches(value.toString())) {
                sb.append(value.toString())
            } else {
                appendJsonString(sb, value.toString())
            }
            is Double -> if (value.isFinite() && JSON_NUMBER.matches(value.toString())) {
                sb.append(value.toString())
            } else {
                appendJsonString(sb, value.toString())
            }
            is Number -> {
                val text = safeToString(value)
                if (JSON_NUMBER.matches(text)) sb.append(text) else appendJsonString(sb, maskLongDigitRuns(text))
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((key, child) in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendJsonString(sb, key?.toString() ?: "null")
                    sb.append(':')
                    appendJsonValue(sb, child)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendJsonValue(sb, item)
                }
                sb.append(']')
            }
            else -> appendJsonString(sb, maskLongDigitRuns(safeToString(value)))
        }
    }

    private fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u")
                    val hex = ch.code.toString(16)
                    repeat(4 - hex.length) { sb.append('0') }
                    sb.append(hex)
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private fun readLines(file: File): List<String> {
        if (!file.isFile) return emptyList()
        val content = file.readText(Charsets.UTF_8)
        if (content.isEmpty()) return emptyList()
        return content.split('\n')
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
    }

    private fun writeLinesAtomically(file: File, lines: List<String>) {
        val content = buildString {
            for (line in lines) {
                append(line)
                append('\n')
            }
        }
        writeBytesAtomically(file, content.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesAtomically(file: File, bytes: ByteArray) {
        ensureParent(file)
        val tmp = tempFileFor(file)
        try {
            FileOutputStream(tmp, false).use { it.write(bytes) }
            if (tmp.renameTo(file)) return
            // Windows 上目标存在时 renameTo 可能失败；删旧文件后再换入。
            if (!file.exists() || file.delete()) {
                if (tmp.renameTo(file)) return
            }
            FileOutputStream(file, false).use { it.write(bytes) }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun clearLocked(file: File) {
        val tmp = tempFileFor(file)
        if (tmp.exists()) tmp.delete()
        if (!file.exists()) return
        if (file.delete()) return
        if (file.isFile) {
            FileOutputStream(file, false).use { }
        }
    }

    private fun ensureParent(file: File) {
        val parent = file.absoluteFile.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
    }

    private fun tempFileFor(file: File): File =
        File(file.absoluteFile.parentFile, "${file.name}.tmp")

    private fun endsWithNewline(file: File): Boolean {
        if (!file.isFile) return true
        val length = file.length()
        if (length == 0L) return true
        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(length - 1)
                raf.read() == '\n'.code
            }
        } catch (_: Throwable) {
            false
        }
    }
}

/** [DiagnosticLog] 的短别名，方便调用方写成 `DiagLog.log(...)`。 */
object DiagLog {
    const val DEFAULT_MAX_BYTES: Long = DiagnosticLog.DEFAULT_MAX_BYTES

    fun init(context: Context, maxBytes: Long = DEFAULT_MAX_BYTES) =
        DiagnosticLog.init(context, maxBytes)

    internal fun initForTest(file: File, maxBytes: Long = DEFAULT_MAX_BYTES) =
        DiagnosticLog.initForTest(file, maxBytes)

    fun append(component: String, event: String, details: Map<String, Any?> = emptyMap()) =
        DiagnosticLog.append(component, event, details)

    fun log(component: String, event: String, details: Map<String, Any?> = emptyMap()) =
        DiagnosticLog.log(component, event, details)

    fun readAll(): List<String> = DiagnosticLog.readAll()

    fun recentLines(limit: Int): List<String> = DiagnosticLog.recentLines(limit)

    fun clear() = DiagnosticLog.clear()

    fun sizeBytes(): Long = DiagnosticLog.sizeBytes()

    /**
     * 把全部诊断日志写到 App 外部私有目录 `/sdcard/Android/data/<pkg>/files/diagnostics_export.txt`（v0.7.5）。
     * 只用于排障：内容与「复制诊断信息」完全一致，本身已经脱敏。成功返回文件绝对路径，失败返回 null。
     */
    fun exportToExternal(context: Context): String? = try {
        val dir = context.getExternalFilesDir(null) ?: return null
        if (!dir.exists()) dir.mkdirs()
        val out = File(dir, "diagnostics_export.txt")
        out.writeText(readAll().joinToString("\n"), Charsets.UTF_8)
        out.absolutePath
    } catch (_: Throwable) {
        null
    }
}