package com.tiegongji88.ui.add

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiegongji88.auto.ScreenshotOcr
import com.tiegongji88.auto.ScreenshotParser
import com.tiegongji88.data.LedgerRepository
import kotlinx.coroutines.launch

/**
 * 截图记账卡片。两条入口：
 * 1) 这里点按钮从相册选图
 * 2) 在相册里把截图「分享」给 88铁公鸡（MainActivity 接 ACTION_SEND）
 *
 * 识字在手机本地做，原图不保存不上传。
 */
@Composable
fun ScreenshotCard(
    repo: LedgerRepository,
    onMessage: (String) -> Unit,
    onDraftCreated: () -> Unit,
    sharedImageUri: Uri? = null,
    onSharedConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val ocr = remember { ScreenshotOcr(context) }
    // 导入队列去重：同一张图（内容哈希相同）本会话内只处理一次
    val handledHashes = remember { mutableSetOf<String>() }

    suspend fun handle(uri: Uri) {
        busy = true
        // 图片内容哈希：同图重复分享/选择直接跳过（指纹层还有兜底）
        val hash = runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("图片读不出来")
            com.tiegongji88.auto.BillParser.imageContentHash(bytes)
        }.getOrElse {
            busy = false
            onMessage("识别失败：${it.message ?: "图片读不出来"}")
            return
        }
        if (hash in handledHashes) {
            busy = false
            onMessage("这张图刚处理过了，跳过")
            return
        }
        val result = runCatching {
            val lines = ocr.recognize(uri)
            val drafts = com.tiegongji88.auto.parse.ScreenshotPipeline.parse(
                lines, contextYear = java.time.Year.now().value,
            )
            val rawText = lines.joinToString("\n") { it.text }
            val payApp = ScreenshotParser.detectApp(rawText)
            val created = repo.offerParsedDrafts(drafts, hash, payApp.label, rawText)
            Triple(drafts.size, created, drafts.any { it.needsReview })
        }
        busy = false
        result.onSuccess { (found, created, anyReview) ->
            handledHashes.add(hash)
            when {
                found == 0 -> onMessage("这张图看不出是账单，换一张支付截图试试")
                created == 0 -> onMessage("这笔已经记过了")
                else -> {
                    onMessage(
                        if (anyReview) "识别出 $created 笔，部分不太确定，请核对金额和收支方向"
                        else "识别出 $created 笔，去核对待确认账单"
                    )
                    onDraftCreated()
                }
            }
        }.onFailure {
            onMessage("识别失败：${it.message ?: "图片读不出来"}")
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { handle(uri) }
    }

    // 从别的 App 分享进来的图，自动处理一次
    androidx.compose.runtime.LaunchedEffect(sharedImageUri) {
        if (sharedImageUri != null) {
            handle(sharedImageUri)
            onSharedConsumed()
        }
    }

    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("截图记账", fontWeight = FontWeight.SemiBold)
            Text(
                "把支付截图分享给本 App，或在这里从相册选。文字在手机本地识别，图片不上传。" +
                    "自动记账失灵时用它兜底。",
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
                    Text("正在识别…")
                } else {
                    Icon(Icons.Filled.Image, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("从相册选支付截图")
                }
            }
        }
    }
}