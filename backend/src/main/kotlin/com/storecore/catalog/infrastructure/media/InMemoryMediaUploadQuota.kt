package com.storecore.catalog.infrastructure.media

import com.storecore.catalog.application.media.MediaUploadQuota
import com.storecore.catalog.application.media.MediaUploadQuotaResult
import com.storecore.catalog.domain.media.MediaOwnerId
import com.storecore.catalog.domain.media.MediaUploadResourceLimits
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

@Component
class InMemoryMediaUploadQuota(
    private val limits: MediaUploadResourceLimits = MediaUploadResourceLimits.standard(),
) : MediaUploadQuota {
    private val global = AtomicInteger(0)
    private val actors = ConcurrentHashMap<Long, AtomicInteger>()

    override fun acquire(owner: MediaOwnerId): MediaUploadQuotaResult {
        while (true) {
            val used = global.get()
            if (used < 0) return MediaUploadQuotaResult.Unknown
            if (used >= limits.maxConcurrency.value) return exhausted()
            if (!global.compareAndSet(used, used + 1)) continue
            val actor = actors.computeIfAbsent(owner.value) { AtomicInteger(0) }
            while (true) {
                val held = actor.get()
                if (held < 0) {
                    global.decrementAndGet()
                    return MediaUploadQuotaResult.Unknown
                }
                if (held >= limits.maxConcurrency.value) {
                    global.decrementAndGet()
                    return exhausted()
                }
                if (actor.compareAndSet(held, held + 1)) {
                    return MediaUploadQuotaResult.Acquired(AutoCloseable {
                        actor.decrementAndGet()
                        global.decrementAndGet()
                    })
                }
            }
        }
    }

    private fun exhausted() = MediaUploadQuotaResult.Exhausted(limits.retryAfterSeconds.value.toLong())
}
