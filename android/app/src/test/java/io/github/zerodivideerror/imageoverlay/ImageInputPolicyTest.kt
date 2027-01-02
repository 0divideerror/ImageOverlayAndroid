package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

class ImageInputPolicyTest {
    private val png = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

    /** Accept only recognized raster signatures, regardless of names or provider metadata. */
    @Test
    fun `only known raster signatures pass the initial format check`() {
        assertEquals(ImageFormat.PNG, ImageInputPolicy.identify(png))
        assertEquals(ImageFormat.JPEG, ImageInputPolicy.identify(byteArrayOf(-1, -40, -1)))
        assertEquals(ImageFormat.GIF, ImageInputPolicy.identify("GIF89a".toByteArray()))
        assertEquals(ImageFormat.GIF, ImageInputPolicy.identify("GIF87a".toByteArray()))
        assertEquals(ImageFormat.WEBP, ImageInputPolicy.identify("RIFF0000WEBP".toByteArray()))
        assertEquals(ImageFormat.BMP, ImageInputPolicy.identify("BM000000000000".toByteArray()))
        val avif = byteArrayOf(0, 0, 0, 16) + "ftypavif0000".toByteArray()
        val heic = byteArrayOf(0, 0, 0, 16) + "ftypheic0000".toByteArray()
        assertEquals(ImageFormat.AVIF, ImageInputPolicy.identify(avif))
        assertEquals(ImageFormat.HEIF, ImageInputPolicy.identify(heic))
        val compatible = byteArrayOf(0, 0, 0, 20) + "ftypmif10000avif".toByteArray()
        assertEquals(ImageFormat.AVIF, ImageInputPolicy.identify(compatible))
    }

    /** Reject empty, truncated signatures, document formats, scripts and non-image media. */
    @Test
    fun `misnamed and truncated nonimages are rejected before native decoding`() {
        val invalid =
            listOf(
                byteArrayOf(),
                png.copyOf(7),
                "<!DOCTYPE html>".toByteArray(),
                "%PDF-1.7".toByteArray(),
                "<svg/>".toByteArray(),
                "PK\u0003\u0004".toByteArray(),
                "GIF89".toByteArray(),
                "RIFF".toByteArray(),
                byteArrayOf(0, 0, 0, 16) + "ftypmp420000".toByteArray(),
                byteArrayOf(0, 0, 0, 16) + "ftypmp420000avif".toByteArray(),
            )
        invalid.forEach {
            val output = ByteArrayOutputStream()
            assertThrows(ImageRejectedException::class.java) {
                ImageInputPolicy.copy(ByteArrayInputStream(it), output)
            }
            assertEquals(0, output.size())
        }
    }

    /** Limit actual stream bytes independently of provider size claims. */
    @Test
    fun `a stream at the budget is accepted and excess bytes never get written`() {
        val exact = png + ByteArray(56)
        val output = ByteArrayOutputStream()
        assertEquals(ImageFormat.PNG, ImageInputPolicy.copy(ByteArrayInputStream(exact), output, 64))
        assertArrayEquals(exact, output.toByteArray())
        val oversized = ByteArrayOutputStream()
        assertThrows(ImageRejectedException::class.java) {
            ImageInputPolicy.copy(ByteArrayInputStream(exact + byteArrayOf(1)), oversized, 64)
        }
        assertEquals(64, oversized.size())
        // Exercise a stream whose size is unknown and whose read always supplies more bytes.
        val infinite =
            object : InputStream() {
                var first = true

                override fun read(): Int = 0

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    b.fill(0, off, off + len)
                    if (first) {
                        png.copyInto(b, off)
                        first = false
                    }
                    return len
                }
            }
        assertThrows(ImageRejectedException::class.java) { ImageInputPolicy.copy(infinite, ByteArrayOutputStream(), 128) }
    }

    /** Check declared lengths and preserve support for sources with unknown declared sizes. */
    @Test
    fun `known empty and huge descriptors are rejected but unknown sizes are streamed`() {
        ImageInputPolicy.checkLength(-1L)
        ImageInputPolicy.checkLength(ImageInputPolicy.MAX_BYTES)
        for (length in listOf(0L, ImageInputPolicy.MAX_BYTES + 1, Long.MAX_VALUE)) {
            assertThrows(ImageRejectedException::class.java) { ImageInputPolicy.checkLength(length) }
        }
    }

    /** Keep tall receipts supported while rejecting invalid or decompression-bomb dimensions. */
    @Test
    fun `source dimensions are bounded before pixel allocation without overflow`() {
        ImageInputPolicy.checkDimensions(1080, 60_000)
        ImageInputPolicy.checkDimensions(10_000, 10_000)
        for ((w, h) in listOf(
            0 to 1,
            1 to -1,
            65_537 to 1,
            1 to 65_537,
            10_001 to 10_000,
            Int.MAX_VALUE to Int.MAX_VALUE,
        )) {
            assertThrows(ImageRejectedException::class.java) { ImageInputPolicy.checkDimensions(w, h) }
        }
    }

    /** Validate the decoder's reported type against the prechecked container signature. */
    @Test
    fun `decoder MIME must match the recognized input format`() {
        assertTrue(ImageFormat.PNG.accepts("image/png"))
        assertFalse(ImageFormat.PNG.accepts("image/jpeg"))
        assertFalse(ImageFormat.PNG.accepts(null))
        assertTrue(ImageFormat.JPEG.accepts("image/jpeg"))
        assertTrue(ImageFormat.WEBP.accepts("image/webp"))
        assertTrue(ImageFormat.BMP.accepts("image/x-ms-bmp"))
        assertTrue(ImageFormat.HEIF.accepts("image/heic"))
        assertTrue(ImageFormat.AVIF.accepts("image/avif"))
    }
}
