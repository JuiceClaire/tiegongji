package com.tiegongji.domain.parse

/** 场景识别：包名 + all 关键词全命中 + any 关键词至少一个 */
class SceneClassifier(private val rules: RuleSet) {

    fun classify(pkg: String?, normalizedText: String): SceneRule? =
        rules.scenes.firstOrNull { rule ->
            val pkgOk = rule.pkg == null || pkg == null || rule.pkg == pkg
            if (!pkgOk) return@firstOrNull false
            val allOk = rule.all.isEmpty() || rule.all.all { normalizedText.contains(it) }
            if (!allOk) return@firstOrNull false
            rule.any.isEmpty() || rule.any.any { normalizedText.contains(it) }
        }
}
