package com.tiegongji88.ai

import android.content.Context
import com.tiegongji88.auto.ocr.OcrLine
import com.tiegongji88.diagnostics.DiagLog
import java.time.Year

/**
 * 截图 → OCR 行 → 通用视觉分块 → 本地模型逐块抽取 → 机械证据校验 → 草稿。
 *
 * 不再使用支付关键词锚点、RulesFastPath 或版式语义规则：
 * 1. [ScreenshotLayoutPlanner] 只按 OCR 坐标切出候选视觉单元；
 * 2. 每个单元由本地模型提取一笔订单（金额/商户/日期/方向）；
 * 3. 校验器只接受 OCR 原文中能找到证据的结果；
 * 4. 单笔详情页再补一次“全称”标签附近的小上下文提取。
 */
class ScreenshotAiParser(context: Context) {

    private val appContext = context.applicationContext

    suspend fun parse(
        lines: List<OcrLine>,
        categories: List<AiCategoryOption>,
        contextYear: Int = Year.now().value,
        payAppHint: String? = null,
    ): List<ParsedDraft> {
        val t0 = System.currentTimeMillis()
        when (val status = ModelStore.status(appContext)) {
            is ModelStatus.Ready -> Unit
            is ModelStatus.Invalid -> throw AiModelUnavailableException(status.reason)
            ModelStatus.Missing -> throw AiModelUnavailableException(
                "还没有导入本地 AI 模型。请先到「设置 → 本地 AI 模型」导入 ${ModelFilePolicy.fileName}。"
            )
        }

        val aiLines = lines
            .asSequence()
            .filter { it.text.isNotBlank() }
            .sortedWith(
                compareBy<OcrLine> { it.top }
                    .thenBy { it.left }
                    .thenBy { it.bottom }
                    .thenBy { it.right },
            )
            .mapIndexed { index, line ->
                AiOcrLine(
                    id = index,
                    text = line.text.trim(),
                    score = line.score,
                    left = line.left,
                    top = line.top,
                    right = line.right,
                    bottom = line.bottom,
                )
            }
            .toList()
        if (aiLines.isEmpty()) return emptyList()

        val units = ScreenshotLayoutPlanner.plan(aiLines)
        DiagLog.log(
            "ai",
            "parse_start",
            mapOf(
                "lineCount" to aiLines.size,
                "unitCount" to units.size,
                "categoryCount" to categories.size,
            ),
        )
        if (units.isEmpty()) {
            DiagLog.log("ai", "parse_ok", mapOf("durationMs" to 0L, "draftCount" to 0, "unitCount" to 0))
            return emptyList()
        }

        val engine = LocalAiEngine.get(appContext)
        val bestByKey = LinkedHashMap<String, ParsedDraft>()
        var parseFailures = 0

        for ((index, unit) in units.withIndex()) {
            val w0 = System.currentTimeMillis()
            val prompt = AiPromptBuilder.buildBlockPrompt(unit)
            val schema = AiPromptBuilder.buildBlockSchema()
            val gen = engine.generate(
                prompt,
                schema,
                maxOutputTokens = BLOCK_MAX_TOKENS,
                // GPU 输出乱码时 LocalAiEngine 会据此自动切 CPU 重跑；不要把坏输出当“没订单”。
                accept = AiResponseValidator::isJsonObject,
            )
            val extraction = try {
                AiResponseValidator.parseBlock(gen.rawText, unit, contextYear)
            } catch (e: AiParseException) {
                parseFailures++
                DiagLog.log(
                    "ai",
                    "block_parse_failed",
                    mapOf("unit" to index, "error" to e.javaClass.simpleName),
                )
                null
            }
            if (extraction == null) {
                DiagLog.log(
                    "ai",
                    "block_no_order",
                    mapOf("unit" to index, "durationMs" to (System.currentTimeMillis() - w0)),
                )
                continue
            }

            val draft = ParsedDraft(
                kind = extraction.kind,
                amountCents = extraction.amountCents,
                merchant = extraction.merchant,
                merchantLegal = "",
                dateIso = extraction.dateIso,
                // 分类先不逼 0.8B 模型猜；让用户在确认页一眼选对，避免错误分类污染账本。
                suggestedCategoryName = null,
                needsReview = true,
                sourceLines = unit.map { it.text },
                payAppLabel = payAppHint?.takeIf { it.isNotBlank() } ?: "未知",
                confidence = if (extraction.reviewReasons.isEmpty()) "medium" else "low",
                reviewReasons = (extraction.reviewReasons + "category_missing").distinct(),
            )
            val key = "${extraction.amountLineId}:${extraction.merchantLineId}"
            val old = bestByKey[key]
            if (old == null || score(draft) > score(old)) bestByKey[key] = draft

            DiagLog.log(
                "ai",
                "unit_order",
                mapOf(
                    "unit" to index,
                    "hasDate" to (draft.dateIso != null),
                    "durationMs" to (System.currentTimeMillis() - w0),
                ),
            )
        }

        val drafts = bestByKey.values.toMutableList()
        if (drafts.size == 1) {
            val draft = drafts[0]
            val dateIso = draft.dateIso ?: AiResponseValidator.uniqueDate(aiLines, contextYear)
            var legal = ""
            val legalContext = legalContext(aiLines)
            if (legalContext.isNotEmpty()) {
                val legalGen = runCatching {
                    engine.generate(
                        AiPromptBuilder.buildLegalPrompt(legalContext),
                        AiPromptBuilder.buildLegalSchema(),
                        maxOutputTokens = LEGAL_MAX_TOKENS,
                        accept = AiResponseValidator::isJsonObject,
                    )
                }.getOrNull()
                if (legalGen != null) {
                    legal = runCatching {
                        AiResponseValidator.parseLegal(legalGen.rawText, legalContext)
                    }.getOrNull().orEmpty()
                }
            }
            val reasons = draft.reviewReasons.toMutableList()
            if (dateIso == null && "date_missing" !in reasons) reasons += "date_missing"
            drafts[0] = draft.copy(
                dateIso = dateIso,
                merchantLegal = legal,
                needsReview = true,
                reviewReasons = reasons.distinct(),
            )
        }

        if (drafts.isEmpty() && parseFailures > 0) {
            throw AiParseException("本地 AI 没有返回可解析的账单 JSON，请重试。")
        }

        DiagLog.log(
            "ai",
            "parse_ok",
            mapOf(
                "durationMs" to (System.currentTimeMillis() - t0),
                "draftCount" to drafts.size,
                "unitCount" to units.size,
                "parseFailures" to parseFailures,
            ),
        )
        return drafts
    }

