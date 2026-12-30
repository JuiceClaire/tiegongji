package com.tiegongji88.autobook.model

import com.tiegongji88.data.model.TxnKind

// ---------------------------------------------------------------------------
// 无障碍自动记账的纯数据模型。
// 为什么全部用纯 Kotlin 而不用 android.*：这套领域核心要能在 JVM 单测里
// 直接跑（无障碍回调抓到的快照也是纯数据），保证核心逻辑不依赖设备。
// ---------------------------------------------------------------------------

/** 单个无障碍节点的快照。isPassword 的节点及其子树绝不能进入文本（密码安全）。 */
data class NodeSnapshot(
    val text: String?,
    val contentDescription: String?,
    val className: String?,
    val viewId: String?,
    val isPassword: Boolean,
    val children: List<NodeSnapshot>,
)

/** 一次页面事件抓到的完整快照。capturedAt 用事件时间，后续草稿的记账时间以它为准。 */
data class PageSnapshot(
    val packageName: String,
    val windowClass: String?,
    val nodes: List<NodeSnapshot>,
    val capturedAt: Long,
)

/** 平台。包名映射写死在这里，与 RuleConfig.allowedPackages 的默认值保持一致。 */
enum class Platform { WECHAT, ALIPAY }

/**
 * 场景枚举。前 7 个是文档确认的基线场景；
 * v0.7.2 追加 ALIPAY_PAY / WECHAT_PAY 两个「普通消费付款」扩展场景
 * （用户真实用支付宝扫码/收银台付款，基线 7 场景覆盖不到，实测付款成功页判成 SCENE_UNKNOWN）。
 * direction/label 直接由场景决定，解析层不允许擅自改方向。
 */
enum class SceneType(val platform: Platform, val direction: TxnKind, val label: String) {
    WECHAT_TRANSFER_OUT(Platform.WECHAT, TxnKind.EXPENSE, "微信转出"),
    WECHAT_RECEIVE(Platform.WECHAT, TxnKind.INCOME, "微信收款"),
    WECHAT_RED_PACKET_SEND(Platform.WECHAT, TxnKind.EXPENSE, "微信发红包"),
    WECHAT_RED_PACKET_RECEIVE(Platform.WECHAT, TxnKind.INCOME, "微信收红包"),
    ALIPAY_RED_PACKET_SEND(Platform.ALIPAY, TxnKind.EXPENSE, "支付宝发红包"),
    ALIPAY_RED_PACKET_RECEIVE(Platform.ALIPAY, TxnKind.INCOME, "支付宝收红包"),
    ALIPAY_RECEIVE(Platform.ALIPAY, TxnKind.INCOME, "支付宝收款"),
    ALIPAY_PAY(Platform.ALIPAY, TxnKind.EXPENSE, "支付宝付款"),
    WECHAT_PAY(Platform.WECHAT, TxnKind.EXPENSE, "微信付款"),
}

/**
 * 解析模式：LOCAL 永不联网；REMOTE 必须服务端；AUTO 先远程、失败降级本地。
 * AUTO 只是 AutoBillParser 的路由开关：ParseResult.mode 只会是 LOCAL/REMOTE，
 * 让统计能分清草稿到底是谁解析的（AUTO 降级后会强制改写成 LOCAL）。
 */
enum class ParseMode { LOCAL, REMOTE, AUTO }

/** 流水线忽略原因，环形日志与测试断言都靠它。 */
enum class AutoBookReason {
    DISABLED, NOT_LOGGED_IN, PACKAGE_NOT_ALLOWED, OVERLAY_BUSY, NOT_PAYMENT_PAGE,
    EMPTY_TEXT, TEXT_TOO_SHORT, SCENE_UNKNOWN, DUPLICATE, PARSE_FAILED, PARSE_EMPTY, OK,
}

/** 一条待用户确认的草稿。金额一律 Long 分，浮点不得进账本。 */
data class BillDraft(
    val amountCents: Long,
    val kind: TxnKind,
    val categoryName: String?,
    val merchant: String,
    val accountHint: String = "",
    val occurredAt: Long,
    val note: String = "",
    val confidence: Double = 0.0,
    val parseMode: ParseMode = ParseMode.LOCAL,
    val sourceText: String = "",
)

/** 发给解析器的请求。requestId 用于日志串联；text 必须是清洗后的文本。 */
data class ParseRequest(
    val requestId: String,
    val platform: Platform,
    val scene: SceneType,
    val text: String,
    val capturedAt: Long,
    val appVersion: String,
)

/** 解析结果。mode 标明这批草稿实际来自哪里（AUTO 降级后必须是 LOCAL）。 */
data class ParseResult(val drafts: List<BillDraft>, val mode: ParseMode)

/** 流水线最终结果：成功要弹草稿窗，Ignored 只记环形日志。 */
sealed interface PipelineResult {
    data class Success(
        val scene: SceneType,
        val fingerprint: String,
        val drafts: List<BillDraft>,
        val parseMode: ParseMode,
        val text: String,
        val elapsedMs: Long,
    ) : PipelineResult

    data class Ignored(val reason: AutoBookReason, val elapsedMs: Long = 0) : PipelineResult
}

/** 时间源，单测里换成假时钟即可测 TTL/冷却。 */
fun interface Clock { fun now(): Long }

/** 登录态由集成层提供（本项目登录是本地账号体系）。 */
interface SessionProvider { fun isLoggedIn(): Boolean }

/** 开关与规则统一入口，方便热更新配置。 */
interface ConfigProvider {
    fun isEnabled(): Boolean
    fun rules(): RuleConfig
}

