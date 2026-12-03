package com.storecore.catalog.media

import com.storecore.catalog.domain.media.MediaByteLimit
import com.storecore.catalog.domain.media.MediaCountLimit
import com.storecore.catalog.domain.media.MediaUploadEnvelopeDecision
import com.storecore.catalog.domain.media.MediaUploadEnvelopeReject
import com.storecore.catalog.domain.media.MediaUploadResourceLimits
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MediaUploadResourceDomainTest {
    @Test
    fun `closed reject codes translate once and unknown never becomes a known reason`() {
        assertEquals(MediaUploadEnvelopeReject.REQUEST_TOO_LARGE, MediaUploadEnvelopeReject.fromWire("REQUEST_TOO_LARGE"))
        listOf(null, "", "request_too_large", "FUTURE", " REQUEST_TOO_LARGE").forEach {
            assertEquals(MediaUploadEnvelopeReject.UNKNOWN, MediaUploadEnvelopeReject.fromWire(it))
        }
        assertNull(MediaUploadEnvelopeDecision.Reject.create(MediaUploadEnvelopeReject.UNKNOWN))
    }

    @Test
    fun `standard limits are typed and declared length fails closed before a parser runs`() {
        val limits = MediaUploadResourceLimits.standard()
        assertEquals(10L * 1024 * 1024, limits.maxRequestBytes.value)
        assertEquals(1, limits.maxConcurrency.value)
        assertEquals(1, limits.maxFileParts.value)
        assertEquals(MediaUploadEnvelopeDecision.Unknown, limits.declaredLength(-1))
        assertEquals(
            MediaUploadEnvelopeReject.ENVELOPE_INVALID,
            (limits.declaredLength(0) as MediaUploadEnvelopeDecision.Reject).reason,
        )
        assertEquals(
            MediaUploadEnvelopeReject.REQUEST_TOO_LARGE,
            (limits.declaredLength(limits.maxRequestBytes.value + 1) as MediaUploadEnvelopeDecision.Reject).reason,
        )
        assertEquals(MediaUploadEnvelopeDecision.Admit, limits.declaredLength(limits.maxRequestBytes.value))
    }

    @Test
    fun `stream counters cut overflow and empty finished bodies`() {
        val limits = MediaUploadResourceLimits.standard()
        assertEquals(
            MediaUploadEnvelopeReject.REQUEST_TOO_LARGE,
            (limits.streamedLength(limits.maxRequestBytes.value + 1, false) as MediaUploadEnvelopeDecision.Reject).reason,
        )
        assertEquals(
            MediaUploadEnvelopeReject.ENVELOPE_INVALID,
            (limits.streamedLength(0, true) as MediaUploadEnvelopeDecision.Reject).reason,
        )
        assertEquals(MediaUploadEnvelopeDecision.Unknown, limits.streamedLength(-1, false))
        assertEquals(MediaUploadEnvelopeDecision.Admit, limits.streamedLength(4, true))
    }

    @Test
    fun `invalid limit shapes fail instead of being repaired`() {
        val standard = MediaUploadResourceLimits.standard()
        assertNull(
            MediaUploadResourceLimits.create(
                standard.maxRequestBytes,
                MediaCountLimit.fromWire(3),
                standard.maxParts,
                standard.maxFileParts,
                standard.maxPartHeaderBytes,
                standard.maxFieldBytes,
                standard.maxFileNameBytes,
                standard.retryAfterSeconds,
            ),
        )
        assertNull(
            MediaUploadResourceLimits.create(
                standard.maxRequestBytes,
                standard.maxConcurrency,
                standard.maxParts,
                MediaCountLimit.fromWire(2),
                standard.maxPartHeaderBytes,
                standard.maxFieldBytes,
                standard.maxFileNameBytes,
                standard.retryAfterSeconds,
            ),
        )
        assertNull(MediaByteLimit.fromWire(0))
        assertTrue(standard.maxFileParts.value == 1)
    }
}
