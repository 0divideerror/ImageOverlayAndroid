package io.github.zerodivideerror.imageoverlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    /** Build validated metadata without Android or network dependencies. */
    private fun release(
        channel: UpdateChannel,
        code: Long,
    ) = UpdatePolicy.validate(
        channel,
        code,
        if (channel == UpdateChannel.STABLE) "1.7.0" else "1.7.0-preview",
        "ImageOverlay-1.7.0.apk",
        "a".repeat(64),
        "更新",
        "Update",
    )

    /** Disabling preview excludes its endpoint and any preview candidate. */
    @Test
    fun `preview disabled requests only stable and ignores preview releases`() {
        val stable = release(UpdateChannel.STABLE, 20)
        val preview = release(UpdateChannel.PREVIEW, 30)
        assertEquals(listOf(UpdateChannel.STABLE), UpdatePolicy.channels(false))
        assertEquals(stable, UpdatePolicy.newest(10, false, listOf(stable, preview)))
    }

    /** Enabling preview selects the newest code, not a lexicographic version name. */
    @Test
    fun `preview enabled selects the highest newer version code`() {
        val stable = release(UpdateChannel.STABLE, 20)
        val preview = release(UpdateChannel.PREVIEW, 30)
        assertEquals(listOf(UpdateChannel.STABLE, UpdateChannel.PREVIEW), UpdatePolicy.channels(true))
        assertEquals(preview, UpdatePolicy.newest(10, true, listOf(stable, preview)))
        assertEquals(stable, UpdatePolicy.newest(10, true, listOf(stable, release(UpdateChannel.PREVIEW, 19))))
        assertEquals(stable, UpdatePolicy.newest(10, true, listOf(stable, release(UpdateChannel.PREVIEW, 20))))
    }

    /** A preview user who opts out is not offered an older or equal stable build. */
    @Test
    fun `installed version is never downgraded or offered again`() {
        assertNull(UpdatePolicy.newest(20, false, listOf(release(UpdateChannel.STABLE, 19))))
        assertNull(UpdatePolicy.newest(20, true, listOf(release(UpdateChannel.PREVIEW, 20))))
        assertEquals(release(UpdateChannel.STABLE, 21), UpdatePolicy.newest(20, false, listOf(release(UpdateChannel.STABLE, 21))))
    }

    /** Automatic checks require opt-in and at least a full day between attempts. */
    @Test
    fun `automatic scheduling respects opt in and time boundaries`() {
        val interval = UpdatePolicy.INTERVAL_MS
        assertFalse(UpdatePolicy.due(false, null, 0))
        assertTrue(UpdatePolicy.due(true, null, 0))
        assertFalse(UpdatePolicy.due(true, 10, 10 + interval - 1))
        assertTrue(UpdatePolicy.due(true, 10, 10 + interval))
        assertFalse(UpdatePolicy.due(true, 10, 9))
    }

    /** Reject all paths except a local, unambiguous APK name. */
    @Test
    fun `metadata cannot redirect the user to another host or path`() {
        listOf(
            "https://example.com/ImageOverlay-1.apk",
            "//example.com/ImageOverlay-1.apk",
            "../ImageOverlay-1.apk",
            "ImageOverlay-../1.apk",
            "ImageOverlay-1.apk?x=1",
            "ImageOverlay-%2f.apk",
            "ImageOverlay-1.apk#x",
        ).forEach { apk ->
            assertTrue(
                runCatching { UpdatePolicy.validate(UpdateChannel.STABLE, 1, "1.7.0", apk, "a".repeat(64), "更新", "Update") }.isFailure,
            )
        }
        assertEquals(UpdatePolicy.SITE + "ImageOverlay-1.7.0.apk", release(UpdateChannel.STABLE, 1).apkUrl)
    }

    /** Reject malformed metadata regardless of endpoint trust. */
    @Test
    fun `metadata validates code hash version channel and notes`() {
        fun valid(
            code: Long = 1,
            version: String = "1.7.0",
            hash: String = "a".repeat(64),
            note: String = "Update",
        ) = runCatching { UpdatePolicy.validate(UpdateChannel.STABLE, code, version, "ImageOverlay-1.apk", hash, "更新", note) }.isSuccess
        assertTrue(valid())
        assertTrue(valid(code = 2100000000))
        assertFalse(valid(code = 0))
        assertFalse(valid(code = 2100000001))
        assertFalse(valid(version = "1.7.0-preview"))
        assertFalse(valid(hash = "invalid"))
        assertFalse(valid(note = " "))
        assertFalse(valid(note = "a".repeat(16001)))
    }

    /** Both language links stay under the same fixed public site. */
    @Test
    fun `official website follows the app language`() {
        assertEquals(UpdatePolicy.SITE, UpdatePolicy.website(false))
        assertEquals(UpdatePolicy.SITE + "en/", UpdatePolicy.website(true))
    }
}
