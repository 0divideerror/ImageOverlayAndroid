package io.github.zerodivideerror.imageoverlay

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream

/** Reject an unsupported, inconsistent, or over-budget input without exposing its contents. */
internal class ImageRejectedException : IOException("Image rejected by input policy")

internal enum class ImageFormat {
    PNG,
    JPEG,
    WEBP,
    GIF,
    BMP,
    HEIF,
    AVIF,
    ;

    /** Check the decoder's actual format, not a provider's declared MIME type or file extension. */
    fun accepts(mime: String?): Boolean =
        when (this) {
            PNG -> mime == "image/png"
            JPEG -> mime == "image/jpeg"
            WEBP -> mime == "image/webp"
            GIF -> mime == "image/gif"
            BMP -> mime == "image/bmp" || mime == "image/x-ms-bmp"
            HEIF -> mime == "image/heif" || mime == "image/heic" || mime == "image/heif-sequence" || mime == "image/heic-sequence"
            AVIF -> mime == "image/avif" || mime == "image/avif-sequence"
        }
}

/** Limits apply to encoded bytes, source dimensions, and decoded output independently. */
internal object ImageInputPolicy {
    const val MAX_BYTES = 64L * 1024 * 1024
    const val MAX_SIDE = 65_536
    const val MAX_PIXELS = 100_000_000L
    const val MAX_DECODED_SIDE = 2048
    private const val HEADER_BYTES = 64

    /** Compare a short ASCII signature without allocating strings from untrusted bytes. */
    private fun matches(
        data: ByteArray,
        offset: Int,
        value: String,
    ): Boolean =
        offset >= 0 && offset <= data.size - value.length &&
            value.indices.all { (data[offset + it].toInt() and 255) == value[it].code }

    /** Recognize a limited set of raster containers from actual bytes; this is not full parsing. */
    fun identify(data: ByteArray): ImageFormat {
        if (data.size >= 8 && (data[0].toInt() and 255) == 137 && matches(data, 1, "PNG\r\n\u001a\n")) return ImageFormat.PNG
        if (data.size >= 3 && (data[0].toInt() and 255) == 255 && (data[1].toInt() and 255) == 216 &&
            (data[2].toInt() and 255) == 255
        ) {
            return ImageFormat.JPEG
        }
        if (matches(data, 0, "RIFF") && matches(data, 8, "WEBP")) return ImageFormat.WEBP
        if (matches(data, 0, "GIF87a") || matches(data, 0, "GIF89a")) return ImageFormat.GIF
        if (data.size >= 14 && matches(data, 0, "BM")) return ImageFormat.BMP
        if (data.size >= 16 && matches(data, 4, "ftyp")) {
            // Only read brands within the declared ftyp box and the bounded prefix.
            val box = (0..3).fold(0L) { n, i -> (n shl 8) or (data[i].toLong() and 255) }
            if (box >= 16) {
                val brands = listOf(8) + (16 until minOf(box, data.size.toLong()).toInt() - 3 step 4).toList()
                if (brands.any { matches(data, it, "avif") || matches(data, it, "avis") }) return ImageFormat.AVIF
                if (brands.any { i -> listOf("heic", "heix", "hevc", "hevx", "mif1", "msf1").any { matches(data, i, it) } }) {
                    return ImageFormat.HEIF
                }
            }
        }
        throw ImageRejectedException()
    }

    /** Reject invalid or excessive decoded source dimensions using overflow-safe arithmetic. */
    fun checkDimensions(
        width: Int,
        height: Int,
    ) {
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || width.toLong() * height > MAX_PIXELS) {
            throw ImageRejectedException()
        }
    }

    /** Validate a known descriptor length; a negative length means the provider cannot report it. */
    fun checkLength(length: Long) {
        if (length == 0L || length > MAX_BYTES) throw ImageRejectedException()
    }

    /** Copy at most the budget to a private destination; inspect a bounded prefix before writing. */
    fun copy(
        input: InputStream,
        output: OutputStream,
        limit: Long = MAX_BYTES,
    ): ImageFormat {
        require(limit > 0)
        val header = ByteArray(minOf(HEADER_BYTES.toLong(), limit).toInt())
        var count = 0
        while (count < header.size) {
            checkInterrupted()
            val n = input.read(header, count, header.size - count)
            if (n < 0) break
            if (n == 0) throw ImageRejectedException()
            count += n
        }
        val format = identify(header.copyOf(count))
        output.write(header, 0, count)
        var total = count.toLong()
        val buffer = ByteArray(32 * 1024)
        while (true) {
            checkInterrupted()
            // Read at most one byte beyond the budget, without writing it.
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
            if (n < 0) return format
            if (n == 0 || n > limit - total) throw ImageRejectedException()
            output.write(buffer, 0, n)
            total += n
        }
    }

    /** Cooperate with superseded background requests between reads. */
    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Image read cancelled")
    }
}
