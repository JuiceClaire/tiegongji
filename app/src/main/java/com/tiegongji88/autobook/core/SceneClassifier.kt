package com.tiegongji88.autobook.core

import com.tiegongji88.autobook.model.Platform
import com.tiegongji88.autobook.model.RuleConfig
import com.tiegongji88.autobook.model.SceneType

/**
 * 场景分类（文档 6.4）。按 SceneRuleSet 的列表顺序逐条匹配，第一条命中即返回，
 * 因此红包场景天然优先于普通收款/转出。包名与场景平台不符直接跳过该规则，
 * 最终无命中返回 null（上层记 SCENE_UNKNOWN 并忽略）。
 */
object SceneClassifier {

    fun classify(packageName: String, text: String, rules: RuleConfig = RuleConfig()): SceneType? {
        val platform = platformOf(packageName, text) ?: return null
        for (rule in rules.sceneRules.rules) {
            if (rule.scene.platform != platform) continue
            if (rule.requiredAll.isNotEmpty() && rule.requiredAll.any { !text.contains(it) }) continue
            if (rule.requiredAny.isNotEmpty() && rule.requiredAny.none { text.contains(it) }) continue
            if (rule.excluded.any { text.contains(it) }) continue
            return rule.scene
        }
        return null
    }

    /**
     * 平台 ↔ 包名映射写死在这里而不是读配置：allowedPackages 是可扩的白名单，
     * 但「哪个包属于哪个平台」是产品事实，不随配置漂移。
     *
     * 其它包名只有 debug 的 DebugPayActivity（本 App 包名）会走到：按模拟页文案里的
     * 「微信 / 支付宝」判断平台。Release 下非白名单包在流水线入口就被 PACKAGE_NOT_ALLOWED 拦掉。
     */
    private fun platformOf(packageName: String, text: String): Platform? = when (packageName) {
        WECHAT_PACKAGE -> Platform.WECHAT
        ALIPAY_PACKAGE -> Platform.ALIPAY
        else -> when {
            text.contains("支付宝") -> Platform.ALIPAY
            text.contains("微信") -> Platform.WECHAT
            else -> null
        }
    }

    private const val WECHAT_PACKAGE = "com.tencent.mm"
    private const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
}