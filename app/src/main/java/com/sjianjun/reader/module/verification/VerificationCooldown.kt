package com.sjianjun.reader.module.verification

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * 人机验证后的冷却控制（按站点）。
 *
 * 同一站点首次访问必然要验证，验证通过后应立即继续抓取，不加冷却；
 * 只有抓取一段时间后再次触发验证，才说明进入风控窗口，此时才设置冷却。
 */
object VerificationCooldown {
    /** 每个站点已完成的验证次数 */
    private val verifyCounts = ConcurrentHashMap<String, Int>()

    /** 每个站点最近一次「再次验证」的时间戳（首次验证不记录） */
    private val lastVerifyTimes = ConcurrentHashMap<String, Long>()

    private fun siteKey(url: String): String =
        url.toHttpUrlOrNull()?.host ?: url.substringBefore('/')

    /**
     * 验证页正常结束时调用。
     * 首次验证不计冷却；同一站点第二次及以后验证才记录时间戳。
     */
    fun onVerified(url: String) {
        val key = siteKey(url)
        val count = (verifyCounts[key] ?: 0) + 1
        verifyCounts[key] = count
        if (count > 1) {
            lastVerifyTimes[key] = System.currentTimeMillis()
        }
    }

    /**
     * 当前站点是否还处于验证后冷却期。
     * @return 还需等待的毫秒数，0 表示无需等待
     */
    fun remainingCooldownMs(url: String, cooldownMs: Long): Long {
        if (cooldownMs <= 0) return 0
        val last = lastVerifyTimes[siteKey(url)] ?: return 0
        val remaining = cooldownMs - (System.currentTimeMillis() - last)
        return if (remaining > 0) remaining else 0
    }
}
