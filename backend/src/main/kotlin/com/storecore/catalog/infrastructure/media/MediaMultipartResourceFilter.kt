package com.storecore.catalog.infrastructure.media

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.catalog.application.media.MediaUploadQuota
import com.storecore.catalog.application.media.MediaUploadQuotaResult
import com.storecore.catalog.domain.media.CatalogMediaDraftId
import com.storecore.catalog.domain.media.MediaOwnerId
import com.storecore.catalog.domain.media.MediaUploadEnvelopeDecision
import com.storecore.catalog.domain.media.MediaUploadEnvelopeReject
import com.storecore.catalog.domain.media.MediaUploadResourceLimits
import com.storecore.catalog.domain.media.reject
import com.storecore.identity.application.AuthenticationFailed
import com.storecore.identity.infrastructure.web.BaseResponse
import com.storecore.identity.infrastructure.web.InstallationOrigin
import com.storecore.identity.infrastructure.web.RequestAuth
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.Part
import org.apache.tomcat.util.http.fileupload.FileItem
import org.apache.tomcat.util.http.fileupload.FileUpload
import org.apache.tomcat.util.http.fileupload.FileUploadException
import org.apache.tomcat.util.http.fileupload.UploadContext
import org.apache.tomcat.util.http.fileupload.disk.DiskFileItemFactory
import org.apache.tomcat.util.http.fileupload.impl.SizeException
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.Enumeration
import java.util.Locale

