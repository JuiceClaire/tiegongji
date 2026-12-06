package com.tiegongji.domain.parse

import com.tiegongji.domain.model.Direction
import com.tiegongji.domain.model.MissingField
import com.tiegongji.domain.model.Scene
import com.tiegongji.domain.model.TxnDraft

data class StageTrace(val name: String, val detail: String)

data class ParseTrace(val text: String, val stages: List<StageTrace>)

sealed interface ParseResult {
    data class Drafted(val draft: TxnDraft, val trace: ParseTrace) : ParseResult
    data class Rejected(val reason: String, val trace: ParseTrace) : ParseResult
}

/**
 * 解析流水线：9 个纯函数阶段，输出可解释的 trace（存入 raw_event，供调试页看）。
 * 全流程零 Android 依赖，JVM 单测直接跑。
 */
class ParsePipeline(
    private val rules: RuleSet,
    private val lookup: MerchantCategoryLookup,
) {
    private val normalizer = TextNormalizer(rules)
    private val amountExtractor = AmountExtractor(rules)
    private val sceneClassifier = SceneClassifier(rules)
    private val directionResolver = DirectionResolver(rules)
    private val merchantExtractor = MerchantExtractor(rules)
    private val accountResolver = AccountResolver(rules)
    private val categoryResolver = CategoryResolver(rules, lookup)

    fun parse(raw: RawEvent): ParseResult {
        val stages = ArrayList<StageTrace>(9)
        val text = normalizer.normalize(raw.title, raw.text)
        stages += StageTrace("normalize", text.replace('\n', '|'))
        if (text.isBlank()) {
            return ParseResult.Rejected("empty_text", ParseTrace(text, stages))
        }

        val scene = sceneClassifier.classify(raw.pkg, text)
        stages += StageTrace("scene", scene?.id ?: "UNKNOWN")

        val amount = amountExtractor.extract(text)
        stages += StageTrace(
            "amount",
            if (amount.cents == null) {
                "none; candidates=${amount.candidates.map { it.raw }}"
            } else {
                "cents=${amount.cents}; raw=${amount.raw}; ambiguous=${amount.ambiguous}"
            },
        )
        if (amount.cents == null) {
            return ParseResult.Rejected("no_amount", ParseTrace(text, stages))
        }

        val dirResult = directionResolver.resolve(scene, text)
        stages += StageTrace("direction", "${dirResult.direction ?: "null"}; ${dirResult.reason}")

        val merchant = merchantExtractor.extract(text, allowFallback = scene != null)
        stages += StageTrace("merchant", merchant ?: "null")

        val account = accountResolver.resolve(text)
        stages += StageTrace("account", account ?: "null")

        val category = categoryResolver.resolve(merchant, text)
        stages += StageTrace(
            "category",
            category?.let { "${it.category}(user=${it.userConfirmed})" } ?: "null",
        )

        val direction = dirResult.direction ?: Direction.EXPENSE
        val signedAmount = if (direction == Direction.INCOME) {
            amount.cents
        } else {
            -amount.cents
        }

        val truncated = text.endsWith("…") || text.endsWith("...") || text.lines().size <= 1
        val confidence = Confidence.score(
            hasAmount = true,
            ambiguousAmount = amount.ambiguous,
            direction = dirResult.direction,
            scene = scene,
            merchant = merchant,
            category = category,
            truncated = truncated,
        )
        stages += StageTrace("confidence", "%.2f".format(confidence))

        val fingerprint = Fingerprint.of(raw.pkg, text, signedAmount, raw.postedAt)
        stages += StageTrace("fingerprint", fingerprint)

        val missing = buildSet {
            if (dirResult.direction == null) add(MissingField.DIRECTION)
            if (merchant.isNullOrBlank()) add(MissingField.MERCHANT)
            if (category == null) add(MissingField.CATEGORY)
        }

        val trace = ParseTrace(text, stages)

        if (confidence < Confidence.DRAFT_THRESHOLD) {
            return ParseResult.Rejected(
                "low_confidence:%.2f".format(confidence),
                trace,
            )
        }

        val draft = TxnDraft(
            occurredAt = raw.postedAt,
            amountCents = signedAmount,
            direction = direction,
            category = category?.category,
            account = account,
            merchant = merchant,
            note = null,
            scene = Scene.ofId(scene?.id),
            confidence = confidence,
            fingerprint = fingerprint,
            missing = missing,
        )
        return ParseResult.Drafted(draft, trace)
    }
}
