package com.tiegongji88.autobook

import com.tiegongji88.autobook.core.InMemoryDedupStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 去重存储：TTL、失败冷却、过期后可再次处理。 */
class DedupStoreTest {

    private val t0 = 1_000_000L
    private val ttl = 600_000L
    private val cooldown = 30_000L

    @Test
    fun `prepared 后 TTL 内判重`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        store.markPrepared("fp1", t0)
        assertTrue(store.isDuplicate("fp1", t0 + 1))
        assertTrue(store.isDuplicate("fp1", t0 + ttl - 1))
    }

    @Test
    fun `prepared 超过 TTL 后可再次处理`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        store.markPrepared("fp1", t0)
        assertFalse(store.isDuplicate("fp1", t0 + ttl))
        assertFalse(store.isDuplicate("fp1", t0 + ttl * 2))
    }

    @Test
    fun `failed 冷却期内判重`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        store.markFailed("fp1", t0)
        assertTrue(store.isDuplicate("fp1", t0 + cooldown - 1))
    }

    @Test
    fun `failed 冷却结束后可重试`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        store.markFailed("fp1", t0)
        assertFalse(store.isDuplicate("fp1", t0 + cooldown))
    }

    @Test
    fun `未记录过的指纹不算重复`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        assertFalse(store.isDuplicate("never-seen", t0))
    }

    @Test
    fun `失败冷却不会提前抹掉更早的 prepared TTL`() = runTest {
        val store = InMemoryDedupStore(ttl, cooldown)
        store.markPrepared("fp1", t0)
        store.markFailed("fp1", t0 + 1)
        // prepared 的过期时刻仍是 t0+ttl，晚于失败冷却
        assertTrue(store.isDuplicate("fp1", t0 + ttl - 1))
    }
}