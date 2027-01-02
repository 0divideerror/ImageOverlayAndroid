package io.github.zerodivideerror.imageoverlay

import android.util.JsonReader
import android.util.JsonToken
import java.io.IOException
import java.io.StringReader
import java.net.URL // nosemgrep: imageoverlay-web-or-network-api
import javax.net.ssl.HttpsURLConnection // nosemgrep: imageoverlay-web-or-network-api

/** Fetches only fixed public HTTPS metadata; never attaches application or image data. */
internal object UpdateMetadata {
    /** Read each enabled channel and fail the check rather than report a misleading partial result. */
    fun fetch(preview: Boolean): List<UpdateRelease> =
        UpdatePolicy.channels(preview).map { channel ->
            check(!Thread.currentThread().isInterrupted)
            val connection = URL(UpdatePolicy.SITE + channel.filename).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode != 200 || connection.contentLength > UpdatePolicy.MAX_METADATA_BYTES) {
                    throw IOException("Metadata unavailable")
                }
                val deadline = System.nanoTime() + 10_000_000_000L
                val bytes =
                    connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            if (Thread.currentThread().isInterrupted ||
                                System.nanoTime() > deadline
                            ) {
                                throw IOException("Check cancelled or timed out")
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > UpdatePolicy.MAX_METADATA_BYTES) throw IOException("Metadata too large")
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                val text =
                    Charsets.UTF_8
                        .newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(bytes))
                        .toString()
                parse(channel, text)
            } finally {
                connection.disconnect()
            }
        }

    /** Parse the exact JSON schema using strict tokens; reject duplicate, missing and unexpected fields. */
    fun parse(
        channel: UpdateChannel,
        text: String,
    ): UpdateRelease {
        require(text.toByteArray(Charsets.UTF_8).size <= UpdatePolicy.MAX_METADATA_BYTES)
        return JsonReader(StringReader(text)).use { reader ->
            reader.isLenient = false
            val fields = mutableMapOf<String, String>()
            val notes = mutableMapOf<String, String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                require(key !in fields)
                fields[key] =
                    when (key) {
                        "versionCode" -> {
                            require(reader.peek() == JsonToken.NUMBER)
                            reader.nextString().also { require(it.matches(Regex("[1-9][0-9]{0,9}"))) }
                        }

                        "versionName", "apkUrl", "sha256" -> {
                            readString(reader)
                        }

                        "releaseNotes" -> {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val language = reader.nextName()
                                require(language in setOf("ja", "en") && language !in notes)
                                notes[language] = readString(reader)
                            }
                            reader.endObject()
                            ""
                        }

                        else -> {
                            throw IllegalArgumentException("Unexpected field")
                        }
                    }
            }
            reader.endObject()
            require(reader.peek() == JsonToken.END_DOCUMENT)
            UpdatePolicy.validate(
                channel,
                fields.getValue("versionCode").toLong(),
                fields.getValue("versionName"),
                fields.getValue("apkUrl"),
                fields.getValue("sha256"),
                notes.getValue("ja"),
                notes.getValue("en"),
            )
        }
    }

    /** Refuse JSON coercion from numeric or boolean values to strings. */
    private fun readString(reader: JsonReader): String {
        require(reader.peek() == JsonToken.STRING)
        return reader.nextString()
    }
}
