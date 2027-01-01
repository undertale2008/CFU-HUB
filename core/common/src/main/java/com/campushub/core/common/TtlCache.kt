package com.campushub.core.common

import java.util.concurrent.ConcurrentHashMap

/**
 * 简单的内存 TTL 缓存（线程安全，仅存活在当前进程内，不落盘）。
 *
 * 读取时惰性检查过期；[now] 可注入，便于单测。
 */
class TtlCache<K : Any, V : Any>(
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private class Entry<V>(val value: V, val expiresAt: Long)

    private val entries = ConcurrentHashMap<K, Entry<V>>()

    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (now() >= entry.expiresAt) {
            entries.remove(key, entry)
            return null
        }
        return entry.value
    }

    fun put(key: K, value: V, ttlMillis: Long) {
        if (ttlMillis <= 0L) {
            entries.remove(key)
            return
        }
        entries[key] = Entry(value, now() + ttlMillis)
    }

    fun remove(key: K) {
        entries.remove(key)
    }

    fun clear() {
        entries.clear()
    }
}