/**
 * 单条场景规则。匹配语义：
 * - requiredAll：文本必须全部包含（如「红包」）；
 * - requiredAny：至少包含一个（如「已发出/发出红包」）；
 * - excluded：包含任意一个则不命中（防「转账成功」页其实是收款页）。
 * 空列表视为「不约束」。
 */
data class SceneRule(
    val scene: SceneType,
    val requiredAny: List<String> = emptyList(),
    val requiredAll: List<String> = emptyList(),
    val excluded: List<String> = emptyList(),
)

/**
 * 场景规则表。列表顺序即优先级：红包场景排在普通收款/转出前面，
 * 支付宝红包排在支付宝收款前面（文档 6.4 的既定优先级）。
 */
data class SceneRuleSet(val rules: List<SceneRule>) {
    companion object {
        val DEFAULT = SceneRuleSet(
            listOf(
                SceneRule(
                    SceneType.WECHAT_RED_PACKET_SEND,
                    requiredAll = listOf("红包"),
                    requiredAny = listOf("已发出", "红包已发出", "发出红包", "发送成功"),
                ),
                SceneRule(
                    SceneType.WECHAT_RED_PACKET_RECEIVE,
                    requiredAll = listOf("红包"),
                    requiredAny = listOf("已领取", "领取成功", "已存入零钱", "已收"),
                ),
                SceneRule(
                    SceneType.ALIPAY_RED_PACKET_SEND,
                    requiredAll = listOf("红包"),
                    requiredAny = listOf("已发出", "发出红包", "发送成功", "已发送"),
                ),
                SceneRule(
                    SceneType.ALIPAY_RED_PACKET_RECEIVE,
                    requiredAll = listOf("红包"),
                    requiredAny = listOf("已领取", "领取成功", "已收", "收到"),
                ),
                // v0.7.4：去掉「已支付」——微信会话列表里「微信支付」那一行会显示「[3条] 已支付¥22.00」，
                // 带上「已支付」会把整个聊天列表当成转账成功页反复弹窗（12-30 16:56 真机实录）。
                SceneRule(
                    SceneType.WECHAT_TRANSFER_OUT,
                    requiredAny = listOf("转账成功", "已转账", "转账给", "付款成功"),
                    excluded = listOf("收款到账", "已收款", "待收款"),
                ),
                SceneRule(
                    SceneType.WECHAT_RECEIVE,
                    requiredAny = listOf("收款到账", "已收款", "收款成功", "二维码收款", "已存入零钱"),
                ),
                SceneRule(
                    SceneType.ALIPAY_RECEIVE,
                    requiredAny = listOf("收款成功", "已收款", "到账", "收钱码", "已存入余额"),
                ),
                // ---------- v0.7.2 扩展：普通消费/付款（排在 7 场景之后，不抢收款/红包/转账） ----------
                // 只在「支付成功」类结果页命中；显式排除账单详情页（当前状态/交易单号/账单服务…），
                // 免得用户翻旧账单时又被弹一次确认窗。
                // v0.7.4：只认「支付成功/付款成功/交易成功/支付完成/付款完成」这种结果页措辞；
                // 去掉「已支付 / 已付款」（微信支付消息预览、聊天列表里就是「已支付¥xx」，会误触）。
                SceneRule(
                    SceneType.ALIPAY_PAY,
                    requiredAny = listOf("支付成功", "付款成功", "交易成功", "支付完成", "付款完成"),
                    excluded = listOf(
                        "收款成功", "已收款", "收款到账", "已存入余额", "二维码收款", "收钱码", "红包",
                        "当前状态", "交易单号", "转账单号", "账单服务", "申请电子凭证",
                    ),
                ),
                SceneRule(
                    SceneType.WECHAT_PAY,
                    requiredAny = listOf("支付成功", "付款成功", "交易成功", "支付完成", "付款完成"),
                    excluded = listOf(
                        "收款成功", "已收款", "收款到账", "已存入余额", "已存入零钱", "二维码收款", "红包",
                        "转账成功", "已转账", "转账给",
                        "当前状态", "交易单号", "转账单号", "账单服务", "申请电子凭证",
                    ),
                ),
            )
        )
    }
}

/**
 * 全部可调规则集中在这里。金额格式本身就是弱信号（由 PageDetector 里的正则
 * 记 1 个弱信号），所以 weakSignals 只放「转账/红包/收款/付款/支付」这类词。
 */
data class RuleConfig(
    val allowedPackages: Set<String> = setOf("com.tencent.mm", "com.eg.android.AlipayGphone"),
    val strongSignals: List<String> = listOf(
        "支付成功", "付款成功", "交易成功", "转账成功", "已转账", "收款成功", "已收款",
        "到账", "红包已发出", "红包已领取", "已存入零钱", "已存入余额",
    ),
    val weakSignals: List<String> = listOf("转账", "红包", "收款", "付款", "支付"),
    // 否定信号一票否决。「文件传输助手」「已登录平板」是微信会话列表页的固定特征：
    // 会话列表不是支付页，哪怕「微信支付」那一行的消息预览写着「已支付¥22.00」也不该被当作支付页。
    val negativeSignals: List<String> = listOf(
        "待收款", "待支付", "支付失败", "交易关闭", "已取消", "未支付",
        "文件传输助手", "已登录平板",
    ),
    val navigationWords: Set<String> = setOf("返回", "关闭", "更多", "微信", "支付宝", "查看详情", "完成", "取消", "账单", "详情"),
    val maxTextChars: Int = 2000,
    val minTextChars: Int = 4,
    val maxDrafts: Int = 10,
    val dedupTtlMs: Long = 600_000L,
    val failCooldownMs: Long = 30_000L,
    val debounceMs: Long = 350L,
    val sceneRules: SceneRuleSet = SceneRuleSet.DEFAULT,
)