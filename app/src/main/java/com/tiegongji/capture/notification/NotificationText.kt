package com.tiegongji.capture.notification

import android.app.Notification

/**
 * 从通知里抽文本。汇总多个 extra 再按行去重：
 * 有些 App 把完整内容放在 BIG_TEXT / TEXT_LINES，EXTRA_TEXT 只是截断版。
 */
object NotificationText {

    fun title(notification: Notification): String? {
        val extraTitle = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val conversation = notification.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?.toString()?.trim()
        return extraTitle ?: conversation
    }

    fun body(notification: Notification): String {
        val extras = notification.extras
        val parts = ArrayList<CharSequence?>(6)
        parts += extras.getCharSequence(Notification.EXTRA_TEXT)
        parts += extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        parts += extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { parts += it }

        val seen = LinkedHashSet<String>()
        for (part in parts) {
            val text = part?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) seen += text
        }
        return seen.joinToString("\n")
    }
}
