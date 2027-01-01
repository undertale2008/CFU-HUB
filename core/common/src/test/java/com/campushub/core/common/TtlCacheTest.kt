package com.campushub.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TtlCacheTest {
    @Test
    fun expiresAfterTtl() {
        var now = 0L
        val cache = TtlCache<String, String>(now = { now })
        cache.put("key", "v1", 1_000L)

        assertEquals("v1", cache.get("key"))

        now = 999L
        assertEquals("v1", cache.get("key"))

        now = 1_000L
        assertNull(cache.get("key"))
    }

    @Test
    fun putReplacesValueBeforeExpiry() {
        var now = 0L
        val cache = TtlCache<String, String>(now = { now })
        cache.put("key", "v1", 1_000L)

        now = 500L
        cache.put("key", "v2", 1_000L)
        assertEquals("v2", cache.get("key"))

        now = 1_499L
        assertEquals("v2", cache.get("key"))

        now = 1_500L
        assertNull(cache.get("key"))
    }

    @Test
    fun clearAndRemoveDropEntries() {
        val cache = TtlCache<String, String>(now = { 0L })
        cache.put("a", "1", 1_000L)
        cache.put("b", "2", 1_000L)

        cache.remove("a")
        assertNull(cache.get("a"))
        assertEquals("2", cache.get("b"))

        cache.clear()
        assertNull(cache.get("b"))
    }
}
