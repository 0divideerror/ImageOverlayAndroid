package io.github.zerodivideerror.imageoverlay

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tests Android's actual strict JSON reader without contacting the distribution server. */
@RunWith(AndroidJUnit4::class)
class UpdateMetadataTest {
    private val valid =
        """{"versionName":"1.7.0","versionCode":13301,"apkUrl":"ImageOverlay-1.7.0.apk","sha256":"${"a".repeat(
            64,
        )}","releaseNotes":{"ja":"更新","en":"Update"}}"""

    /** Accept the relative APK filename and real distribution metadata structure. */
    @Test
    fun acceptsPublishedSchema() {
        val release = UpdateMetadata.parse(UpdateChannel.STABLE, valid)
        assertEquals(13301L, release.code)
        assertEquals("Update", release.english)
        assertEquals(UpdatePolicy.SITE + "ImageOverlay-1.7.0.apk", release.apkUrl)
    }

    /** Reject coercion, duplicate fields, unexpected fields, broken syntax and oversized inputs. */
    @Test
    fun rejectsInvalidMetadata() {
        listOf(
            valid.replace("13301", "\"13301\""),
            valid.replace("13301", "13301.0"),
            valid.replace("13301", "1e4"),
            valid.replace("\"versionCode\"", "\"versionName\":\"1.8.0\",\"versionCode\""),
            valid.replace("\"versionCode\"", "\"unknown\""),
            valid.replace("\"Update\"", "true"),
            valid.replace("\"en\"", "\"ja\""),
            valid.replace('"', '\''),
            valid + "{}",
            valid + " ".repeat(UpdatePolicy.MAX_METADATA_BYTES),
        ).forEach { invalid ->
            assertTrue(runCatching { UpdateMetadata.parse(UpdateChannel.STABLE, invalid) }.isFailure)
        }
    }
}
