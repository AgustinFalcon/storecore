package com.storecore.catalog.application.media

import com.storecore.catalog.domain.media.MediaOwnerId

sealed interface MediaUploadQuotaResult {
    class Acquired(val lease: AutoCloseable) : MediaUploadQuotaResult
    class Exhausted(val retryAfterSeconds: Long) : MediaUploadQuotaResult
    data object Unknown : MediaUploadQuotaResult
}

fun interface MediaUploadQuota {
    fun acquire(owner: MediaOwnerId): MediaUploadQuotaResult
}
