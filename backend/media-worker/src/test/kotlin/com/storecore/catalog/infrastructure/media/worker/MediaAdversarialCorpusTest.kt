package com.storecore.catalog.infrastructure.media.worker

import com.storecore.catalog.domain.media.MediaByteSize
import com.storecore.catalog.domain.media.MediaNormalizationLimits
import com.storecore.catalog.domain.media.MediaNormalizationProfile
import com.storecore.catalog.domain.media.MediaNormalizationRejectReason
import com.storecore.catalog.infrastructure.media.MediaContainerPreflight
import com.storecore.catalog.infrastructure.media.MediaContainerPreflightOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.zip.CRC32

/**
 * Adversarial corpus for the normalization engine: hostile or malformed containers must fail closed
 * with a closed reject reason, and sanitized output must never carry attacker-controlled metadata.
 */
class MediaAdversarialCorpusTest {
    private val engine = MediaNormalizationEngine()

    private class Case(val name: String, val bytes: ByteArray, val expected: MediaNormalizationRejectReason)

    @TestFactory
    fun `hostile PNG containers fail closed with a closed reason`(): List<DynamicTest> = pngCorpus().run()

    @TestFactory
    fun `hostile JPEG containers fail closed with a closed reason`(): List<DynamicTest> = jpegCorpus().run()

    @TestFactory
    fun `hostile WebP containers fail closed with a closed reason`(): List<DynamicTest> = webpCorpus().run()

    @TestFactory
    fun `foreign formats and degenerate inputs fail closed`(): List<DynamicTest> = foreignCorpus().run()

