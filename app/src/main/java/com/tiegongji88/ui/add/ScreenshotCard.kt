package com.tiegongji88.ui.add

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.ai.AiCategoryOption
import com.tiegongji88.ai.ModelStatus
import com.tiegongji88.ai.ModelStore
import com.tiegongji88.ai.ScreenshotAiParser
import com.tiegongji88.auto.ScreenshotImagePolicy
import com.tiegongji88.auto.ScreenshotOcr
import com.tiegongji88.core.Hashing
import com.tiegongji88.data.LedgerRepository
import com.tiegongji88.data.db.CategoryEntity
import com.tiegongji88.diagnostics.DiagLog
import java.time.Year
import kotlinx.coroutines.launch

/**
 * 截图记账卡片（本地 AI 主链路）：
 * 1) 从相册选图；2) 相册分享给本 App；3) 相册多选入口仍由系统选择器处理。
 *
 * 截图只在内存里经过 PP-OCRv4 识字，再由导入到 App 私有目录的 ${com.tiegongji88.ai.ModelFilePolicy.modelDisplayName} 做语义解析；
 * 通用视觉分块只负责裁剪上下文，所有字段语义仍由模型选择，原图不上传也不落盘。
 */
@Composable
fun ScreenshotCard(
    repo: LedgerRepository,
    categories: List<CategoryEntity>,
    onMessage: (String) -> Unit,
    onDraftCreated: () -> Unit,
    sharedImageUri: Uri? = null,
    onSharedConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf("") }
    val ocr = remember { ScreenshotOcr(context) }
    val aiParser = remember { ScreenshotAiParser(context) }
    val handledHashes = remember { mutableSetOf<String>() }
    DisposableEffect(ocr) {
        onDispose { ocr.close() }
    }

    suspend fun handle(uri: Uri) {
        when (val status = ModelStore.status(context)) {
            is ModelStatus.Ready -> Unit
            is ModelStatus.Invalid -> {
                onMessage(status.reason)
                return
            }
            ModelStatus.Missing -> {
                onMessage("请先到「设置 → 本地 AI 模型」导入 ${com.tiegongji88.ai.ModelFilePolicy.fileName}，再回来截图记账。")
                return
            }
        }

        busy = true
        stage = "正在读取图片…"
        val hash = runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("图片读不出来")
            Hashing.sha256(bytes)
        }.getOrElse {
            busy = false
            stage = ""
            onMessage("识别失败：${it.message ?: "图片读不出来"}")
            return
        }
        if (hash in handledHashes) {
            busy = false
            stage = ""
            onMessage("这张图刚处理过了，跳过")
            return
        }

        val result = runCatching {
            stage = "正在识字…"
            val lines = ocr.recognize(uri)
            stage = "本地 AI 正在理解账单…"
            val categoryOptions = repo.categories().map { AiCategoryOption(it.name, it.kind) }
            val payAppHint = displayName(context, uri)?.let(ScreenshotImagePolicy::payAppHintFromFileName)
            val drafts = aiParser.parse(
                lines = lines,
                categories = categoryOptions,
                contextYear = Year.now().value,
                payAppHint = payAppHint,
            )
            val rawText = lines.joinToString("\n") { it.text }
            val created = repo.offerParsedDrafts(drafts, hash, rawText)
            Triple(drafts.size, created, drafts.any { it.needsReview })
        }
        // 先记下失败时的阶段再清空，免得诊断日志里的 stage 永远是空串。
        val failStage = stage
        busy = false
        stage = ""
        result.onSuccess { (found, created, anyReview) ->
            handledHashes.add(hash)
            when {
                found == 0 -> onMessage("这张图里没有识别到账单")
                created == 0 -> onMessage("这笔已经记过了")
                else -> {
                    onMessage(
                        if (anyReview) "识别出 $created 笔，本地 AI 标了待核对项，请确认金额和商户"
                        else "识别出 $created 笔，去核对待确认账单"
                    )
                    onDraftCreated()
                }
            }
        }.onFailure { t ->
            DiagLog.log(
                "screenshot",
                "handle_failed",
                mapOf("error" to t.javaClass.simpleName, "stage" to failStage),
            )
            onMessage("识别失败：${t.message ?: "请重试或换一张截图"}")
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch { handle(uri) }
        }
    }

    LaunchedEffect(sharedImageUri) {
        if (sharedImageUri != null) {
            handle(sharedImageUri)
            onSharedConsumed()
        }
    }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("截图记账（本地 AI）", fontWeight = FontWeight.SemiBold)
            Text(
                "先在设置里导入一次 ${com.tiegongji88.ai.ModelFilePolicy.modelDisplayName} 模型。之后选支付截图或分享给本 App，" +
                    "先本地识字，再由本地 AI 理解金额、商户和收支；图片不上传、不保存。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = {
                    picker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stage.ifBlank { "处理中…" })
                } else {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("从相册选支付截图")
                }
            }
            Text(
                "第一次打开模型需要加载，多单截图会逐笔理解，可能更久；请保持屏幕亮着等它完成。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun displayName(context: android.content.Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
