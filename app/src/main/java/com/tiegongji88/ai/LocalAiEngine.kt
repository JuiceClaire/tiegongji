package com.tiegongji88.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.tiegongji88.BuildConfig
import com.tiegongji88.diagnostics.DiagLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次本地模型推理的结果元数据；正文只交给校验器，不写诊断日志。 */
data class AiGeneration(
    val rawText: String,
    val backend: String,
    val inferMs: Long,
)

/**
 * LiteRT-LM + 本地文本模型的 Android 包装。
 *
 * - 模型文件由 ModelStore 通过 SAF 导入到 App 私有目录，永远不联网。
 * - 先试 Adreno GPU/OpenCL，初始化失败自动降级 CPU；推理失败不会静默改用旧规则。
 * - 所有推理串行执行：引擎内存占用大、Conversation 有状态，并发只会互相污染/抢内存。
 */
class LocalAiEngine private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val initMutex = Mutex()
    private val inferMutex = Mutex()

    @Volatile private var engine: Engine? = null
    @Volatile private var loadedBackend: String = "未加载"
    @Volatile private var loadMs: Long = 0
    @Volatile private var forceCpu = false

    val backendName: String get() = loadedBackend

    private suspend fun ensureEngine(): Engine = initMutex.withLock {
        engine?.let { return@withLock it }
        val file = ModelStore.modelFile(appContext)
        val status = ModelStore.status(appContext)
        if (status !is ModelStatus.Ready || !file.isFile) {
            throw AiModelUnavailableException(
                when (status) {
                    is ModelStatus.Invalid -> status.reason
                    else -> "还没有导入本地 AI 模型，请先到设置页导入 ${ModelFilePolicy.fileName}。"
                }
            )
        }

        val cacheDir = File(appContext.cacheDir, "litertlm").apply { mkdirs() }
        // 先试 GPU（OpenCL）再回落 CPU；激活类型交给模型自带 metadata 决定，
        // 不强行指定 FP16（Qwen3.5 的 GPU 路径声明需要 FP32 激活）。
        // 2048 上下文对单块 3~18 行 OCR 足够；8192 会多占几百 MB KV cache，
        // 3.6GB 老机很容易被 MIUI 杀进程。
        val attempts = if (forceCpu) {
            listOf(Backend.CPU(threadCount = 4) to "CPU/4T")
        } else {
            listOf(
                Backend.GPU() to "GPU/OpenCL",
                Backend.CPU(threadCount = 4) to "CPU/4T",
            )
        }
        var lastError: Throwable? = null
        for ((backend, name) in attempts) {
            val t0 = System.currentTimeMillis()
            var created: Engine? = null
            try {
                DiagLog.log("ai", "engine_init_start", mapOf("backend" to name))
                created = Engine(
                    EngineConfig(
                        modelPath = file.absolutePath,
                        backend = backend,
                        maxNumTokens = 2048,
                        cacheDir = cacheDir.absolutePath,
                    )
                )
                created.initialize()
                engine = created
                loadedBackend = name
                loadMs = System.currentTimeMillis() - t0
                DiagLog.log(
                    "ai",
                    "engine_init_ok",
                    mapOf("backend" to name, "durationMs" to loadMs),
                )
                return@withLock created
            } catch (t: Throwable) {
                lastError = t
                try { created?.close() } catch (_: Throwable) { }
                DiagLog.log(
                    "ai",
                    "engine_init_failed",
                    mapOf(
                        "backend" to name,
                        "error" to t.javaClass.simpleName,
                        "durationMs" to (System.currentTimeMillis() - t0),
                    ),
                )
            }
        }
        throw AiModelUnavailableException(
            "本地 AI 加载失败（${lastError?.javaClass?.simpleName ?: "未知错误"}），请重试或重新导入模型。",
            lastError,
        )
    }

    /**
     * 一次整页推理。必须由调用方在后台协程调用；这里再切 Dispatchers.Default 防止阻塞主线程。
     */
    suspend fun generate(
        prompt: String,
        jsonSchema: String? = null,
        maxOutputTokens: Int = 1536,
    ): AiGeneration = withContext(Dispatchers.Default) {
        inferMutex.withLock {
            try {
                runInference(prompt, jsonSchema, maxOutputTokens)
            } catch (t: Throwable) {
                if (loadedBackend.startsWith("GPU")) {
                    DiagLog.log(
                        "ai",
                        "gpu_infer_failed",
                        mapOf("error" to t.javaClass.simpleName),
                    )
                    // Adreno 512 等老 GPU 能建引擎但 kernel 执行失败；自动降级 CPU 重试一次。
                    forceCpu = true
                    closeLocked()
                    runInference(prompt, jsonSchema, maxOutputTokens)
                } else {
                    throw t
                }
            }
        }
    }

    private suspend fun runInference(
        prompt: String,
        jsonSchema: String?,
        maxOutputTokens: Int,
    ): AiGeneration {
        val e = ensureEngine()
        val t0 = System.currentTimeMillis()
        val conversation = e.createConversation(
            ConversationConfig(
                samplerConfig = SamplerConfig(
                    topK = 1,
                    topP = 1.0,
                    temperature = 0.0,
                    seed = 0,
                ),
                maxOutputToken = maxOutputTokens,
                // Qwen3/Qwen3.5 的聊天模板默认开启 thinking；不关闭会把预算耗在思考通道，
                // 与 JSON 约束解码叠加时甚至只返回空对象。账单抽取要直接答案，明确关闭。
                thinkingConfig = ThinkingConfig(enableThinking = false, thinkingTokenBudget = 0),
                enableResponseFormat = true,
            )
        )
        try {
            val response = try {
                if (jsonSchema != null) {
                    conversation.sendMessage(
                        text = prompt,
                        responseFormat = ResponseFormat.json(jsonSchema),
                        maxOutputToken = maxOutputTokens,
                    )
                } else {
                    conversation.sendMessage(
                        text = prompt,
                        maxOutputToken = maxOutputTokens,
                    )
                }
            } catch (t: Throwable) {
                Log.e("TiegongjiAi", "infer failed: ${t.javaClass.simpleName}: ${t.message}")
                throw t
            }
            val out = response.contents.contents.joinToString("") { part ->
                (part as? Content.Text)?.text ?: ""
            }
            if (BuildConfig.DEBUG) {
                Log.d(
                    "TiegongjiAi",
                    "rawOutLen=${out.length} finish=${response.finishReason} stats=${response.executorStats}",
                )
            }
            return AiGeneration(
                rawText = out,
                backend = loadedBackend,
                inferMs = System.currentTimeMillis() - t0,
            )
        } finally {
            try { conversation.close() } catch (_: Throwable) { }
        }
    }

    private fun closeLocked() {
        val e = engine
        engine = null
        try { e?.close() } catch (_: Throwable) { }
        loadedBackend = "未加载"
    }

    fun close() {
        synchronized(this) { closeLocked() }
    }

    /** 仅 debug 探针使用：跳过已知不兼容的 OpenCL 尝试，避免每次 benchmark 白等一分钟。 */
    fun forceCpuForDebugProbe() {
        forceCpu = true
        close()
    }

    companion object {
        @Volatile private var instance: LocalAiEngine? = null

        fun get(context: Context): LocalAiEngine =
            instance ?: synchronized(this) {
                instance ?: LocalAiEngine(context.applicationContext).also { instance = it }
            }
    }
}

/** 模型缺失/加载失败；界面会把这条中文消息直接告诉普通用户。 */
class AiModelUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)