package com.tiegongji88.ai

import java.util.Locale

/**
 * 离线模型文件的纯 Kotlin 策略。
 *
 * 这里故意不引用 Android API：文件大小、文件名和展示格式都能在普通 JVM 单测里验证，
 * 避免“单测全绿但真机导入失败”。真正的流式拷贝和原子落盘放在 [ModelStore]。
 */
object ModelFilePolicy {

    const val modelDisplayName = "Qwen3.5-0.8B"
    const val fileName = "Qwen3.5-0.8B_mixed48_h1024.litertlm"
    const val expectedBytes = 486_539_264L
    const val expectedSha256 =
        "61C65DBCAA86461184DF1B60A82941C5D3E65FB535411D1B2192CCF222E98B35"

    const val markerSuffix = ".sha256"
    const val partSuffix = ".part"
    const val markerFileName = fileName + markerSuffix
    const val partFileName = fileName + partSuffix
    const val markerTempFileName = markerFileName + partSuffix

    /**
     * 只接受与官方模型完全一致的大小。
     * 大小不符时连 585 MB 的 SHA-256 都不必算，先给用户一个明确、快速的失败结果。
     */
    fun validateSize(sizeBytes: Long): Boolean = sizeBytes == expectedBytes

    /**
     * SAF 里用户可能拿到大小写不同的同名文件，因此文件名和扩展名都不区分大小写。
     * 但仍要求完整官方文件名，不能只凭 `.litertlm` 后缀就把任意文件当模型。
     */
    fun isModelFileName(name: String): Boolean = name.equals(fileName, ignoreCase = true)

    /**
     * 给普通用户看的文件大小，按 1024 进制换算，固定使用英文小数点避免地区格式差异。
     * 例如 486539264 字节显示为约 464 MiB，供普通用户核对文件大小。
     */
    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "未知大小"
        if (bytes < 1024L) return "$bytes B"

        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unitIndex])
    }
}