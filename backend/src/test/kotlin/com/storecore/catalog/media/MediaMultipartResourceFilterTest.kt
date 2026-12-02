package com.storecore.catalog.media

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.storecore.catalog.infrastructure.media.InMemoryMediaUploadQuota
import com.storecore.catalog.infrastructure.media.MediaMultipartResourceFilter
import com.storecore.identity.application.AuthenticationFailed
import com.storecore.identity.application.IdentityUseCases
import com.storecore.identity.domain.IdentityRealm
import com.storecore.identity.domain.InternalRole
import com.storecore.identity.domain.InternalUserPrincipal
import com.storecore.identity.infrastructure.web.InstallationOrigin
import com.storecore.identity.infrastructure.web.RequestAuth
import jakarta.servlet.http.Cookie
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.Part
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class MediaMultipartResourceFilterTest {
    private val identity = Mockito.mock(IdentityUseCases::class.java)
    private val quota = InMemoryMediaUploadQuota()
    private val hits = AtomicInteger(0)
    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        hits.set(0)
        val origin = InstallationOrigin(ORIGIN)
        val filter = MediaMultipartResourceFilter(origin, RequestAuth(identity, origin), quota, jacksonObjectMapper())
        mvc = MockMvcBuilders.standaloneSetup(Probe(hits)).addFilters<org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder>(filter).build()
        Mockito.`when`(identity.authenticate(IdentityRealm.USER, "user-session"))
            .thenReturn(InternalUserPrincipal(UUID.randomUUID(), 84, setOf(InternalRole.OPERATOR)))
        Mockito.`when`(identity.authenticate(IdentityRealm.USER, "bad-session")).thenThrow(AuthenticationFailed())
    }

    @Test
    fun `origin and session failures stop before the handler and before parts are required`() {
        assertRejected(post().header(HttpHeaders.ORIGIN, "https://evil.test"), 403, "MEDIA_UPLOAD_ORIGIN_INVALID")
        assertRejected(post(), 403, "MEDIA_UPLOAD_ORIGIN_INVALID")
        assertRejected(post().header(HttpHeaders.ORIGIN, ORIGIN), 401, "MEDIA_UPLOAD_SESSION_INVALID")
        assertRejected(post().header(HttpHeaders.ORIGIN, ORIGIN).cookie(Cookie(RequestAuth.INTERNAL_COOKIE, "bad-session")), 401, "MEDIA_UPLOAD_SESSION_INVALID")
        assertEquals(0, hits.get())
    }

    @Test
    fun `declared size failures stop before multipart parsing`() {
        val oversized = MockMvcRequestBuilders.post(PATH)
            .header(HttpHeaders.ORIGIN, ORIGIN)
            .cookie(session)
            .contentType(MediaType.MULTIPART_FORM_DATA)
            .with { request: MockHttpServletRequest ->
                val spy = Mockito.spy(request)
                Mockito.doReturn(10L * 1024 * 1024 + 1).`when`(spy).getContentLengthLong()
                Mockito.doThrow(AssertionError("parts must not be parsed after declared size reject"))
                    .`when`(spy).getParts()
                spy
            }
        val response = mvc.perform(oversized).andReturn().response
        assertEquals(413, response.status)
        assertEquals("MEDIA_UPLOAD_REQUEST_TOO_LARGE", json(response.contentAsString)["errorCode"].asText())
        assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL))
        assertNull(response.getHeader(HttpHeaders.RETRY_AFTER))
        assertEquals(0, hits.get())
    }

    @Test
    fun `chunked body under the limit is admitted from the counted bytes`() {
        val response = mvc.perform(chunkedUnderLimit()).andReturn().response
        assertEquals(204, response.status)
        assertEquals(1, hits.get())
    }

    @Test
    fun `chunked overflow is cut by the stream counter`() {
        val body = ByteArray(10 * 1024 * 1024 + 1)
        val response = mvc.perform(
            MockMvcRequestBuilders.post(PATH)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .header(HttpHeaders.TRANSFER_ENCODING, "chunked")
                .cookie(session)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .content(body),
        ).andReturn().response
        assertEquals(413, response.status)
        assertEquals("MEDIA_UPLOAD_REQUEST_TOO_LARGE", json(response.contentAsString)["errorCode"].asText())
        assertEquals(0, hits.get())
    }

    @Test
    fun `quota exhaustion is 429 with Retry-After and releases the slot`() {
        val lease = (quota.acquire(requireNotNull(com.storecore.catalog.domain.media.MediaOwnerId.fromWire(84)))
            as com.storecore.catalog.application.media.MediaUploadQuotaResult.Acquired).lease
        val limited = mvc.perform(admitted()).andReturn().response
        assertEquals(429, limited.status)
        assertEquals("MEDIA_UPLOAD_QUOTA_EXHAUSTED", json(limited.contentAsString)["errorCode"].asText())
        assertEquals("1", limited.getHeader(HttpHeaders.RETRY_AFTER))
        assertEquals(true, json(limited.contentAsString)["retryable"].asBoolean())
        assertEquals(0, hits.get())
        lease.close()
        val ok = mvc.perform(admitted()).andReturn().response
        assertEquals(204, ok.status)
        assertEquals(1, hits.get())
    }

    @Test
    fun `one file part is admitted and a second file part fails closed`() {
        assertEquals(204, mvc.perform(admitted()).andReturn().response.status)
        val rejected = mvc.perform(admitted().part(MockPart("other", "b.bin", byteArrayOf(2)))).andReturn().response
        assertEquals(400, rejected.status)
        assertEquals("MEDIA_UPLOAD_ENVELOPE_INVALID", json(rejected.contentAsString)["errorCode"].asText())
        assertEquals(1, hits.get())
    }

    @Test
    fun `an oversized text field fails closed without hitting the handler`() {
        val field = MockPart("uploadId", "x".repeat(129).toByteArray())
        val rejected = mvc.perform(multipart(field, MockPart("file", "a.bin", byteArrayOf(1)))).andReturn().response
        assertEquals(400, rejected.status)
        assertEquals("MEDIA_UPLOAD_ENVELOPE_INVALID", json(rejected.contentAsString)["errorCode"].asText())
        assertEquals(0, hits.get())
    }

    @Test
    fun `json bodies and other routes are not admitted as media uploads`() {
        val jsonBody = mvc.perform(
            MockMvcRequestBuilders.post(PATH)
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"),
        ).andReturn().response
        assertEquals(400, jsonBody.status)
        assertEquals("MEDIA_UPLOAD_ENVELOPE_INVALID", json(jsonBody.contentAsString)["errorCode"].asText())
        val other = mvc.perform(
            MockMvcRequestBuilders.post("/api/v1/user/catalog/products/sku-1")
                .header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(session)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"),
        ).andReturn().response
        assertTrue(other.status == 404 || other.status == 405)
        assertFalse(other.contentAsString.contains("MEDIA_UPLOAD_"))
        assertEquals(0, hits.get())
    }

    private fun chunkedUnderLimit(): org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder {
        val boundary = "StoreCoreTask006"
        val crlf = "\r\n"
        val file = byteArrayOf(1, 2, 3)
        val preamble = buildString {
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"uploadId\"$crlf$crlf")
            append(UUID.randomUUID().toString())
            append(crlf)
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"a.bin\"$crlf")
            append("Content-Type: application/octet-stream$crlf$crlf")
        }.toByteArray(Charsets.ISO_8859_1)
        val body = preamble + file + "\r\n--$boundary--\r\n".toByteArray(Charsets.ISO_8859_1)
        return MockMvcRequestBuilders.post(PATH)
            .header(HttpHeaders.ORIGIN, ORIGIN)
            .header(HttpHeaders.TRANSFER_ENCODING, "chunked")
            .cookie(session)
            .contentType("multipart/form-data; boundary=$boundary")
            .content(body)
            .with { incoming: MockHttpServletRequest ->
                val spy = Mockito.spy(incoming)
                Mockito.doReturn(-1).`when`(spy).getContentLength()
                Mockito.doReturn(-1L).`when`(spy).getContentLengthLong()
                Mockito.doAnswer {
                    val leftover = incoming.inputStream.readAllBytes()
                    if (leftover.isEmpty()) {
                        emptyList<Part>()
                    } else {
                        listOf(MockPart("file", "a.bin", leftover.copyOf(minOf(3, leftover.size))))
                    }
                }.`when`(spy).parts
                spy
            }
    }

    private fun admitted() = multipart(
        MockPart("uploadId", UUID.randomUUID().toString().toByteArray()),
        MockPart("file", "a.bin", byteArrayOf(1, 2, 3)),
    )

    private fun multipart(vararg parts: MockPart): org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder {
        val request = MockMvcRequestBuilders.multipart(PATH)
        request.header(HttpHeaders.ORIGIN, ORIGIN)
        request.cookie(session)
        parts.forEach { request.part(it) }
        request.with { incoming: MockHttpServletRequest ->
            val spy = Mockito.spy(incoming)
            Mockito.doReturn(64L).`when`(spy).getContentLengthLong()
            spy
        }
        return request
    }

    private fun post() = MockMvcRequestBuilders.post(PATH).contentType(MediaType.MULTIPART_FORM_DATA).content(byteArrayOf(1))

    private fun assertRejected(builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder, status: Int, code: String) {
        val response = mvc.perform(builder).andReturn().response
        assertEquals(status, response.status)
        assertEquals(code, json(response.contentAsString)["errorCode"].asText())
        assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL))
    }

    private fun json(body: String) = jacksonObjectMapper().readTree(body)
    private val session get() = Cookie(RequestAuth.INTERNAL_COOKIE, "user-session")

    @RestController
    class Probe(private val hits: AtomicInteger) {
        @PostMapping("/api/v1/user/catalog/media-drafts/{draftId}/uploads")
        fun accept(request: HttpServletRequest): org.springframework.http.ResponseEntity<Void> {
            val files = request.parts.count { it.submittedFileName != null }
            check(files == 1) { "handler must see the counted file part, saw $files" }
            hits.incrementAndGet()
            return org.springframework.http.ResponseEntity.noContent().build()
        }
    }

    companion object {
        private const val ORIGIN = "https://shop.example.test"
        private const val PATH = "/api/v1/user/catalog/media-drafts/11111111-1111-4111-8111-111111111111/uploads"
    }
}