/** Pre-DispatcherServlet envelope for media uploads. Origin, USER session, size, and quota only. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@ConditionalOnProperty(name = ["storecore.identity.enabled"], havingValue = "true", matchIfMissing = true)
class MediaMultipartResourceFilter(
    private val origin: InstallationOrigin,
    private val auth: RequestAuth,
    private val quota: MediaUploadQuota,
    private val mapper: ObjectMapper,
    private val limits: MediaUploadResourceLimits = MediaUploadResourceLimits.standard(),
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        if (request.method != "POST") return true
        val path = request.requestURI.removePrefix(request.contextPath)
        val match = PATH.matchEntire(path) ?: return true
        return CatalogMediaDraftId.fromWire(match.groupValues[1]) == null
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        if (!origin.accepts(request.getHeader(HttpHeaders.ORIGIN))) {
            reject(response, MediaUploadEnvelopeReject.ORIGIN_INVALID)
            return
        }
        val owner = owner(request) ?: run {
            reject(response, MediaUploadEnvelopeReject.SESSION_INVALID)
            return
        }
        val contentType = request.contentType?.lowercase(Locale.ROOT) ?: ""
        if (!contentType.startsWith(MULTIPART)) {
            reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            return
        }
        val chunked = request.getHeader(HttpHeaders.TRANSFER_ENCODING)?.lowercase(Locale.ROOT)?.contains("chunked") == true
        if (!chunked) {
            when (val length = limits.declaredLength(request.contentLengthLong)) {
                MediaUploadEnvelopeDecision.Admit -> Unit
                is MediaUploadEnvelopeDecision.Reject -> {
                    reject(response, length.reason)
                    return
                }
                MediaUploadEnvelopeDecision.Unknown -> {
                    reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
                    return
                }
            }
        }
        val acquired = quota.acquire(owner)
        val lease = when (acquired) {
            is MediaUploadQuotaResult.Acquired -> acquired.lease
            is MediaUploadQuotaResult.Exhausted -> {
                reject(response, MediaUploadEnvelopeReject.QUOTA_EXHAUSTED, acquired.retryAfterSeconds)
                return
            }
            MediaUploadQuotaResult.Unknown -> {
                reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
                return
            }
        }
        try {
            val inbound = if (chunked) bounded(request, response) ?: return else request
            when (val parts = inspect(inbound)) {
                MediaUploadEnvelopeDecision.Admit -> chain.doFilter(inbound, response)
                is MediaUploadEnvelopeDecision.Reject -> reject(response, parts.reason)
                MediaUploadEnvelopeDecision.Unknown -> reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            }
        } finally {
            lease.close()
        }
    }

    private fun owner(request: HttpServletRequest) = try {
        val principal = auth.internal(request)
        MediaOwnerId.fromWire(principal.userId)
    } catch (_: AuthenticationFailed) {
        null
    }

    private fun bounded(request: HttpServletRequest, response: HttpServletResponse): HttpServletRequest? {
        val body = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        val stream = request.inputStream
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            when (val decision = limits.streamedLength(total, false)) {
                is MediaUploadEnvelopeDecision.Reject -> {
                    reject(response, decision.reason)
                    return null
                }
                MediaUploadEnvelopeDecision.Unknown -> {
                    reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
                    return null
                }
                MediaUploadEnvelopeDecision.Admit -> body.write(buffer, 0, read)
            }
        }
        when (val decision = limits.streamedLength(total, true)) {
            is MediaUploadEnvelopeDecision.Reject -> {
                reject(response, decision.reason)
                return null
            }
            MediaUploadEnvelopeDecision.Unknown, MediaUploadEnvelopeDecision.Admit -> if (total == 0L) {
                reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
                return null
            }
        }
        val bytes = body.toByteArray()
        val parts = try {
            parseCountedParts(bytes, request)
        } catch (ex: FileUploadException) {
            reject(
                response,
                if (ex is SizeException) MediaUploadEnvelopeReject.REQUEST_TOO_LARGE
                else MediaUploadEnvelopeReject.ENVELOPE_INVALID,
            )
            return null
        } catch (_: Exception) {
            reject(response, MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            return null
        }
        return CountedMultipartRequest(request, bytes, parts)
    }

    private fun parseCountedParts(bytes: ByteArray, request: HttpServletRequest): List<Part> {
        val factory = DiskFileItemFactory()
        factory.sizeThreshold = limits.maxRequestBytes.value.toInt()
        val upload = FileUpload()
        upload.fileItemFactory = factory
        upload.sizeMax = limits.maxRequestBytes.value
        upload.fileSizeMax = limits.maxRequestBytes.value
        upload.fileCountMax = limits.maxParts.value.toLong()
        upload.partHeaderSizeMax = limits.maxPartHeaderBytes.value.toInt()
        val contentType = request.contentType ?: throw FileUploadException("multipart content-type required")
        val encoding = request.characterEncoding ?: Charsets.UTF_8.name()
        val items = upload.parseRequest(object : UploadContext {
            override fun getCharacterEncoding(): String = encoding
            override fun getContentType(): String = contentType
            override fun getInputStream() = ByteArrayInputStream(bytes)
            override fun contentLength() = bytes.size.toLong()
        })
        return items.map(::FileItemPart)
    }

    private fun inspect(request: HttpServletRequest): MediaUploadEnvelopeDecision {
        val parts = try {
            request.parts
        } catch (_: Exception) {
            return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        }
        if (parts.size > limits.maxParts.value) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        var files = 0
        var bytes = 0L
        for (part in parts) {
            if (!headersFit(part)) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            bytes += part.size
            if (bytes > limits.maxRequestBytes.value) return reject(MediaUploadEnvelopeReject.REQUEST_TOO_LARGE)
            val filename = part.submittedFileName
            if (filename != null) {
                files++
                if (files > limits.maxFileParts.value) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
                if (filename.length > limits.maxFileNameBytes.value) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            } else if (part.size > limits.maxFieldBytes.value) {
                return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
            }
            if (part.name.length > limits.maxFieldBytes.value) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        }
        if (files != limits.maxFileParts.value) return reject(MediaUploadEnvelopeReject.ENVELOPE_INVALID)
        return MediaUploadEnvelopeDecision.Admit
    }

    private fun headersFit(part: Part): Boolean {
        var size = 0L
        for (name in part.headerNames) {
            size += name.length
            if (size > limits.maxPartHeaderBytes.value) return false
            for (value in part.getHeaders(name)) {
                size += value.length
                if (size > limits.maxPartHeaderBytes.value) return false
            }
        }
        return true
    }

    private fun reject(response: HttpServletResponse, reason: MediaUploadEnvelopeReject, retryAfter: Long? = null) {
        if (response.isCommitted) return
        val status = when (reason) {
            MediaUploadEnvelopeReject.ORIGIN_INVALID -> 403
            MediaUploadEnvelopeReject.SESSION_INVALID -> 401
            MediaUploadEnvelopeReject.REQUEST_TOO_LARGE -> 413
            MediaUploadEnvelopeReject.QUOTA_EXHAUSTED -> 429
            MediaUploadEnvelopeReject.ENVELOPE_INVALID -> 400
            MediaUploadEnvelopeReject.UNKNOWN -> 400
        }
        response.status = status
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        if (reason == MediaUploadEnvelopeReject.QUOTA_EXHAUSTED) {
            response.setHeader(HttpHeaders.RETRY_AFTER, (retryAfter ?: limits.retryAfterSeconds.value.toLong()).toString())
        }
        mapper.writeValue(
            response.outputStream,
            BaseResponse(status, null, "Request rejected", "MEDIA_UPLOAD_${reason.wire}", reason == MediaUploadEnvelopeReject.QUOTA_EXHAUSTED, null),
        )
    }

    private class CountedMultipartRequest(
        request: HttpServletRequest,
        private val bytes: ByteArray,
        private val countedParts: List<Part>,
    ) : HttpServletRequestWrapper(request) {
        override fun getContentLength(): Int = bytes.size
        override fun getContentLengthLong(): Long = bytes.size.toLong()
        override fun getInputStream(): ServletInputStream = ReplayStream(bytes)
        override fun getParts(): Collection<Part> = countedParts
        override fun getPart(name: String): Part? = countedParts.firstOrNull { it.name == name }
        override fun getHeader(name: String): String? =
            if (name.equals(HttpHeaders.CONTENT_LENGTH, ignoreCase = true)) bytes.size.toString() else super.getHeader(name)
        override fun getHeaders(name: String): Enumeration<String> =
            if (name.equals(HttpHeaders.CONTENT_LENGTH, ignoreCase = true)) {
                Collections.enumeration(listOf(bytes.size.toString()))
            } else {
                super.getHeaders(name)
            }
        override fun getIntHeader(name: String): Int =
            if (name.equals(HttpHeaders.CONTENT_LENGTH, ignoreCase = true)) bytes.size else super.getIntHeader(name)
    }

    private class FileItemPart(private val item: FileItem) : Part {
        override fun getInputStream() = item.inputStream
        override fun getContentType(): String? = item.contentType
        override fun getName(): String = item.fieldName
        override fun getSubmittedFileName(): String? = if (item.isFormField) null else item.name
        override fun getSize(): Long = item.size
        override fun write(fileName: String) {
            item.write(java.io.File(fileName))
        }
        override fun delete() {
            item.delete()
        }
        override fun getHeader(name: String): String? = item.headers?.getHeader(name)
        override fun getHeaders(name: String): Collection<String> = headerValues(name)
        override fun getHeaderNames(): Collection<String> {
            val names = item.headers?.headerNames ?: return emptyList()
            return buildList { while (names.hasNext()) add(names.next()) }
        }
        private fun headerValues(name: String): Collection<String> {
            val values = item.headers?.getHeaders(name) ?: return emptyList()
            return buildList { while (values.hasNext()) add(values.next()) }
        }
    }

    private class ReplayStream(bytes: ByteArray) : ServletInputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        override fun read(): Int = delegate.read()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)
        override fun isFinished() = delegate.available() == 0
        override fun isReady() = true
        override fun setReadListener(listener: ReadListener) {
            if (isFinished) listener.onAllDataRead() else listener.onDataAvailable()
        }
    }

    companion object {
        private val PATH = Regex("^/api/v1/user/catalog/media-drafts/([0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})/uploads$")
        private const val MULTIPART = "multipart/form-data"
    }
}