    private fun legalContext(lines: List<AiOcrLine>): List<AiOcrLine> {
        val ordered = AiPromptBuilder.orderForReading(lines)
        val labelIndex = ordered.indexOfFirst { it.text.contains("全称") }
        if (labelIndex < 0) return emptyList()
        val label = ordered[labelIndex]
        val rowTolerance = (label.bottom - label.top).coerceAtLeast(16f) * 0.8f
        val context = LinkedHashSet<AiOcrLine>()
        context += label
        // OCR 几像素抖动会把同一视觉行的左右列排反；把标签同一横带的行都带上。
        ordered.filter { it.id != label.id && kotlin.math.abs(it.top - label.top) <= rowTolerance }
            .forEach { context += it }
        // 兼容“标签一行、公司名在下一行”的详情页。
        ordered.drop(labelIndex + 1).firstOrNull { it !in context }?.let { context += it }
        return context.take(4).toList()
    }

    private fun score(draft: ParsedDraft): Int =
        (if (draft.amountCents != null) 8 else 0) +
            (if (draft.dateIso != null) 4 else 0) +
            (if (draft.merchant.isNotBlank()) 2 else 0) +
            (if (!draft.needsReview) 1 else 0)

    companion object {
        private const val BLOCK_MAX_TOKENS = 128
        private const val LEGAL_MAX_TOKENS = 48
    }
}
