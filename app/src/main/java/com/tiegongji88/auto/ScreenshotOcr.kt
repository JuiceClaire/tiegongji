package com.tiegongji88.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.tiegongji88.auto.ocr.OcrEngine
import com.tiegongji88.auto.ocr.OcrLine
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 截图识字。PP-OCRv4 mobile 三件套（det/cls/rec ONNX），模型内置在 APK assets，
 * 推理用 ONNX Runtime，纯本地、不联网、不上传。
 *
 * 引擎移植自拾账（MIT，见 THIRD_PARTY_NOTICES.md）。对外接口保持
 * recognize(uri) → 带坐标+置信度的行列表（坐标拍平成 8 元数组，供 AI 证据锚定用）。
 */
class ScreenshotOcr(context: Context) {

    private val appContext = context.applicationContext
    private val engineMutex = Mutex()

    @Volatile
    private var engine: OcrEngine? = null

    /** 从图片 Uri 读出文字行（带坐标与置信度）。失败抛异常，让上层告诉用户原因。 */
    suspend fun recognize(uri: Uri): List<OcrLine> = withContext(Dispatchers.Default) {
        val bitmap = loadBitmap(uri) ?: error("这张图读不出来，换一张试试")
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val lines = ensureEngine().run(pixels, bitmap.width, bitmap.height)
            // 四点多边形 → 扁平 8 元坐标（解析层协议）
            lines.map { l ->
                OcrLine(
                    text = l.text,
                    score = l.score,
                    box = l.box.flatMap { pt -> listOf(pt[0], pt[1]) },
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** 引擎创建收进互斥：预加载与首张识别并发时不重复建。 */
    private suspend fun ensureEngine(): OcrEngine = engineMutex.withLock {
        engine ?: OcrEngine(
            detModel = assetFile("ocr/ch_PP-OCRv4_det_mobile.onnx"),
            recModel = assetFile("ocr/ch_PP-OCRv4_rec_mobile.onnx"),
            clsModel = assetFile("ocr/ch_ppocr_mobile_v2.0_cls_mobile.onnx"),
            threads = 4,
        ).also { engine = it }
    }

    /**
     * assets 模型拷到私有目录（ONNX Runtime 需要文件路径）。
     * 必须和 asset 的实际字节数逐一核对：只看 length > 0 会把上次半截文件/旧版模型当有效。
     */
    private fun assetFile(name: String): File {
        val out = File(appContext.filesDir, name)
        val expected = runCatching {
            appContext.assets.openFd(name).use { it.length }
        }.getOrNull() ?: -1L
        if (expected > 0 && out.exists() && out.length() == expected) return out

        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".tmp")
        val copied = appContext.assets.open(name).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        check(copied > 0 && (expected <= 0 || copied == expected)) {
            "模型文件拷贝不完整：$name（$copied/${if (expected > 0) expected else "?"}）"
        }
        if (out.exists()) out.delete()
        if (!tmp.renameTo(out)) {
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
        return out
    }

    /**
     * 截图先精确缩到最长边 1600，省内存但保留解析需要的细节。
     * 不能只靠 BitmapFactory.inSampleSize：它只能按 2 的幂折半，
     * 1080×2400 会变成 540×1200，而不是测试/模型假设的 720×1600。
     */
    private fun loadBitmap(uri: Uri): Bitmap? {
        val resolver = appContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (_: Exception) {
            // 读不出尺寸就走下面的返回 null
        }
        val plan = ScreenshotImagePolicy.plan(bounds.outWidth, bounds.outHeight) ?: return null
        val opts = BitmapFactory.Options().apply { inSampleSize = plan.inSampleSize }
        val decoded = runCatching {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull() ?: return null

        if (!plan.needsScale && decoded.width == plan.targetWidth && decoded.height == plan.targetHeight) {
            return decoded
        }
        return try {
            val scaled = Bitmap.createScaledBitmap(decoded, plan.targetWidth, plan.targetHeight, true)
            if (scaled !== decoded) decoded.recycle()
            scaled
        } catch (t: Throwable) {
            if (!decoded.isRecycled) decoded.recycle()
            throw t
        }
    }

    fun close() {
        try {
            engine?.close()
            engine = null
        } catch (_: Exception) {
            // 关闭失败不影响功能
        }
    }
}