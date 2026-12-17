// 移植自拾账（Photo Ledger）engine 模块 DraftNormalizer.kt，MIT License，
// Copyright (c) 2026 p-nickzhang-q。
// 改动：包名；JSON 解析从 kotlinx.serialization 换成 org.json（Android 内置，
// JVM 单测用 org.json:json 补真实现）；金额锚定/上限/needsReview 口径保留。
// 详见工程根 THIRD_PARTY_NOTICES.md。
package com.tiegongji88.auto.parse

import org.json.JSONObject

/**
 * 提取输出 → [Draft] 的解析与口径归一。
 *
 * 职责：字段级校验与契约归一（类别须在用户列表内、金额非负且 <100 万）。
 * 本阶段无 LLM，输入来自规则路径或未来的云端兜底，契约一致。
 */
object DraftNormalizer {

    fun parse(raw: String, categories: List<String>): Draft {
        val root = try {
            JSONObject(raw)
        } catch (e: Exception) {
            throw ExtractionParseException("输出不是合法 JSON 对象：${raw.take(120)}", e)
        }

        val missing = REQUIRED_FIELDS.filter { !root.has(it) }
        if (missing.isNotEmpty()) {
            throw ExtractionParseException("缺少必需字段：$missing")
        }

        // merchant 缺失/留空均合法（详情页后补）
        val merchant = root.optString("merchant", "")
        val amount = root.optDouble("amountPaid", Double.NaN)
        if (amount.isNaN()) throw ExtractionParseException("amountPaid 不是数字：${root.opt("amountPaid")}")
        if (amount < 0) throw ExtractionParseException("amountPaid 为负：$amount")
        // 个人消费合理上限与 OcrPostProcessor.normalizeAmount 同口径：
        // 状态栏数字被抄成天文数字的事故必须在源头拦下
        if (amount >= 1_000_000.0) throw ExtractionParseException("金额超出合理范围（>100 万），识别结果不可信")
        val datePaid = root.optString("datePaid", "")
        if (!root.has("datePaid")) throw ExtractionParseException("缺少必需字段：[datePaid]")
        val category = root.optString("category", "")
        if (category !in categories) {
            throw ExtractionParseException("类别不在用户列表中：$category")
        }

        return Draft(
            merchant = merchant,
            amountPaid = amount,
            datePaid = datePaid,
            category = category,
        )
    }

    /**
     * 金额锚定 + 交叉验证收口（上游引擎 ExtractionEngine 的确定性部分）：
     * 唯一货币金额且输出无候选背书 → 强改；改完再跑 needsReview 标记。
     */
    fun finalize(draft: Draft, material: OcrPostProcessor.StructuredMaterial): Draft {
        val anchored = OcrPostProcessor.anchorAmount(draft, material)
        val dateCandidates = material.normalizedDates.map { it.take(10) }.distinct()
        return anchored.copy(
            needsReview = anchored.needsReview ||
                OcrPostProcessor.needsReview(anchored, material, dateCandidates),
        )
    }

    private val REQUIRED_FIELDS = listOf("amountPaid", "datePaid", "category")
}