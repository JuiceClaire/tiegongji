package com.tiegongji88.debug

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.tiegongji88.ai.AiCategoryOption
import com.tiegongji88.ai.ModelFilePolicy
import com.tiegongji88.ai.ModelStatus
import com.tiegongji88.ai.ModelStore
import com.tiegongji88.ai.LocalAiEngine
import com.tiegongji88.ai.ScreenshotAiParser
import com.tiegongji88.auto.ScreenshotImagePolicy
import com.tiegongji88.auto.ScreenshotOcr
import com.tiegongji88.data.model.DefaultCategories
import com.tiegongji88.data.model.TxnKind
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Debug-only headless probe: imports model from app external files dir, runs OCR + AI on probe_images,
 * writes results to files/probe_results.txt. Never included in release.
 */
class AiProbeActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val textView = TextView(this).apply { text = "AI probe starting…"; textSize = 16f }
        setContentView(textView)

        scope.launch {
            val report = StringBuilder()
            try {
                val ext = getExternalFilesDir(null)
                val probeModel = ext?.let { File(it, "probe_model.litertlm") }
                if (probeModel?.isFile == true) {
                    LocalAiEngine.get(this@AiProbeActivity).close()
                    ModelStore.setDebugModelForProbe(probeModel)
                    report.appendLine("using probe_model.litertlm ${probeModel.length()} bytes")
                } else {
                    ModelStore.setDebugModelForProbe(null)
                    val extModel = ext?.let { File(it, ModelFilePolicy.fileName) }
                    if (ModelStore.status(this@AiProbeActivity) !is ModelStatus.Ready && extModel?.isFile == true) {
                        report.appendLine("importing model ${extModel.length()} bytes…")
                        val result = ModelStore.importModel(this@AiProbeActivity, Uri.fromFile(extModel))
                        report.appendLine("import=$result")
                    }
                }
                val status = ModelStore.status(this@AiProbeActivity)
                report.appendLine("model=$status")
                if (status is ModelStatus.Ready && intent.getBooleanExtra("raw_mode", false)) {
                    if (intent.getBooleanExtra("cpu_only", false)) {
                        LocalAiEngine.get(this@AiProbeActivity).forceCpuForDebugProbe()
                    }
                    val prompt = File(ext, "probe_prompt.txt").readText(Charsets.UTF_8)
                    val schemaFile = File(ext, "probe_schema.json")
                    val schema = if (schemaFile.isFile) {
                        schemaFile.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
                    } else null
                    val maxOut = intent.getIntExtra("max_output", 256)
                    report.appendLine("raw_prompt_chars=${prompt.length} schema_chars=${schema?.length ?: 0} maxOut=$maxOut")
                    val gen = LocalAiEngine.get(this@AiProbeActivity).generate(prompt, schema, maxOut)
                    report.appendLine("backend=${gen.backend} inferMs=${gen.inferMs}")
                    report.appendLine("RAW_BEGIN")
                    report.appendLine(gen.rawText)
                    report.appendLine("RAW_END")
                } else if (status is ModelStatus.Ready) {
                    val imageDir = ext?.let { File(it, "probe_images") }
                    val images = imageDir?.listFiles()?.filter {
                        it.isFile && it.extension.lowercase() in setOf("jpg", "jpeg", "png")
                    }?.sortedBy { it.name }.orEmpty()
                    report.appendLine("images=${images.size} dir=${imageDir?.absolutePath}")
                    val categories = buildList {
                        DefaultCategories.expense.forEach { add(AiCategoryOption(it.first, TxnKind.EXPENSE)) }
                        DefaultCategories.income.forEach { add(AiCategoryOption(it.first, TxnKind.INCOME)) }
                    }
                    if (intent.getBooleanExtra("cpu_only", false)) {
                        LocalAiEngine.get(this@AiProbeActivity).forceCpuForDebugProbe()
                    }
                    val ocr = ScreenshotOcr(this@AiProbeActivity)
                    val parser = ScreenshotAiParser(this@AiProbeActivity)
                    for (img in images) {
                        val t0 = System.currentTimeMillis()
                        val lines = ocr.recognize(Uri.fromFile(img))
                        report.appendLine("\n=== ${img.name} ocr=${lines.size} ===")
                        report.appendLine("ocr=" + lines.joinToString(" | ") { "${it.text}[${"%.2f".format(it.score)}]" })
                        val payAppHint = ScreenshotImagePolicy.payAppHintFromFileName(img.name)
                        val drafts = parser.parse(
                            lines,
                            categories,
                            contextYear = 2026,
                            payAppHint = payAppHint,
                        )
                        report.appendLine("drafts=${drafts.size} totalMs=${System.currentTimeMillis() - t0}")
                        drafts.forEach { d ->
                            report.appendLine(
                                "  draft kind=${d.kind} amount=${d.amountCents} merchant=${d.merchant} " +
                                    "legal=${d.merchantLegal} date=${d.dateIso} cat=${d.suggestedCategoryName} " +
                                    "payApp=${d.payAppLabel} review=${d.needsReview} reasons=${d.reviewReasons}"
                            )
                        }
                    }
                    ocr.close()
                }
            } catch (t: Throwable) {
                report.appendLine("ERROR ${t.javaClass.name}: ${t.message}")
                report.appendLine(t.stackTraceToString())
            }
            withContext(Dispatchers.IO) {
                File(filesDir, "probe_results.txt").writeText(report.toString(), Charsets.UTF_8)
            }
            textView.text = report.toString()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}