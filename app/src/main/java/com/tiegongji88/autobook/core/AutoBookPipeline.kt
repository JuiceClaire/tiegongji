package com.tiegongji88.autobook.core

import com.tiegongji88.autobook.model.AutoBookReason
import com.tiegongji88.autobook.model.Clock
import com.tiegongji88.autobook.model.ConfigProvider
import com.tiegongji88.autobook.model.PageSnapshot
import com.tiegongji88.autobook.model.ParseRequest
import com.tiegongji88.autobook.model.PipelineResult
import com.tiegongji88.autobook.model.SessionProvider
import com.tiegongji88.autobook.parse.BillParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 自动记账核心流水线（文档 6.1）。顺序即契约，每一步的忽略原因都会被测试锁死：
 * 开关 → 登录 → 白名单 → 悬浮窗忙 → 清洗 → 页面判定 → 场景分类 →
 * 指纹查重（in-flight 并发锁 + 持久化去重）→ 解析 → 草稿过滤。
 *
 * 为什么 in-flight 锁和持久化去重都要：in-flight 锁挡住「同一页面短时间连发
 * 10 个无障碍事件」的并发穿透；持久化去重挡住「弹窗展示后 TTL 内再看到同页」
 * 的骚扰。两道闸门互不替代（AC-12）。
 */
class AutoBookPipeline(
    private val clock: Clock,
    private val session: SessionProvider,
    private val config: ConfigProvider,
    private val dedup: DedupStore,
    private val parser: BillParser,
    private val overlayBusy: () -> Boolean = { false },
    private val idGenerator: () -> String = { java.util.UUID.randomUUID().toString() },
    private val appVersion: String = "0.7.0",
) {

    private val inflightMutex = Mutex()
    private val inflight = HashSet<String>()

    suspend fun process(page: PageSnapshot): PipelineResult {
        val startedAt = clock.now()
        val rules = config.rules()

        if (!config.isEnabled()) return ignored(AutoBookReason.DISABLED, startedAt)
        if (!session.isLoggedIn()) return ignored(AutoBookReason.NOT_LOGGED_IN, startedAt)
        if (page.packageName !in rules.allowedPackages) return ignored(AutoBookReason.PACKAGE_NOT_ALLOWED, startedAt)
        if (overlayBusy()) return ignored(AutoBookReason.OVERLAY_BUSY, startedAt)

        val text = TextSanitizer.sanitize(page.nodes, rules)
        if (text.isEmpty()) {
            // 区分「真的没内容」和「有内容但被清洗/截断规则判太短」，方便环形日志排查
            val reason = if (TextSanitizer.collectLines(page.nodes).isEmpty()) {
                AutoBookReason.EMPTY_TEXT
            } else {
                AutoBookReason.TEXT_TOO_SHORT
            }
            return ignored(reason, startedAt)
        }

        if (!PageDetector(rules).isPaymentPage(page, text)) return ignored(AutoBookReason.NOT_PAYMENT_PAGE, startedAt)

        val scene = SceneClassifier.classify(page.packageName, text, rules)
            ?: return ignored(AutoBookReason.SCENE_UNKNOWN, startedAt)

        val fingerprint = Fingerprint.compute(page.packageName, scene, text)
        val now = clock.now()

        // 同一把锁内完成「查重 + 占位」，杜绝两个协程同时通过检查的窗口
        inflightMutex.withLock {
            if (fingerprint in inflight) return ignored(AutoBookReason.DUPLICATE, startedAt)
            if (dedup.isDuplicate(fingerprint, now)) return ignored(AutoBookReason.DUPLICATE, startedAt)
            inflight += fingerprint
        }

        return try {
            val result = parser.parse(
                ParseRequest(
                    requestId = idGenerator(),
                    platform = scene.platform,
                    scene = scene,
                    text = text,
                    capturedAt = page.capturedAt,
                    appVersion = appVersion,
                )
            )
            // 金额必须为正才允许进草稿；超过 maxDrafts 直接截断（防服务端/解析器抽风）
            val drafts = result.drafts.filter { it.amountCents > 0 }.take(rules.maxDrafts)
            if (drafts.isEmpty()) {
                dedup.markFailed(fingerprint, clock.now())
                ignored(AutoBookReason.PARSE_EMPTY, startedAt)
            } else {
                dedup.markPrepared(fingerprint, clock.now())
                PipelineResult.Success(
                    scene = scene,
                    fingerprint = fingerprint,
                    drafts = drafts,
                    parseMode = result.mode,
                    text = text,
                    elapsedMs = clock.now() - startedAt,
                )
            }
        } catch (e: Exception) {
            // 解析异常绝不外抛：无障碍回调链上抛异常会把服务搞挂；失败进冷却防止风暴重试
            dedup.markFailed(fingerprint, clock.now())
            ignored(AutoBookReason.PARSE_FAILED, startedAt)
        } finally {
            inflightMutex.withLock { inflight -= fingerprint }
        }
    }

    private fun ignored(reason: AutoBookReason, startedAt: Long) =
        PipelineResult.Ignored(reason, clock.now() - startedAt)
}