    @Test
    fun `request digest and size mismatches reject before parsing`() {
        val a = MediaWorkerTestFixtures.image("png")
        val b = a.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 0x01).toByte() }
        val sameSizeOtherBytes = engine.normalize(MediaWorkerTestFixtures.request(a), b)
        assertEquals(MediaNormalizationRejectReason.CORRUPT_CONTAINER, (sameSizeOtherBytes as MediaEngineResult.Rejected).reason)
        val otherSize = engine.normalize(MediaWorkerTestFixtures.request(a), a + byteArrayOf(0))
        assertEquals(MediaNormalizationRejectReason.CORRUPT_CONTAINER, (otherSize as MediaEngineResult.Rejected).reason)
    }

    @Test
    fun `a zero-byte input cannot even form a worker request`() {
        val request = MediaWorkerRequest.create(
            java.util.UUID.fromString("12345678-1234-5678-9234-567812345678"),
            ByteArray(32) { it.toByte() },
            MediaNormalizationProfile.IMAGE_IO_V1,
            MediaByteSize.fromWire(0L),
            sha256(ByteArray(0)),
            MediaNormalizationLimits.standard(),
        )
        assertNull(request)
    }

    @Test
    fun `active content inside metadata is stripped from normalized output`() {
        val marker = "<script>alert(1)</script>"
        val png = Png.assemble(
            Png.chunks(MediaWorkerTestFixtures.image("png")).also {
                it.add(1, "tEXt" to ("Comment".toByteArray() + byteArrayOf(0) + marker.toByteArray()))
            },
        )
        val jpeg = Jpeg.insertAfterSoi(
            MediaWorkerTestFixtures.image("jpeg"),
            Jpeg.segment(0xfe, marker.toByteArray()),
        )
        listOf("png" to png, "jpeg" to jpeg).forEach { (name, input) ->
            val accepted = engine.normalize(MediaWorkerTestFixtures.request(input), input) as? MediaEngineResult.Accepted
                ?: fail("$name with benign-framed active content must still normalize")
            val text = String(accepted.bytes, Charsets.ISO_8859_1)
            assertFalse(text.contains("<script"), "$name output kept active content")
            assertFalse(text.contains("alert(1)"), "$name output kept active content")
        }
    }

    @Test
    fun `every proper prefix of a legal container is rejected`() {
        val inputs = mapOf(
            "png" to MediaWorkerTestFixtures.golden("input-alpha.png"),
            "jpeg" to MediaWorkerTestFixtures.golden("input-jpeg.jpg"),
            "webp" to MediaWorkerTestFixtures.golden("input-webp.webp"),
        )
        inputs.forEach { (name, full) ->
            val lengths = (1 until full.size step 211).toSet() + (maxOf(0, full.size - 64) until full.size).toSet()
            lengths.sorted().forEach { length ->
                val prefix = full.copyOf(length)
                val result = engine.normalize(MediaWorkerTestFixtures.request(prefix), prefix)
                assertTrue(result is MediaEngineResult.Rejected, "$name truncated to $length must reject, got $result")
            }
        }
    }

    @Test
    fun `seeded byte mutations never escape the closed result space`() {
        val limits = MediaNormalizationLimits.standard()
        val goldens = listOf("input-alpha.png", "input-jpeg.jpg", "input-webp.webp")
        val random = Random(0x5eed_0004L)
        goldens.forEach { golden ->
            val original = MediaWorkerTestFixtures.golden(golden)
            repeat(MUTATIONS_PER_GOLDEN) { round ->
                val mutated = original.copyOf()
                repeat(1 + random.nextInt(4)) {
                    mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte()
                }
                val request = MediaWorkerTestFixtures.request(mutated)
                val first = engine.normalize(request, mutated)
                val second = engine.normalize(request, mutated)
                assertEquals(describe(first), describe(second), "$golden mutation $round must be deterministic")
                when (first) {
                    is MediaEngineResult.Rejected -> Unit
                    is MediaEngineResult.Accepted -> {
                        assertTrue(first.bytes.size.toLong() <= limits.maxOutputBytes.value, "$golden mutation $round output too large")
                        val checked = MediaContainerPreflight.inspect(first.bytes, limits)
                        assertTrue(
                            checked is MediaContainerPreflightOutcome.Accepted &&
                                checked.format == first.format && checked.dimensions == first.dimensions,
                            "$golden mutation $round accepted output must re-pass strict preflight",
                        )
                    }
                    else -> fail("$golden mutation $round escaped to $first")
                }
            }
        }
    }

    private fun describe(result: MediaEngineResult): String = when (result) {
        is MediaEngineResult.Accepted -> "Accepted(${result.format},${result.dimensions},${sha256(result.bytes)})"
        is MediaEngineResult.Rejected -> "Rejected(${result.reason})"
        else -> result.toString()
    }

    private fun List<Case>.run(): List<DynamicTest> = map { case ->
        dynamicTest(case.name) {
            val result = engine.normalize(MediaWorkerTestFixtures.request(case.bytes), case.bytes)
            val rejected = result as? MediaEngineResult.Rejected ?: fail("${case.name} was not rejected: $result")
            assertEquals(case.expected, rejected.reason, case.name)
        }
    }

    private fun pngCorpus(): List<Case> {
        val base = MediaWorkerTestFixtures.image("png")
        val chunks = { Png.chunks(base) }
        val zip = zipBytes()
        val corrupt = MediaNormalizationRejectReason.CORRUPT_CONTAINER
        return listOf(
            Case("bad IDAT CRC", base.copyOf().also { it[it.size - 40] = (it[it.size - 40].toInt() xor 0x55).toByte() }, corrupt),
            Case("missing IEND", Png.assemble(chunks().also { it.removeLast() }), corrupt),
            Case("truncated mid chunk", base.copyOf(base.size / 2), corrupt),
            Case("IHDR with 14 bytes", Png.assemble(chunks().also { it[0] = "IHDR" to (it[0].second + byteArrayOf(0)) }), corrupt),
            Case("IHDR is not the first chunk", Png.assemble(chunks().also { it.add(0, "tEXt" to "a\u0000b".toByteArray()) }), corrupt),
            Case("duplicate IHDR", Png.assemble(chunks().also { it.add(1, it[0]) }), corrupt),
            Case("unknown critical chunk", Png.assemble(chunks().also { it.add(1, "ZZZZ" to byteArrayOf(1)) }), corrupt),
            Case("non-alphabetic chunk type", Png.assemble(chunks().also { it.add(1, "1abc" to byteArrayOf(1)) }), corrupt),
            Case("IDAT resumes after another chunk", Png.assemble(chunks().also { c ->
                val idat = c.indexOfFirst { it.first == "IDAT" }
                c.add(idat + 1, "tEXt" to "a\u0000b".toByteArray())
                c.add(idat + 2, c[idat])
            }), corrupt),
            Case("APNG acTL", Png.assemble(chunks().also { it.add(1, "acTL" to ByteArray(8)) }), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("APNG fcTL", Png.assemble(chunks().also { it.add(1, "fcTL" to ByteArray(26)) }), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("APNG fdAT", Png.assemble(chunks().also { it.add(1, "fdAT" to ByteArray(8)) }), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("metadata over one MiB", Png.assemble(chunks().also {
                it.add(1, "tEXt" to ByteArray(600 * 1024) { 'a'.code.toByte() })
                it.add(2, "tEXt" to ByteArray(600 * 1024) { 'b'.code.toByte() })
            }), MediaNormalizationRejectReason.METADATA_LIMIT_EXCEEDED),
            Case("chunk flood over the segment budget", Png.assemble(chunks().also { c ->
                repeat(1_100) { c.add(1, "tEXt" to "a\u0000b".toByteArray()) }
            }), MediaNormalizationRejectReason.METADATA_LIMIT_EXCEEDED),
            Case("IHDR 2^32-1 square", Png.withHeader(chunks(), 0xffff_ffffL, 0xffff_ffffL), MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("IHDR Int.MAX square", Png.withHeader(chunks(), Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong()), MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("IHDR zero by zero", Png.withHeader(chunks(), 0, 0), MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("IHDR over the pixel budget", Png.withHeader(chunks(), 5_000, 5_000), MediaNormalizationRejectReason.PIXEL_LIMIT_EXCEEDED),
            Case("illegal bit depth for color type", Png.withHeader(chunks(), 320, 320, bitDepth = 4, colorType = 2), corrupt),
            Case("illegal interlace method", Png.assemble(chunks().also { c ->
                c[0] = "IHDR" to c[0].second.copyOf().also { it[12] = 2 }
            }), corrupt),
            Case("PLTE on a grayscale image", Png.assemble(chunks().also { c ->
                c[0] = "IHDR" to c[0].second.copyOf().also { it[9] = 0; it[8] = 8 }
                c.add(1, "PLTE" to ByteArray(3))
            }), corrupt),
            Case("PNG followed by a ZIP central directory", base + zip, MediaNormalizationRejectReason.TRAILING_DATA),
            Case("two PNGs concatenated", base + base, MediaNormalizationRejectReason.TRAILING_DATA),
            Case("garbage IDAT with valid framing", Png.assemble(chunks().also { c ->
                val idat = c.indexOfFirst { it.first == "IDAT" }
                c[idat] = "IDAT" to ByteArray(512) { (it * 31 + 7).toByte() }
                c.removeAll { it.first == "IDAT" && it !== c[idat] }
            }), corrupt),
        )
    }

    private fun jpegCorpus(): List<Case> {
        val base = MediaWorkerTestFixtures.image("jpeg")
        val corrupt = MediaNormalizationRejectReason.CORRUPT_CONTAINER
        val sof = Jpeg.sofOffset(base)
        return listOf(
            Case("SOI only", byteArrayOf(0xff.toByte(), 0xd8.toByte()), corrupt),
            Case("missing EOI", base.copyOf(base.size - 2), corrupt),
            Case("JPEG followed by a ZIP", base + zipBytes(), MediaNormalizationRejectReason.TRAILING_DATA),
            Case("JPEG followed by an HTML payload", base + "<html><script>1</script></html>".toByteArray(), MediaNormalizationRejectReason.TRAILING_DATA),
            Case("segment length overruns the file", Jpeg.insertAfterSoi(base, byteArrayOf(0xff.toByte(), 0xe0.toByte(), 0xff.toByte(), 0xff.toByte(), 0)), corrupt),
            Case("segment length below two", Jpeg.insertAfterSoi(base, byteArrayOf(0xff.toByte(), 0xe0.toByte(), 0, 1)), corrupt),
            Case("MPF multi-picture APP2", Jpeg.insertAfterSoi(base, Jpeg.segment(0xe2, "MPF\u0000".toByteArray() + ByteArray(16))), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("APPn metadata over one MiB", Jpeg.insertAfterSoi(base, ByteArrayOutputStream().also { out ->
                repeat(20) { out.write(Jpeg.segment(0xe1, ByteArray(65_000))) }
            }.toByteArray()), MediaNormalizationRejectReason.METADATA_LIMIT_EXCEEDED),
            Case("segment flood over the budget", Jpeg.insertAfterSoi(base, ByteArrayOutputStream().also { out ->
                repeat(1_100) { out.write(Jpeg.segment(0xfe, byteArrayOf(1))) }
            }.toByteArray()), MediaNormalizationRejectReason.METADATA_LIMIT_EXCEEDED),
            Case("SOF 65535 by 65535", base.copyOf().also { Jpeg.setSofSize(it, sof, 0xffff, 0xffff) }, MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("SOF zero by zero", base.copyOf().also { Jpeg.setSofSize(it, sof, 0, 0) }, MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("SOF over the pixel budget", base.copyOf().also { Jpeg.setSofSize(it, sof, 5_000, 5_000) }, MediaNormalizationRejectReason.PIXEL_LIMIT_EXCEEDED),
            Case("SOF 12-bit precision", base.copyOf().also { it[sof + 4] = 12 }, corrupt),
            Case("SOF lossless (SOF3)", base.copyOf().also { it[sof + 1] = 0xc3.toByte() }, corrupt),
            Case("SOF arithmetic (SOF9)", base.copyOf().also { it[sof + 1] = 0xc9.toByte() }, corrupt),
            Case("duplicate SOF", Jpeg.insertAfterSoi(base, base.copyOfRange(sof, sof + 2 + Jpeg.segmentLength(base, sof))), corrupt),
            Case("restart marker outside a scan", Jpeg.insertAfterSoi(base, byteArrayOf(0xff.toByte(), 0xd0.toByte())), corrupt),
            Case("second SOI inside the stream", Jpeg.insertAfterSoi(base, byteArrayOf(0xff.toByte(), 0xd8.toByte())), corrupt),
            Case("marker without length table entry", Jpeg.insertAfterSoi(base, byteArrayOf(0xff.toByte(), 0xf0.toByte(), 0, 2)), corrupt),
        )
    }

    private fun webpCorpus(): List<Case> {
        val corrupt = MediaNormalizationRejectReason.CORRUPT_CONTAINER
        val vp8l = MediaWorkerTestFixtures.structurallyValidUndecodableWebp()
        return listOf(
            Case("VP8X animation flag", Webp.riff(Webp.chunk("VP8X", Webp.vp8x(flags = 0x02, 320, 320)) + Webp.chunk("VP8L", Webp.vp8lHeader(320, 320))), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("ANMF frame chunk", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(320, 320)) + Webp.chunk("ANMF", ByteArray(16))), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("ANIM parameter chunk", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(320, 320)) + Webp.chunk("ANIM", ByteArray(6))), MediaNormalizationRejectReason.ANIMATED_MEDIA),
            Case("RIFF size smaller than the file", vp8l.copyOf().also { Webp.putLe32(it, 4, (it.size - 8 - 2).toLong()) }, MediaNormalizationRejectReason.TRAILING_DATA),
            Case("RIFF size larger than the file", vp8l.copyOf().also { Webp.putLe32(it, 4, (it.size - 8 + 2).toLong()) }, corrupt),
            Case("RIFF size 2^32-1", vp8l.copyOf().also { Webp.putLe32(it, 4, 0xffff_ffffL) }, corrupt),
            Case("file followed by a ZIP", vp8l + zipBytes(), MediaNormalizationRejectReason.TRAILING_DATA),
            Case("odd chunk with non-zero padding", Webp.riff(
                Webp.chunk("VP8L", Webp.vp8lHeader(320, 320) + byteArrayOf(0), padding = 0x41),
            ), corrupt),
            Case("unknown chunk", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(320, 320)) + Webp.chunk("JUNK", ByteArray(4))), corrupt),
            Case("VP8X reserved flag set", Webp.riff(Webp.chunk("VP8X", Webp.vp8x(flags = 0x01, 320, 320)) + Webp.chunk("VP8L", Webp.vp8lHeader(320, 320))), corrupt),
            Case("VP8X canvas disagrees with the image", Webp.riff(Webp.chunk("VP8X", Webp.vp8x(flags = 0x00, 640, 640)) + Webp.chunk("VP8L", Webp.vp8lHeader(320, 320))), corrupt),
            Case("VP8X declares ICC that never arrives", Webp.riff(Webp.chunk("VP8X", Webp.vp8x(flags = 0x20, 320, 320)) + Webp.chunk("VP8L", Webp.vp8lHeader(320, 320))), corrupt),
            Case("two image chunks", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(320, 320)) + Webp.chunk("VP8L", Webp.vp8lHeader(320, 320))), corrupt),
            Case("VP8L 16383 by 16383", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(16_383, 16_383))), MediaNormalizationRejectReason.INVALID_DIMENSIONS),
            Case("VP8L over the pixel budget", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(5_000, 5_000))), MediaNormalizationRejectReason.PIXEL_LIMIT_EXCEEDED),
            Case("VP8L bad signature byte", Webp.riff(Webp.chunk("VP8L", Webp.vp8lHeader(320, 320).also { it[0] = 0x00 })), corrupt),
            Case("VP8L header too short", Webp.riff(Webp.chunk("VP8L", byteArrayOf(0x2f, 0, 0))), corrupt),
            Case("RIFF header only", "RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray(), corrupt),
        )
    }

    private fun foreignCorpus(): List<Case> {
        val unsupported = MediaNormalizationRejectReason.UNSUPPORTED_FORMAT
        return listOf(
            Case("single byte", byteArrayOf(0x42), unsupported),
            Case("animated GIF89a", "GIF89a".toByteArray() + ByteArray(32), unsupported),
            Case("BMP", "BM".toByteArray() + ByteArray(64), unsupported),
            Case("TIFF little endian", byteArrayOf(0x49, 0x49, 0x2a, 0x00) + ByteArray(64), unsupported),
            Case("SVG with script", "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".toByteArray(), unsupported),
            Case("HTML document", "<!doctype html><script>alert(1)</script>".toByteArray(), unsupported),
            Case("PDF", "%PDF-1.7\n".toByteArray() + ByteArray(32), unsupported),
            Case("ZIP archive", zipBytes(), unsupported),
            Case("ELF binary", byteArrayOf(0x7f, 0x45, 0x4c, 0x46) + ByteArray(64), unsupported),
            Case("RIFF that is not WebP", "RIFF".toByteArray() + ByteArray(4) + "WAVE".toByteArray() + ByteArray(32), unsupported),
            Case("PNG signature cut inside the signature", byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47), unsupported),
            Case("JPEG SOI without a segment", byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x00), MediaNormalizationRejectReason.CORRUPT_CONTAINER),
        )
    }

    private fun zipBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use {
            it.putNextEntry(java.util.zip.ZipEntry("payload.txt"))
            it.write("payload".toByteArray())
            it.closeEntry()
        }
        return out.toByteArray()
    }

    private object Png {
        private val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

        fun chunks(png: ByteArray): MutableList<Pair<String, ByteArray>> {
            val chunks = mutableListOf<Pair<String, ByteArray>>()
            var offset = signature.size
            while (offset < png.size) {
                val length = u32(png, offset).toInt()
                chunks += String(png, offset + 4, 4, Charsets.ISO_8859_1) to png.copyOfRange(offset + 8, offset + 8 + length)
                offset += 12 + length
            }
            return chunks
        }

        fun assemble(chunks: List<Pair<String, ByteArray>>): ByteArray = ByteArrayOutputStream().also { out ->
            out.write(signature)
            chunks.forEach { (type, data) -> out.write(chunk(type, data)) }
        }.toByteArray()

        fun withHeader(
            chunks: MutableList<Pair<String, ByteArray>>,
            width: Long,
            height: Long,
            bitDepth: Int = 8,
            colorType: Int = 2,
        ): ByteArray {
            val ihdr = ByteArray(13)
            putBe32(ihdr, 0, width)
            putBe32(ihdr, 4, height)
            ihdr[8] = bitDepth.toByte()
            ihdr[9] = colorType.toByte()
            chunks[0] = "IHDR" to ihdr
            return assemble(chunks)
        }

        private fun chunk(type: String, data: ByteArray): ByteArray {
            val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
            val crc = CRC32().apply { update(typeBytes); update(data) }.value
            return ByteArray(12 + data.size).also {
                putBe32(it, 0, data.size.toLong())
                typeBytes.copyInto(it, 4)
                data.copyInto(it, 8)
                putBe32(it, 8 + data.size, crc)
            }
        }

        private fun u32(bytes: ByteArray, offset: Int): Long =
            (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (bytes[offset + i].toLong() and 0xff) }

        private fun putBe32(target: ByteArray, offset: Int, value: Long) {
            repeat(4) { target[offset + it] = (value ushr (24 - 8 * it)).toByte() }
        }
    }

    private object Jpeg {
        fun segment(marker: Int, payload: ByteArray): ByteArray {
            val length = payload.size + 2
            return byteArrayOf(0xff.toByte(), marker.toByte(), (length ushr 8).toByte(), length.toByte()) + payload
        }

        fun insertAfterSoi(jpeg: ByteArray, insertion: ByteArray): ByteArray =
            jpeg.copyOfRange(0, 2) + insertion + jpeg.copyOfRange(2, jpeg.size)

        fun sofOffset(jpeg: ByteArray): Int = (0 until jpeg.size - 10).first {
            jpeg[it] == 0xff.toByte() && jpeg[it + 1] == 0xc0.toByte()
        }

        fun segmentLength(jpeg: ByteArray, marker: Int): Int =
            ((jpeg[marker + 2].toInt() and 0xff) shl 8) or (jpeg[marker + 3].toInt() and 0xff)

        fun setSofSize(jpeg: ByteArray, sof: Int, width: Int, height: Int) {
            jpeg[sof + 5] = (height ushr 8).toByte(); jpeg[sof + 6] = height.toByte()
            jpeg[sof + 7] = (width ushr 8).toByte(); jpeg[sof + 8] = width.toByte()
        }
    }

    private object Webp {
        fun chunk(type: String, payload: ByteArray, padding: Int = 0): ByteArray {
            val padded = if (payload.size % 2 == 1) payload + byteArrayOf(padding.toByte()) else payload
            return ByteArray(8 + padded.size).also {
                type.toByteArray(Charsets.US_ASCII).copyInto(it, 0)
                putLe32(it, 4, payload.size.toLong())
                padded.copyInto(it, 8)
            }
        }

        fun riff(chunks: ByteArray): ByteArray = ByteArray(12 + chunks.size).also {
            "RIFF".toByteArray().copyInto(it, 0)
            putLe32(it, 4, (4 + chunks.size).toLong())
            "WEBP".toByteArray().copyInto(it, 8)
            chunks.copyInto(it, 12)
        }

        fun vp8x(flags: Int, width: Int, height: Int): ByteArray = ByteArray(10).also {
            it[0] = flags.toByte()
            putLe24(it, 4, width - 1)
            putLe24(it, 7, height - 1)
        }

        fun vp8lHeader(width: Int, height: Int): ByteArray {
            val bits = (width - 1).toLong() or ((height - 1).toLong() shl 14)
            return ByteArray(5).also {
                it[0] = 0x2f
                putLe32(it, 1, bits)
            }
        }

        fun putLe32(target: ByteArray, offset: Int, value: Long) {
            repeat(4) { target[offset + it] = (value ushr (8 * it)).toByte() }
        }

        private fun putLe24(target: ByteArray, offset: Int, value: Int) {
            repeat(3) { target[offset + it] = (value ushr (8 * it)).toByte() }
        }
    }

    private companion object {
        const val MUTATIONS_PER_GOLDEN = 120
    }
}
