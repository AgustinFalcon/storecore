package com.storecore.catalog.media

import com.storecore.catalog.infrastructure.media.worker.MediaBrokerOperation
import com.storecore.catalog.infrastructure.media.worker.MediaBrokerProtocolV1
import com.storecore.catalog.infrastructure.media.worker.MediaBrokerRequest
import com.storecore.catalog.infrastructure.media.worker.MediaBrokerResponse
import com.storecore.catalog.infrastructure.media.worker.MediaBrokerResult
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

class MediaBrokerProtocolV1Test {
    private val vectors = Properties().apply {
        Files.newInputStream(Path.of("media-broker/vectors/v1.properties")).use(::load)
    }

    @Test
    fun `request codec matches Rust golden vector and protects mutable input`() {
        val jobId = hex("00112233445566778899aabbccddeeff")
        val digest = ByteArray(32) { it.toByte() }
        val request = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.SEAL_INPUT, jobId, 7, digest, 5))
        jobId.fill(99)
        digest.fill(99)

        val encoded = MediaBrokerProtocolV1.encodeRequest(request)
        assertArrayEquals(hex(vectors.getProperty("request")), encoded)
        val decoded = requireNotNull(MediaBrokerProtocolV1.decodeRequest(encoded))
        assertArrayEquals(hex("00112233445566778899aabbccddeeff"), decoded.jobId())
        assertArrayEquals(ByteArray(32) { it.toByte() }, decoded.digest())
        assertEquals(5, decoded.size)
    }

    @Test
    fun `response codec matches Rust golden vector`() {
        val response = requireNotNull(
            MediaBrokerResponse.create(
                MediaBrokerResult.SNAPSHOT_ACCEPTED,
                hex("00112233445566778899aabbccddeeff"),
                7,
            ),
        )
        val encoded = MediaBrokerProtocolV1.encodeResponse(response)

        assertArrayEquals(hex(vectors.getProperty("response")), encoded)
        assertEquals(MediaBrokerResult.SNAPSHOT_ACCEPTED, requireNotNull(MediaBrokerProtocolV1.decodeResponse(encoded)).result)
    }

    @Test
    fun `claim and ack frames match Rust golden vectors`() {
        val jobId = hex("00112233445566778899aabbccddeeff")
        val digest = ByteArray(32) { it.toByte() }
        val ack = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.ACK_OUTPUT, jobId, 7, digest, 5))
        val claim = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.CLAIM_OUTPUT, jobId, 7, digest, 5))
        assertArrayEquals(hex(vectors.getProperty("request_ack")), MediaBrokerProtocolV1.encodeRequest(ack))
        assertArrayEquals(hex(vectors.getProperty("request_claim")), MediaBrokerProtocolV1.encodeRequest(claim))
        assertEquals(
            MediaBrokerResult.ACK_ACCEPTED,
            requireNotNull(MediaBrokerProtocolV1.decodeResponse(hex(vectors.getProperty("response_ack")))).result,
        )
        assertEquals(
            MediaBrokerResult.ARTIFACT_READY,
            requireNotNull(MediaBrokerProtocolV1.decodeResponse(hex(vectors.getProperty("response_artifact")))).result,
        )
    }

    @Test
    fun `lifecycle frames match Rust golden vectors`() {
        val jobId = hex("00112233445566778899aabbccddeeff")
        val digest = ByteArray(32) { it.toByte() }
        val zeroDigest = ByteArray(32)
        val allocate = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.ALLOCATE, jobId, 7, digest, 5))
        val start = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.START, jobId, 7, zeroDigest, 0))
        val terminate = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.TERMINATE, jobId, 7, zeroDigest, 0))
        val inspect = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.INSPECT, jobId, 7, zeroDigest, 0))
        val quarantine = requireNotNull(MediaBrokerRequest.create(MediaBrokerOperation.QUARANTINE, jobId, 7, zeroDigest, 0))
        assertArrayEquals(hex(vectors.getProperty("request_allocate")), MediaBrokerProtocolV1.encodeRequest(allocate))
        assertArrayEquals(hex(vectors.getProperty("request_start")), MediaBrokerProtocolV1.encodeRequest(start))
        assertArrayEquals(hex(vectors.getProperty("request_terminate")), MediaBrokerProtocolV1.encodeRequest(terminate))
        assertArrayEquals(hex(vectors.getProperty("request_inspect")), MediaBrokerProtocolV1.encodeRequest(inspect))
        assertArrayEquals(hex(vectors.getProperty("request_quarantine")), MediaBrokerProtocolV1.encodeRequest(quarantine))
        assertEquals(MediaBrokerOperation.ALLOCATE, requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_allocate")))).operation)
        assertEquals(MediaBrokerOperation.START, requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_start")))).operation)
        assertEquals(MediaBrokerOperation.TERMINATE, requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_terminate")))).operation)
        assertEquals(MediaBrokerOperation.INSPECT, requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_inspect")))).operation)
        assertEquals(MediaBrokerOperation.QUARANTINE, requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_quarantine")))).operation)
        assertEquals(
            MediaBrokerResult.INSPECTED,
            requireNotNull(MediaBrokerProtocolV1.decodeResponse(hex(vectors.getProperty("response_inspected")))).result,
        )
        val inspected = requireNotNull(
            MediaBrokerResponse.create(MediaBrokerResult.INSPECTED, jobId, 7),
        )
        assertArrayEquals(hex(vectors.getProperty("response_inspected")), MediaBrokerProtocolV1.encodeResponse(inspected))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.START, jobId, 7, digest, 0))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.START, jobId, 7, zeroDigest, 5))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.ALLOCATE, jobId, 7, digest, 0))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.SEAL_INPUT, jobId, 7, digest, 0))
    }

    @Test
    fun `wire translators expose Unknown and decoders reject it at the boundary`() {
        assertSame(MediaBrokerOperation.UNKNOWN, MediaBrokerOperation.fromWire(99))
        assertSame(MediaBrokerResult.UNKNOWN, MediaBrokerResult.fromWire(99))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.UNKNOWN, ByteArray(16), 1, ByteArray(32), 1))

        val unknownOperation = hex(vectors.getProperty("request")).also { it[6] = 99 }
        val unknownResult = hex(vectors.getProperty("response")).also { it[6] = 99 }
        assertNull(MediaBrokerProtocolV1.decodeRequest(unknownOperation))
        assertNull(MediaBrokerProtocolV1.decodeResponse(unknownResult))
        assertNull(MediaBrokerProtocolV1.decodeRequest(unknownOperation.copyOf(unknownOperation.size - 1)))
    }

    @Test
    fun `revision range matches Rust at signed maximum and overflow boundary`() {
        val maxRequest = requireNotNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_max_revision"))))
        val maxResponse = requireNotNull(MediaBrokerProtocolV1.decodeResponse(hex(vectors.getProperty("response_max_revision"))))
        assertEquals(Long.MAX_VALUE, maxRequest.revision)
        assertEquals(Long.MAX_VALUE, maxResponse.revision)
        assertNull(MediaBrokerProtocolV1.decodeRequest(hex(vectors.getProperty("request_revision_overflow"))))
        assertNull(MediaBrokerProtocolV1.decodeResponse(hex(vectors.getProperty("response_revision_overflow"))))
        assertNull(MediaBrokerRequest.create(MediaBrokerOperation.SEAL_INPUT, ByteArray(16), 0, ByteArray(32), 1))
        assertNull(MediaBrokerResponse.create(MediaBrokerResult.SNAPSHOT_ACCEPTED, ByteArray(16), 0))
    }

    private fun hex(raw: String): ByteArray {
        require(raw.length % 2 == 0)
        return raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
