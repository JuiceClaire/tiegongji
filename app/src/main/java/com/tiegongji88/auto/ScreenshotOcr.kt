package com.tiegongji88.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.tiegongji88.auto.ocr.OcrEngine
import com.tiegongji88.auto.parse.OcrLine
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
 * recognize(uri) → 带坐标+置信度的行列表（坐标拍平成 8 元数组，供版面解析用）。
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

    /** assets 模型拷到私有目录（ONNX Runtime 需要文件路径），按实际拷贝字节数校验防半截文件。 */
    private fun assetFile(name: String): File {
        val out = File(appContext.filesDir, name)
        if (out.exists() && out.length() > 0) return out
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".tmp")
        val copied = appContext.assets.open(name).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        check(copied > 0) { "模型文件拷贝失败：$name" }
        if (!tmp.renameTo(out)) {
            tmp.copyTo(out, overwrite = true)
            tmp.delete()
        }
        return out
    }

    /** 截图可能很大，先按最长边 1600 缩放，省内存也够识别。 */
    private fun loadBitmap(uri: Uri): Bitmap? {
        val resolver = appContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (_: Exception) {
            // 读不出尺寸就走下面的返回 null
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > MAX_SIDE) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    fun close() {
        try {
            engine?.close()
            engine = null
        } catch (_: Exception) {
            // 关闭失败不影响功能
        }
    }

    companion object {
        private const val MAX_SIDE = 1600
    }
}