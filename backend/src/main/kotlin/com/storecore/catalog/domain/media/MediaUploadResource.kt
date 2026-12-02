package com.storecore.catalog.domain.media

enum class MediaUploadEnvelopeReject(override val wire: String) : MediaWireType {
    ORIGIN_INVALID("ORIGIN_INVALID"),
    SESSION_INVALID("SESSION_INVALID"),
    REQUEST_TOO_LARGE("REQUEST_TOO_LARGE"),
    QUOTA_EXHAUSTED("QUOTA_EXHAUSTED"),
    ENVELOPE_INVALID("ENVELOPE_INVALID"),
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromWire(raw: String?): MediaUploadEnvelopeReject =
            entries.firstOrNull { it.wire == raw && it != UNKNOWN } ?: UNKNOWN
    }
}

sealed interface MediaUploadEnvelopeDecision {
    data object Admit : MediaUploadEnvelopeDecision
    class Reject private constructor(val reason: MediaUploadEnvelopeReject) : MediaUploadEnvelopeDecision {
        companion object {
            fun create(reason: MediaUploadEnvelopeReject): Reject? =
                reason.takeIf { it != MediaUploadEnvelopeReject.UNKNOWN }?.let(::Reject)
        }
    }
    data object Unknown : MediaUploadEnvelopeDecision
}

class MediaUploadResourceLimits private constructor(
    val maxRequestBytes: MediaByteLimit,
    val maxConcurrency: MediaCountLimit,
    val maxParts: MediaCountLimit,
    val maxFileParts: MediaCountLimit,
    val maxPartHeaderBytes: MediaByteLimit,
    val maxFieldBytes: MediaByteLimit,
    val maxFileNameBytes: MediaByteLimit,
    val retryAfterSeconds: MediaCountLimit,
) {
    fun declaredLength(length: Long): MediaUploadEnvelopeDecision {
        if (length < 0) return MediaUploadEnvelopeDecision.Unknown
        if (length == 0L) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        if (length > maxRequestBytes.value) return reject(MediaUploadEnvelopeReject.REQUEST_TOO_LARGE)
        return MediaUploadEnvelopeDecision.Admit
    }

    fun streamedLength(read: Long, finished: Boolean): MediaUploadEnvelopeDecision {
        if (read < 0) return MediaUploadEnvelopeDecision.Unknown
        if (read > maxRequestBytes.value) return reject(MediaUploadEnvelopeReject.REQUEST_TOO_LARGE)
        if (finished && read == 0L) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        return MediaUploadEnvelopeDecision.Admit
    }

    companion object {
        fun standard(): MediaUploadResourceLimits = requireNotNull(
            create(
                maxRequestBytes = MediaByteLimit.fromWire(10L * 1024L * 1024L),
                maxConcurrency = MediaCountLimit.fromWire(1),
                maxParts = MediaCountLimit.fromWire(4),
                maxFileParts = MediaCountLimit.fromWire(1),
                maxPartHeaderBytes = MediaByteLimit.fromWire(8L * 1024L),
                maxFieldBytes = MediaByteLimit.fromWire(128L),
                maxFileNameBytes = MediaByteLimit.fromWire(255L),
                retryAfterSeconds = MediaCountLimit.fromWire(1),
            ),
        )

        fun create(
            maxRequestBytes: MediaByteLimit?,
            maxConcurrency: MediaCountLimit?,
            maxParts: MediaCountLimit?,
            maxFileParts: MediaCountLimit?,
            maxPartHeaderBytes: MediaByteLimit?,
            maxFieldBytes: MediaByteLimit?,
            maxFileNameBytes: MediaByteLimit?,
            retryAfterSeconds: MediaCountLimit?,
        ): MediaUploadResourceLimits? {
            if (listOf(
                    maxRequestBytes, maxConcurrency, maxParts, maxFileParts,
                    maxPartHeaderBytes, maxFieldBytes, maxFileNameBytes, retryAfterSeconds,
                ).any { it == null }
            ) return null
            val request = requireNotNull(maxRequestBytes)
            val concurrency = requireNotNull(maxConcurrency)
            val parts = requireNotNull(maxParts)
            val files = requireNotNull(maxFileParts)
            val headers = requireNotNull(maxPartHeaderBytes)
            val fields = requireNotNull(maxFieldBytes)
            val names = requireNotNull(maxFileNameBytes)
            val retry = requireNotNull(retryAfterSeconds)
            if (concurrency.value > 2 || files.value > 1 || parts.value < files.value) return null
            if (headers.value > request.value || fields.value > request.value || names.value > request.value) return null
            return MediaUploadResourceLimits(request, concurrency, parts, files, headers, fields, names, retry)
        }
    }
}

internal fun reject(reason: MediaUploadEnvelopeReject): MediaUploadEnvelopeDecision =
    MediaUploadEnvelopeDecision.Reject.create(reason) ?: MediaUploadEnvelopeDecision.Unknown
