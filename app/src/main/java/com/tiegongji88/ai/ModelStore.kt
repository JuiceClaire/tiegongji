package com.tiegongji88.ai

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 离线大模型文件状态。Ready 只代表大小和导入标记通过，不表示每次启动都重算过哈希。 */
sealed interface ModelStatus {
    data object Missing : ModelStatus
    data class Ready(val file: File, val sizeBytes: Long) : ModelStatus
    data class Invalid(val reason: String) : ModelStatus
}

/** 模型导入结果。取消和失败都会先清理临时文件，再返回给界面。 */
sealed interface ImportResult {
    data class Success(
        val file: File,
        val sizeBytes: Long = ModelStore.expectedBytes,
        val sha256: String = ModelStore.expectedSha256,
    ) : ImportResult

    data object Cancelled : ImportResult
    data class Failed(val reason: String, val cause: Throwable? = null) : ImportResult
}

/**
 * 本地离线大模型的文件管理。
 *
 * 安全边界：
 * - 只用系统 SAF 返回的 Uri 读用户选中的文件，再流式写进 `context.filesDir/models`；
 *   不写公共 Download/DCIM，不申请存储权限，也不需要加回 INTERNET 权限。
 * - 模型文件始终留在应用私有目录，别的 App 和系统媒体库看不到，也不会上传。
 * - 临时文件必须和正式模型同目录：只有同目录的原子 rename 才能避免引擎读到半截文件；
 *   写完后先 fsync 再 rename，失败/取消只留下可清理的 `.part`，不会污染正式文件。
 * - 启动时只检查大小和旁边的 `.sha256` 标记，不每次重算整个模型文件：全量哈希会让每次冷启动
 *   多做数秒磁盘读取和耗电；导入时已经边写边算过一次，需要时仍可调用 [verifyHash] 手动复核。
 */
object ModelStore {

    const val fileName = ModelFilePolicy.fileName
    const val expectedBytes = ModelFilePolicy.expectedBytes
    const val expectedSha256 = ModelFilePolicy.expectedSha256

    private const val MODELS_DIR_NAME = "models"
    private const val COPY_BUFFER_BYTES = 256 * 1024
    private const val HASH_BUFFER_BYTES = 256 * 1024
    private const val MAX_MARKER_BYTES = 256L

    @Volatile private var debugOverride: File? = null

    /** 仅 debug 探针使用：允许从外部文件目录加载任意待评测模型，不参与正式导入/校验路径。 */
    fun setDebugModelForProbe(file: File?) {
        debugOverride = file
    }

    // 同一进程里若用户连点两次导入，串行执行，避免两个协程同时写同一个 .part。
    private val importMutex = Mutex()

    fun modelDir(context: Context): File =
        File(appContext(context).filesDir, MODELS_DIR_NAME)

    fun modelFile(context: Context): File = debugOverride ?: File(modelDir(context), fileName)

    fun markerFile(context: Context): File = File(modelDir(context), ModelFilePolicy.markerFileName)

    fun partFile(context: Context): File = File(modelDir(context), ModelFilePolicy.partFileName)

    /**
     * 快速状态检查：文件存在、大小精确等于官方值、相邻 `.sha256` 标记内容正确。
     * 这里只读 metadata 和最多 256 字节的标记，不在主线程/冷启动路径重算整个模型文件。
     */
    fun status(context: Context): ModelStatus {
        debugOverride?.let { file ->
            return if (file.isFile && file.length() > 0) ModelStatus.Ready(file, file.length())
            else ModelStatus.Invalid("调试模型文件不存在")
        }
        val dir = modelDir(context)
        val file = File(dir, fileName)
        if (!file.exists()) return ModelStatus.Missing
        if (!file.isFile) {
            return ModelStatus.Invalid("模型文件位置不对，请重新导入。")
        }

        val sizeBytes = file.length()
        if (!ModelFilePolicy.validateSize(sizeBytes)) {
            return ModelStatus.Invalid(
                "模型文件不完整（应为 ${ModelFilePolicy.formatBytes(expectedBytes)}），请重新导入。"
            )
        }

        val marker = File(dir, ModelFilePolicy.markerFileName)
        val markerHash = readMarker(marker)
        if (markerHash == null) {
            return ModelStatus.Invalid("缺少模型校验标记，请重新导入模型。")
        }
        if (!markerHash.equals(expectedSha256, ignoreCase = true)) {
            return ModelStatus.Invalid("模型校验标记不正确，请重新导入模型。")
        }
        return ModelStatus.Ready(file, sizeBytes)
    }

