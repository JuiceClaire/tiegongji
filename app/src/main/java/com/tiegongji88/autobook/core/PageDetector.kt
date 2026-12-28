package com.tiegongji88.autobook.core

import com.tiegongji88.autobook.model.PageSnapshot
import com.tiegongji88.autobook.model.RuleConfig

/**
 * 页面判定（文档 6.2）：包名白名单 + 否定信号一票否决 +
 * （至少一个强信号，或至少两个弱信号）。
 * 金额格式本身算 1 个弱信号；windowClass 只做可选加权，绝不强制依赖
 * （原 App 的真实类名没有还原，强制依赖会在真机上大量误杀）。
 */
class PageDetector(private val rules: RuleConfig = RuleConfig()) {

    fun isPaymentPage(page: PageSnapshot, sanitizedText: String): Boolean {
        // 白名单外一概不看（AC-20：系统设置等 App 不得触发任何采集解析）
        if (page.packageName !in rules.allowedPackages) return false

        val text = sanitizedText
        if (rules.negativeSignals.any { text.contains(it) }) return false
        if (rules.strongSignals.any { text.contains(it) }) return true

        // 弱信号：每个词最多记 1 个；金额正则命中额外记 1 个
        var weak = rules.weakSignals.count { text.contains(it) }
        if (AMOUNT_REGEX.containsMatchIn(text)) weak++

        // windowClass 可选加权：命中支付类窗口名再补 1 个弱信号
        val windowClass = page.windowClass
        if (!windowClass.isNullOrBlank() && WINDOW_CLASS_HINTS.any { windowClass.contains(it, ignoreCase = true) }) {
            weak++
        }
        return weak >= 2
    }

    companion object {
        /** 文档 6.2 的弱信号金额格式；¥(U+00A5) 与 ￥(U+FFE5) 都要认。 */
        val AMOUNT_REGEX = Regex("[¥￥]\\s*\\d+(\\.\\d{1,2})?")

        private val WINDOW_CLASS_HINTS = listOf("pay", "result", "transfer", "detail")
    }
}