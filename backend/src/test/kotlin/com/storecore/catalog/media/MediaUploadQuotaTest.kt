package com.storecore.catalog.media

import com.storecore.catalog.application.media.MediaUploadQuotaResult
import com.storecore.catalog.domain.media.MediaOwnerId
import com.storecore.catalog.infrastructure.media.InMemoryMediaUploadQuota
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MediaUploadQuotaTest {
    @Test
    fun `global and actor slots of one fail closed and retry after is typed`() {
        val quota = InMemoryMediaUploadQuota()
        val owner = requireNotNull(MediaOwnerId.fromWire(7))
        val other = requireNotNull(MediaOwnerId.fromWire(8))
        val first = quota.acquire(owner) as MediaUploadQuotaResult.Acquired
        val same = quota.acquire(owner) as MediaUploadQuotaResult.Exhausted
        val cross = quota.acquire(other) as MediaUploadQuotaResult.Exhausted
        assertEquals(1L, same.retryAfterSeconds)
        assertEquals(1L, cross.retryAfterSeconds)
        first.lease.close()
        assertTrue(quota.acquire(other) is MediaUploadQuotaResult.Acquired)
    }

    @Test
    fun `concurrent acquirers never exceed the closed slot`() {
        val quota = InMemoryMediaUploadQuota()
        val owner = requireNotNull(MediaOwnerId.fromWire(3))
        val held = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val admitted = AtomicInteger(0)
        val exhausted = AtomicInteger(0)
        val barrier = CyclicBarrier(8)
        val done = CountDownLatch(8)
        repeat(8) {
            Thread {
                barrier.await(2, TimeUnit.SECONDS)
                when (val result = quota.acquire(owner)) {
                    is MediaUploadQuotaResult.Acquired -> {
                        admitted.incrementAndGet()
                        val now = held.incrementAndGet()
                        peak.updateAndGet { maxOf(it, now) }
                        Thread.sleep(20)
                        held.decrementAndGet()
                        result.lease.close()
                    }
                    is MediaUploadQuotaResult.Exhausted -> exhausted.incrementAndGet()
                    MediaUploadQuotaResult.Unknown -> Unit
                }
                done.countDown()
            }.start()
        }
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(1, peak.get())
        assertEquals(8, admitted.get() + exhausted.get())
        assertTrue(quota.acquire(owner) is MediaUploadQuotaResult.Acquired)
    }
}
