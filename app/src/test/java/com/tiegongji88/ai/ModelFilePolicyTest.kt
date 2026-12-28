package com.tiegongji88.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFilePolicyTest {

    @Test
    fun `模型常量与发布文件一致`() {
        assertEquals("Qwen3.5-0.8B_mixed48_h1024.litertlm", ModelFilePolicy.fileName)
        assertEquals(486_539_264L, ModelFilePolicy.expectedBytes)
        assertEquals(
            "61C65DBCAA86461184DF1B60A82941C5D3E65FB535411D1B2192CCF222E98B35",
            ModelFilePolicy.expectedSha256,
        )
        assertEquals(64, ModelFilePolicy.expectedSha256.length)
        assertTrue(ModelFilePolicy.expectedSha256.all { it in '0'..'9' || it in 'A'..'F' })
        assertEquals("Qwen3.5-0.8B_mixed48_h1024.litertlm.sha256", ModelFilePolicy.markerFileName)
        assertEquals("Qwen3.5-0.8B_mixed48_h1024.litertlm.part", ModelFilePolicy.partFileName)
        assertEquals("Qwen3.5-0.8B_mixed48_h1024.litertlm.sha256.part", ModelFilePolicy.markerTempFileName)
    }

    @Test
    fun `文件大小必须精确匹配`() {
        assertTrue(ModelFilePolicy.validateSize(ModelFilePolicy.expectedBytes))
        assertFalse(ModelFilePolicy.validateSize(ModelFilePolicy.expectedBytes - 1))
        assertFalse(ModelFilePolicy.validateSize(ModelFilePolicy.expectedBytes + 1))
        assertFalse(ModelFilePolicy.validateSize(0L))
        assertFalse(ModelFilePolicy.validateSize(-1L))
    }

    @Test
    fun `模型文件名不区分大小写但必须是完整官方名称`() {
        assertTrue(ModelFilePolicy.isModelFileName("Qwen3.5-0.8B_mixed48_h1024.litertlm"))
        assertTrue(ModelFilePolicy.isModelFileName("qwen3.5-0.8b_mixed48_h1024.LITERTLM"))
        assertTrue(ModelFilePolicy.isModelFileName("QWEN3.5-0.8B_MIXED48_H1024.LITERTLM"))
        assertFalse(ModelFilePolicy.isModelFileName("Qwen3.5-0.8B.bin"))
        assertFalse(ModelFilePolicy.isModelFileName("Qwen3.5-0.8B_mixed48_h1024.litertlm.part"))
        assertFalse(ModelFilePolicy.isModelFileName("Qwen3.5-0.8B (1).litertlm"))
        assertFalse(ModelFilePolicy.isModelFileName("other.litertlm"))
        assertFalse(ModelFilePolicy.isModelFileName(""))
    }

    @Test
    fun `文件大小展示遵守二进制换算和边界`() {
        assertEquals("未知大小", ModelFilePolicy.formatBytes(-1L))
        assertEquals("0 B", ModelFilePolicy.formatBytes(0L))
        assertEquals("1023 B", ModelFilePolicy.formatBytes(1023L))
        assertEquals("1.0 KB", ModelFilePolicy.formatBytes(1024L))
        assertEquals("1.5 KB", ModelFilePolicy.formatBytes(1536L))
        assertEquals("1.0 MB", ModelFilePolicy.formatBytes(1024L * 1024L))
        assertEquals("464.0 MB", ModelFilePolicy.formatBytes(ModelFilePolicy.expectedBytes))
        assertEquals("1.0 GB", ModelFilePolicy.formatBytes(1024L * 1024L * 1024L))
    }
}