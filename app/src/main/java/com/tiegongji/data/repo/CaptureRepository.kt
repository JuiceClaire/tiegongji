package com.tiegongji.data.repo

import com.tiegongji.core.time.TjClock
import com.tiegongji.data.db.RawEventDao
import com.tiegongji.data.db.TxnDao
import com.tiegongji.data.prefs.Settings
import com.tiegongji.domain.model.TxnDraft
import com.tiegongji.domain.model.TxnStatus
import com.tiegongji.domain.parse.Confidence
import com.tiegongji.domain.parse.ParsePipeline
import com.tiegongji.domain.parse.ParseResult
import com.tiegongji.domain.parse.ParseTrace
import com.tiegongji.domain.parse.RawEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed interface CaptureResult {
    data class Drafted(val txnId: Long, val draft: TxnDraft, val autoPosted: Boolean) : CaptureResult
    data object Duplicate : CaptureResult
    data class Rejected(val reason: String) : CaptureResult
}

/**
 * 采集落库：解析 -> 去重 -> 写草稿 / 自动入账 / 只记原始事件。
 * 通知监听服务、调试页的"重新解析"都走这里。
 *
 * 自动入账默认关闭（ADR-07）；打开且置信度 >= 0.85 才直接入账。
 */
class CaptureRepository(
    private val parser: ParsePipeline,
    private val txnDao: TxnDao,
    private val rawDao: RawEventDao,
    private val settings: Settings,
    private val clock: TjClock,
) {

    suspend fun handle(raw: RawEvent): CaptureResult = withContext(Dispatchers.IO) {
        val now = clock.nowMillis()
        val rawId = rawDao.insert(
            source = raw.source,
            pkg = raw.pkg,
            title = raw.title,
            text = raw.text,
            postedAt = raw.postedAt,
            capturedAt = now,
            outcome = "PENDING",
            detail = null,
        )

        when (val result = parser.parse(raw)) {
            is ParseResult.Drafted -> {
                val draft = result.draft
                if (txnDao.fingerprintExists(draft.fingerprint)) {
                    rawDao.updateOutcome(rawId, "DUPLICATE", traceToJson(result.trace))
                    return@withContext CaptureResult.Duplicate
                }
                val autoPosted = settings.autoPostEnabled &&
                    draft.confidence >= Confidence.AUTO_POST_THRESHOLD
                val status = if (autoPosted) TxnStatus.POSTED else TxnStatus.DRAFT
                val txnId = txnDao.insertDraft(draft, rawId, now, status)
                if (txnId == -1L) {
                    rawDao.updateOutcome(rawId, "DUPLICATE", traceToJson(result.trace))
                    CaptureResult.Duplicate
                } else {
                    rawDao.updateOutcome(
                        rawId,
                        if (autoPosted) "POSTED" else "DRAFTED",
                        traceToJson(result.trace),
                    )
                    CaptureResult.Drafted(txnId, draft, autoPosted)
                }
            }

            is ParseResult.Rejected -> {
                rawDao.updateOutcome(rawId, "REJECTED:${result.reason}", traceToJson(result.trace))
                CaptureResult.Rejected(result.reason)
            }
        }
    }

    /** 只记录原始事件（例如被白名单过滤掉的通知），供调试页自查 */
    suspend fun logOnly(raw: RawEvent, outcome: String) = withContext(Dispatchers.IO) {
        rawDao.insert(
            source = raw.source,
            pkg = raw.pkg,
            title = raw.title,
            text = raw.text,
            postedAt = raw.postedAt,
            capturedAt = clock.nowMillis(),
            outcome = outcome,
            detail = null,
        )
    }

    private fun traceToJson(trace: ParseTrace): String {
        val stages = JSONArray()
        for (stage in trace.stages) {
            stages.put(JSONObject().put("name", stage.name).put("detail", stage.detail))
        }
        return JSONObject()
            .put("text", trace.text)
            .put("stages", stages)
            .toString()
    }
}
