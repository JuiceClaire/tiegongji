package com.tiegongji.domain.parse

/**
 * 文本归一化：
 * 1. 拼接 title + text
 * 2. 全角 -> 半角、去零宽字符、去 \r
 * 3. 逐行 trim / 去空 / 去掉纯导航词行
 * 4. 去重（保序）
 *
 * 注意：不要在这里删掉"微信""支付宝"——场景识别还要用它们。
 */
class TextNormalizer(private val rules: RuleSet) {

    private val zeroWidth = setOf(
        '\u200B', '\u200C', '\u200D', '\u200E', '\u200F', '\uFEFF', '\u2060',
    )

    fun normalize(title: String?, text: String): String {
        val joined = buildString(title?.length ?: 0 + text.length + 2) {
            if (!title.isNullOrBlank()) {
                append(title)
                append('\n')
            }
            append(text)
        }

        val sb = StringBuilder(joined.length)
        for (ch in joined) {
            if (ch in zeroWidth) continue
            when (ch) {
                '\r' -> Unit
                '　' -> sb.append(' ')
                '．' -> sb.append('.')
                '，' -> sb.append(',')
                '：' -> sb.append(':')
                '；' -> sb.append(';')
                '（' -> sb.append('(')
                '）' -> sb.append(')')
                '！' -> sb.append('!')
                '？' -> sb.append('?')
                '－' -> sb.append('-')
                '／' -> sb.append('/')
                '％' -> sb.append('%')
                '＋' -> sb.append('+')
                '＝' -> sb.append('=')
                else -> {
                    if (ch in '０'..'９') {
                        sb.append('0' + (ch - '０'))
                    } else if (ch in 'Ａ'..'Ｚ') {
                        sb.append('A' + (ch - 'Ａ'))
                    } else if (ch in 'ａ'..'ｚ') {
                        sb.append('a' + (ch - 'ａ'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }

        val stripSet = rules.stripWords.toHashSet()
        val seen = LinkedHashSet<String>()
        for (line in sb.toString().split('\n')) {
            val trimmed = line.trim().replace(Regex("\\s{2,}"), " ")
            if (trimmed.isEmpty()) continue
            if (trimmed in stripSet) continue
            // 纯符号行（如 "·"、"|"）跳过
            if (trimmed.all { !it.isLetterOrDigit() && it != '¥' }) continue
            seen += trimmed
        }
        return seen.joinToString("\n")
    }

    /** 去掉括号内的分店信息，作为词典 key */
    fun normalizeMerchantKey(merchant: String): String =
        merchant
            .replace(Regex("[（(][^）)]*[）)]"), "")
            .replace(Regex("\\s+"), "")
            .trim()
            .trim('，', ',', '。', '.', ':', '：')
}
