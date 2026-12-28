package com.tiegongji88.ai

import com.tiegongji88.data.model.TxnKind
import org.json.JSONArray
import org.json.JSONObject

/**
 * 给端侧小模型的短合同。
 *
 * 小模型一次只读一个视觉单元、只提取一笔订单，输出 4 个简单字段；
 * 商户全称再单独问一次（只给“全称”标签附近 3 行），避免整页上下文互相干扰。
 * 所有枚举都用 ASCII 代码，避免分词器在中文枚举上退化。
 */
object AiPromptBuilder {
    const val NONE = "NONE"

    val ALLOWED_PAY_APPS: List<String> = listOf(
        "微信", "支付宝", "美团", "美团外卖", "抖音", "抖音极速版", "未知",
    )

    val PAY_APP_CODES: List<Pair<String, String>> = listOf(
        "wechat" to "微信",
        "alipay" to "支付宝",
        "meituan" to "美团",
        "meituan_wm" to "美团外卖",
        "douyin" to "抖音",
        "douyin_lite" to "抖音极速版",
        "unknown" to "未知",
    )

    /** 分类排序规则仍供旧测试/界面辅助使用；当前解析器不把分类交给小模型猜。 */
    fun categoryChoices(categories: List<AiCategoryOption>): List<AiCategoryOption> =
        categories.asSequence()
            .map { AiCategoryOption(it.name.trim(), it.kind) }
            .filter { it.name.isNotEmpty() }
            .distinctBy { it.kind to it.name }
            .sortedWith(compareBy<AiCategoryOption> { it.kind != TxnKind.EXPENSE }.thenBy { it.name })
            .toList()

    fun buildBlockPrompt(lines: List<AiOcrLine>): String = buildString {
        appendLine("从下面这段支付截图OCR提取一笔订单，只输出JSON；如果这段不是订单，amount和merchant填\"\"。")
        appendLine("示例OCR：某超市 / -12.34 / 交易成功 / 订单金额 12.66 / 立减 -0.32 / 支付时间 2026-01-02")
        appendLine("""示例答案：{"amount":"-12.34","merchant":"某超市","date":"2026-01-02","kind":"expense"}""")
        appendLine(
            "amount填实际付款金额并保留负号，不要选订单金额、原价、立减、优惠、红包、积分；" +
                "merchant照抄页面展示的店名，不要选公司全称或付款方式；" +
                "date填YYYY-MM-DD，只有月日时用2026，没有填\"\"；kind填expense或income。"
        )
        appendLine("OCR：")
        lines.forEach { line ->
            appendLine(safeLine(line.text))
        }
        appendLine("只输出JSON。")
    }

    fun buildBlockSchema(): String = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("amount", JSONObject().put("type", "string"))
                .put("merchant", JSONObject().put("type", "string"))
                .put("date", JSONObject().put("type", "string"))
                .put("kind", JSONObject().put("type", "string").put("enum", JSONArray().put("expense").put("income"))),
        )
        .put("required", JSONArray().put("amount").put("merchant").put("date").put("kind"))
        .put("additionalProperties", false)
        .toString()

    fun buildLegalPrompt(contextLines: List<AiOcrLine>): String = buildString {
        appendLine("页面明确写有商户全称或收款方全称。请原样抄写该标签后面的公司或商户名称，只输出JSON。")
        contextLines.forEach { line ->
            appendLine(safeLine(line.text))
        }
    }

    fun buildLegalSchema(): String = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject().put("legalMerchant", JSONObject().put("type", "string")),
        )
        .put("required", JSONArray().put("legalMerchant"))
        .put("additionalProperties", false)
        .toString()

    fun orderForReading(lines: List<AiOcrLine>): List<AiOcrLine> =
        lines.sortedWith(
            compareBy<AiOcrLine> { it.top }
                .thenBy { it.left }
                .thenBy { it.bottom }
                .thenBy { it.right }
                .thenBy { it.id },
        )

    private fun safeLine(raw: String): String =
        raw.replace('\n', ' ').replace('\r', ' ').trim().take(240)
}