    /**
     * 流式导入 SAF 选中的模型。不会把整个模型文件读进内存，也不会申请存储权限或访问网络。
     *
     * 最多只读到 `expectedBytes + 1`：多读 1 字节就能确定文件超大并立即失败，既不浪费磁盘，
     * 也能防止用户误选超大文件把手机存储写满。
     *
     * onProgress 会在 IO 线程回调；任何异常或协程取消都会先清理本次 `.part`。
     */
    suspend fun importModel(
        context: Context,
        uri: Uri,
        onProgress: (writtenBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): ImportResult {
        val appContext = appContext(context)
        // 极少数取消恰好发生在原子改名之后；此时文件已经完整落盘，应返回成功而不是误导用户再导一遍。
        val committed = AtomicReference<ImportResult.Success?>(null)

        return try {
            withContext(Dispatchers.IO) {
                importMutex.withLock {
                    importModelOnIo(
                        context = appContext,
                        uri = uri,
                        onProgress = onProgress,
                        checkActive = { ensureActive() },
                        onCommitted = { committed.set(it) },
                    )
                }
            }
        } catch (_: CancellationException) {
            committed.get() ?: ImportResult.Cancelled
        }
    }

    /**
     * 完整重算 SHA-256，供导入后的手动“校验文件”或排查问题时使用。
     * 同步读盘，调用方应放到 IO 线程；只读固定 256 KB 缓冲，不把整文件读进内存。
     */
    fun verifyHash(file: File): Boolean {
        if (!file.isFile || !ModelFilePolicy.validateSize(file.length())) return false
        return try {
            file.inputStream().buffered(HASH_BUFFER_BYTES).use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(HASH_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
                digest.digest().toUpperHex().equals(expectedSha256, ignoreCase = true)
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 删除正式模型、校验标记和所有临时文件。先删模型本身，保证中途失败时状态也不会误报 Ready。
     * 返回 true 表示列出的文件都已不存在；目录本身保留，下次导入可直接复用。
     */
    fun deleteModel(context: Context): Boolean {
        val dir = modelDir(context)
        val targets = listOf(
            File(dir, fileName),
            File(dir, ModelFilePolicy.markerFileName),
            File(dir, ModelFilePolicy.partFileName),
            File(dir, ModelFilePolicy.markerTempFileName),
        )
        var allGone = true
        for (target in targets) {
            if (target.exists() && !target.delete()) allGone = false
        }
        return allGone
    }
    private fun importModelOnIo(
        context: Context,
        uri: Uri,
        onProgress: (Long, Long) -> Unit,
        checkActive: () -> Unit,
        onCommitted: (ImportResult.Success) -> Unit,
    ): ImportResult {
        val dir = modelDir(context)
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory) {
            return ImportResult.Failed("无法创建模型保存目录，请检查手机剩余空间后重试。")
        }

        val target = File(dir, fileName)
        val part = File(dir, ModelFilePolicy.partFileName)
        val marker = File(dir, ModelFilePolicy.markerFileName)
        val markerTemp = File(dir, ModelFilePolicy.markerTempFileName)

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw ImportRejected("无法读取所选文件，请重新选择模型文件。")

            input.use { source ->
                checkActive()
                FileOutputStream(part, false).use { output ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var written = 0L
                    onProgress(0L, expectedBytes)

                    while (true) {
                        checkActive()
                        // 每次最多只让输入流越界 1 字节：既证明超大，又不会无上限读取/写盘。
                        val remainingProbe = expectedBytes + 1L - written
                        val maxRead = minOf(buffer.size.toLong(), remainingProbe).toInt()
                        val read = source.read(buffer, 0, maxRead)
                        if (read < 0) break
                        if (read == 0) continue

                        if (written + read > expectedBytes) {
                            throw ImportRejected("所选文件太大，不是正确的本地模型文件。")
                        }

                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                        onProgress(written, expectedBytes)
                    }

                    if (!ModelFilePolicy.validateSize(written)) {
                        throw ImportRejected(
                            "模型文件不完整（应为 ${ModelFilePolicy.formatBytes(expectedBytes)}），请重新拷贝后再导入。"
                        )
                    }
                    val actualHash = digest.digest().toUpperHex()
                    if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
                        throw ImportRejected("模型文件校验没通过，文件可能已损坏，请重新拷贝后再导入。")
                    }

                    // 先落盘再原子改名；.part 永远不是可用的正式模型。
                    output.flush()
                    output.fd.sync()
                }
            }

            checkActive()
            writeMarkerTemp(markerTemp)
            checkActive()

            // 先提交模型、再提交校验标记：若进程在两次改名之间被杀，
            // 不会出现“新标记 + 旧模型”或“只有标记没有模型”的假 Ready。
            atomicReplace(part, target)
            atomicReplace(markerTemp, marker)

            val success = ImportResult.Success(
                file = target,
                sizeBytes = expectedBytes,
                sha256 = expectedSha256,
            )
            onCommitted(success)
            return success
        } catch (e: CancellationException) {
            throw e
        } catch (e: ImportRejected) {
            return ImportResult.Failed(e.reason, e.cause)
        } catch (e: Exception) {
            return ImportResult.Failed(
                reason = "导入失败：请确认文件能正常读取、手机剩余空间充足后重试。",
                cause = e,
            )
        } finally {
            // 成功时两份 .part 都已被 rename 走；失败或取消时则把临时文件彻底清掉。
            part.delete()
            markerTemp.delete()
        }
    }

    private fun writeMarkerTemp(file: File) {
        FileOutputStream(file, false).use { output ->
            output.write((expectedSha256 + "\n").toByteArray(Charsets.US_ASCII))
            output.flush()
            output.fd.sync()
        }
    }

    private fun readMarker(file: File): String? {
        if (!file.isFile || file.length() > MAX_MARKER_BYTES) return null
        return try {
            file.readText(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /** 必须在同一文件系统目录内调用；不支持原子移动时宁可失败，也不退回覆盖式拷贝。 */
    private fun atomicReplace(source: File, target: File) {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun appContext(context: Context): Context = context.applicationContext ?: context

    private fun ByteArray.toUpperHex(): String {
        val digits = "0123456789ABCDEF"
        val out = CharArray(size * 2)
        for (i in indices) {
            val value = this[i].toInt() and 0xFF
            out[i * 2] = digits[value ushr 4]
            out[i * 2 + 1] = digits[value and 0x0F]
        }
        return String(out)
    }

    private class ImportRejected(
        val reason: String,
        cause: Throwable? = null,
    ) : Exception(reason, cause)
}