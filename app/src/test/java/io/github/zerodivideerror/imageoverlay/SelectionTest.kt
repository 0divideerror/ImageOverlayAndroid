package io.github.zerodivideerror.imageoverlay

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class SelectionTest {
    private class Preferences {
        val values = mutableMapOf<String, Any?>()
        var writes = 0
        var failNextCommit = false

        /** Create a preference-interface proxy backed by the supplied invocation handler. */
        @Suppress("UNCHECKED_CAST")
        fun <T> proxy(
            type: Class<T>,
            handler: (String, Array<out Any?>) -> Any?,
        ): T =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                handler(method.name, args ?: emptyArray())
            } as T

        val prefs: SharedPreferences =
            proxy(SharedPreferences::class.java) { name, args ->
                when (name) {
                    "getString", "getInt", "getLong", "getFloat", "getBoolean" -> values[args[0]] ?: args[1]
                    "contains" -> values.containsKey(args[0])
                    "getAll" -> values.toMap()
                    "edit" -> editor()
                    else -> error("Unexpected preference call: $name")
                }
            }

        /** Create a fake editor with buffered writes and a configurable commit failure. */
        fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            lateinit var result: SharedPreferences.Editor
            result =
                proxy(SharedPreferences.Editor::class.java) { name, args ->
                    when (name) {
                        "putString", "putInt", "putLong", "putFloat", "putBoolean" -> {
                            changes[args[0] as String] = args[1]
                            result
                        }

                        "remove" -> {
                            changes[args[0] as String] = null
                            result
                        }

                        "apply", "commit" -> {
                            writes++
                            for ((k, v) in changes) if (v == null) values.remove(k) else values[k] = v
                            if (name == "apply") null else (!failNextCommit).also { failNextCommit = false }
                        }

                        else -> {
                            error("Unexpected editor call: $name")
                        }
                    }
                }
            return result
        }
    }

    /** Verify that clearing the image preserves display preferences. */
    @Test
    fun `clearing the image preserves display preferences`() {
        val released = mutableListOf<String>()
        val state = OverlayState(Preferences().prefs) { released.add(it) }
        state.selectImage("content://image/1")
        state.crop = Crop(.2f, .1f, .1f, .1f)
        state.geometry = Geometry(10, 20, 100, 200)
        state.opacity = .4f
        state.passThrough = true
        assertTrue(state.clearSelection())
        assertNull(state.selection)
        assertEquals(Crop(), state.crop)
        assertNull(state.geometry)
        assertEquals(.4f, state.opacity, .001f)
        assertTrue(state.passThrough)
        assertEquals(listOf("content://image/1"), released)
        assertFalse(state.clearSelection())
    }

    /** Verify that a stale callback cannot clear a new selection of the same URI. */
    @Test
    fun `a stale callback cannot clear a new selection of the same URI`() {
        val released = mutableListOf<String>()
        val state = OverlayState(Preferences().prefs) { released.add(it) }
        state.selectImage("content://image/1")
        val old = state.selection
        state.selectImage("content://image/1")
        assertNotEquals(old, state.selection)
        assertFalse(state.clearSelection(old))
        assertTrue(released.isEmpty())
        state.selectImage("content://image/2")
        assertEquals(listOf("content://image/1"), released)
        assertFalse(state.clearSelection(old))
        assertEquals("content://image/2", state.uri)
    }

    /** Verify that permission revocation failure does not restore a cleared selection. */
    @Test
    fun `permission revocation failure does not restore a cleared selection`() {
        val state = OverlayState(Preferences().prefs) { throw SecurityException("revoked") }
        state.selectImage("content://image/1")
        assertTrue(state.clearSelection())
        assertNull(state.uri)
    }

    /** Verify that replacing the source resets window geometry and crop. */
    @Test
    fun `replacing the source resets window geometry and crop`() {
        val state = OverlayState(Preferences().prefs) {}
        state.selectImage("content://image/1")
        state.geometry = Geometry(1, 2, 100, 200)
        state.crop = Crop(.1f, .2f, .1f, .2f)
        state.selectImage("content://image/2")
        assertEquals(Crop(), state.crop)
        assertNull(state.geometry)
    }

    /** Verify that decode dimensions are bounded for very large and narrow images. */
    @Test
    fun `decode dimensions are bounded for very large and narrow images`() {
        assertEquals(PixelSize(2048, 1024), decodeSize(8000, 4000, 2048))
        assertEquals(PixelSize(1, 2048), decodeSize(1, 8000, 2048))
        assertEquals(PixelSize(100, 50), decodeSize(100, 50, 1024))
    }

    /** Verify that decode size rejects a zero dimension. */
    @Test(expected = IllegalArgumentException::class)
    fun `decode size rejects a zero dimension`() {
        decodeSize(0, 100, 1024)
    }

    /** Verify that extreme image aspect ratios cannot allocate an enormous overlay window. */
    @Test
    fun `extreme image aspect ratios cannot allocate an enormous overlay window`() {
        val tall = fitOverlaySize(500f, 1f / 3072f, 1080, 2400, 90, 36)
        assertEquals(PixelSize(90, 4800), tall)
        val wide = fitOverlaySize(5000f, 3072f, 1080, 2400, 90, 36)
        assertEquals(PixelSize(2160, 36), wide)
        assertEquals(PixelSize(360, 180), fitOverlaySize(360f, 2f, 1080, 2400, 90, 36))
    }

    /** Verify that overlay size rejects a zero aspect ratio. */
    @Test(expected = IllegalArgumentException::class)
    fun `overlay size rejects a zero aspect ratio`() {
        fitOverlaySize(300f, 0f, 1080, 2400, 90, 36)
    }

    /** Verify that display preferences supply defaults and clamp invalid settings. */
    @Test
    fun `display preferences supply defaults and clamp invalid settings`() {
        val state = OverlayState(Preferences().prefs) {}
        assertEquals(1f, state.opacity, .001f)
        assertFalse(state.passThrough)
        assertNull(state.geometry)
        state.opacity = -10f
        assertEquals(.1f, state.opacity, .001f)
        state.opacity = 10f
        assertEquals(1f, state.opacity, .001f)
        state.geometry = Geometry(1, 2, 300, 400)
        assertEquals(Geometry(1, 2, 300, 400), state.geometry)
        state.geometry = null
        assertNull(state.geometry)
        state.selectImage("content://image/1")
        assertEquals(1L, state.selection!!.revision)
        state.clearSelection()
        state.selectImage("content://image/1")
        assertEquals(2L, state.selection!!.revision)
    }

    /** Verify that source replacement succeeds even if old read permission is already revoked. */
    @Test
    fun `source replacement succeeds even if old read permission is already revoked`() {
        val state = OverlayState(Preferences().prefs) { throw SecurityException("already revoked") }
        state.selectImage("content://image/1")
        state.selectImage("content://image/2")
        assertEquals("content://image/2", state.uri)
    }

    /** Verify that decode size rejects invalid width height and maximum side. */
    @Test
    fun `decode size rejects invalid width height and maximum side`() {
        for (size in listOf(Triple(0, 100, 1024), Triple(100, 0, 1024), Triple(100, 100, 0))) {
            assertThrows(IllegalArgumentException::class.java) { decodeSize(size.first, size.second, size.third) }
        }
    }

    /** Verify that overlay fitting rejects invalid dimensions and nonfinite inputs. */
    @Test
    fun `overlay fitting rejects invalid dimensions and nonfinite inputs`() {
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { fitOverlaySize(value, 1f, 1080, 2400, 90, 36) }
            assertThrows(IllegalArgumentException::class.java) { fitOverlaySize(400f, value, 1080, 2400, 90, 36) }
        }
        assertThrows(IllegalArgumentException::class.java) { fitOverlaySize(400f, 1f, 0, 2400, 90, 36) }
        assertThrows(IllegalArgumentException::class.java) { fitOverlaySize(400f, 1f, 1080, 0, 90, 36) }
        assertEquals(PixelSize(90, 36), fitOverlaySize(1f, 2.5f, 1080, 2400, 90, 36))
    }

    /** Verify that page settings persist and reset on image replacement. */
    @Test
    fun `page settings persist and reset on image replacement`() {
        val prefs = Preferences()
        val state = OverlayState(prefs.prefs) {}
        state.selectImage("content://image/1")
        val layout =
            PageLayout
                .even(3)
                .moveCut(0, .2f)
                .withIndex(2)
                .withOverlap(25)
        state.pages = layout
        assertEquals(layout, OverlayState(prefs.prefs) {}.pages)
        state.selectImage("content://image/1")
        assertEquals(PageLayout.even(1), state.pages)
        state.pages = layout
        state.clearSelection()
        assertEquals(PageLayout.even(1), state.pages)
    }

    /** Verify that loading a named set restores image crop pages and overlap. */
    @Test
    fun `loading a named set restores image crop pages and overlap`() {
        val storage = Preferences()
        val state = OverlayState(storage.prefs) {}
        assertFalse(state.saveSet("missing"))
        state.selectImage("content://image/1")
        val crop = Crop(.2f, .1f, .15f, .05f)
        val pages =
            PageLayout
                .even(3)
                .moveCut(0, .2f)
                .withIndex(2)
                .withOverlap(30)
        state.crop = crop
        state.pages = pages
        assertFalse(state.saveSet("   "))
        assertFalse(state.saveSet("x".repeat(81)))
        assertTrue(state.saveSet("  周回 | 1 😀  ", 1234))
        val reopened = OverlayState(storage.prefs) {}
        assertEquals(listOf(SavedSet("周回 | 1 😀", "content://image/1", crop, pages, 1234)), reopened.savedSets)
        reopened.selectImage("content://image/2")
        reopened.opacity = .5f
        val previous = reopened.selection
        assertFalse(reopened.restoreSet("unknown"))
        assertTrue(reopened.restoreSet("周回 | 1 😀"))
        assertEquals("content://image/1", reopened.uri)
        assertEquals(crop, reopened.crop)
        assertEquals(pages, reopened.pages)
        assertEquals(.5f, reopened.opacity, .001f)
        assertNotEquals(previous, reopened.selection)
    }

    /** Verify that shared URI permission survives until the last reference is removed. */
    @Test
    fun `shared URI permission survives until the last reference is removed`() {
        val released = mutableListOf<String>()
        val state = OverlayState(Preferences().prefs) { released.add(it) }
        state.selectImage("content://image/1")
        assertTrue(state.saveSet("one"))
        assertTrue(state.saveSet("two"))
        assertTrue(state.clearSelection())
        assertTrue(released.isEmpty())
        assertTrue(state.deleteSet("one"))
        assertTrue(released.isEmpty())
        assertTrue(state.restoreSet("two"))
        assertTrue(state.deleteSet("two"))
        assertTrue(released.isEmpty())
        assertFalse(state.deleteSet("two"))
        assertTrue(state.clearSelection())
        assertEquals(listOf("content://image/1"), released)
    }

    /** Verify that overwriting a set releases only an unreferenced source URI. */
    @Test
    fun `overwriting a set releases only an unreferenced source URI`() {
        val released = mutableListOf<String>()
        val state = OverlayState(Preferences().prefs) { released.add(it) }
        state.selectImage("content://image/1")
        state.saveSet("set")
        state.selectImage("content://image/2")
        assertTrue(released.isEmpty())
        state.saveSet("set")
        assertEquals(listOf("content://image/1"), released)
        assertEquals("content://image/2", state.savedSets.single().uri)
        state.selectImage("content://image/3")
        assertEquals(1, released.size)
        state.deleteSet("set")
        assertEquals(listOf("content://image/1", "content://image/2"), released)
    }

    /** Verify that malformed saved set records do not corrupt valid records. */
    @Test
    fun `malformed saved set records do not corrupt valid records`() {
        val set = SavedSet("名前|\n2", "content://image/a|b", Crop(), PageLayout.even(2).withOverlap(50))
        val valid = SavedSetCodec.encode(listOf(set))
        val broken = listOf("wrong", "v1|!|!", valid.replace("v2|", "v3|"), valid.replace("|0.0|", "|NaN|"))
        assertEquals(listOf(set), SavedSetCodec.decode((broken + valid + valid).joinToString("\n")))
        assertTrue(SavedSetCodec.decode("").isEmpty())
    }

    /** Verify that renaming preserves timestamp and URI and rejects duplicate names. */
    @Test
    fun `renaming preserves timestamp and URI and rejects duplicate names`() {
        val released = mutableListOf<String>()
        val state = OverlayState(Preferences().prefs) { released.add(it) }
        state.selectImage("content://image/1")
        state.saveSet("First", 100)
        state.saveSet("Other", 200)
        assertFalse(state.renameSet("missing", "renamed"))
        assertFalse(state.renameSet("First", "Other"))
        assertFalse(state.renameSet("First", " "))
        assertFalse(state.renameSet("First", "x".repeat(81)))
        assertTrue(state.renameSet("First", "First"))
        assertTrue(state.renameSet("First", " Renamed "))
        val set = state.savedSets.first { it.name == "Renamed" }
        assertEquals(100L, set.savedAtMillis)
        assertEquals("content://image/1", set.uri)
        assertTrue(released.isEmpty())
        assertFalse(state.savedSets.any { it.name == "First" })
    }

    /** Verify that updating replaces edits and timestamp only for an existing name. */
    @Test
    fun `updating replaces edits and timestamp only for an existing name`() {
        val state = OverlayState(Preferences().prefs) {}
        assertFalse(state.updateSet("unknown", 100))
        state.selectImage("content://image/1")
        state.saveSet("set", 100)
        state.pages = PageLayout.even(4).withOverlap(20)
        state.crop = Crop(.1f, .2f)
        assertTrue(state.updateSet("set", 200))
        assertEquals(SavedSet("set", "content://image/1", state.crop, state.pages, 200), state.savedSets.single())
        assertFalse(state.updateSet("unknown", 300))
        state.clearSelection()
        assertFalse(state.updateSet("set", 400))
        assertEquals(200L, state.savedSets.single().savedAtMillis)
    }

    /** Verify that legacy records retain an unknown date and remain readable after renaming. */
    @Test
    fun `legacy records retain an unknown date and remain readable after renaming`() {
        val old = SavedSet("旧セット", "content://image/1", Crop(), PageLayout.even(2))
        val modern = SavedSetCodec.encode(listOf(old.copy(savedAtMillis = 100)))
        val legacy = modern.substringBeforeLast('|').replaceFirst("v2|", "v1|")
        val prefs = Preferences().apply { values["savedSets"] = legacy }
        val state = OverlayState(prefs.prefs) {}
        assertEquals(old, state.savedSets.single())
        assertTrue(state.renameSet("旧セット", "新セット"))
        assertEquals(old.copy(name = "新セット"), state.savedSets.single())
        assertTrue(state.restoreSet("新セット"))
        assertTrue(state.updateSet("新セット", 200))
        assertEquals(200L, state.savedSets.single().savedAtMillis)
    }

    /** Verify that search ignores case and sorts newest first with unknown dates last. */
    @Test
    fun `search ignores case and sorts newest first with unknown dates last`() {
        val base = SavedSet("Alpha", "content://image/1", Crop(), PageLayout.even(1))
        val sets =
            listOf(
                base,
                base.copy(name = "beta", savedAtMillis = 200),
                base.copy(name = "ALPHA newer", savedAtMillis = 300),
                base.copy(name = "alpha other", savedAtMillis = 200),
            )
        assertEquals(listOf("ALPHA newer", "alpha other", "Alpha"), findSavedSets(sets, "  aLPhA ").map { it.name })
        assertEquals(listOf("ALPHA newer", "alpha other", "beta", "Alpha"), findSavedSets(sets, "").map { it.name })
        assertTrue(findSavedSets(sets, "unknown").isEmpty())
    }

    /** Verify that a failed set commit neither revokes permission nor loses the original record. */
    @Test
    fun `a failed set commit neither revokes permission nor loses the original record`() {
        val prefs = Preferences()
        val released = mutableListOf<String>()
        val state = OverlayState(prefs.prefs) { released.add(it) }
        state.selectImage("content://image/1")
        assertTrue(state.saveSet("set", 100))
        state.selectImage("content://image/2")
        prefs.failNextCommit = true
        assertFalse(state.updateSet("set", 200))
        assertEquals("content://image/1", state.savedSets.single().uri)
        prefs.failNextCommit = true
        assertFalse(state.renameSet("set", "renamed"))
        assertEquals("set", state.savedSets.single().name)
        prefs.failNextCommit = true
        assertFalse(state.deleteSet("set"))
        assertTrue(released.isEmpty())
        assertTrue(state.deleteSet("set"))
        assertEquals(listOf("content://image/1"), released)
    }

    /** A saved collection holds every grant, and failed membership writes release none. */
    @Test fun `collection selection stores and releases all shared grants safely`() {
        val storage = Preferences()
        val released = mutableListOf<String>()
        val state = OverlayState(storage.prefs) { released.add(it) }
        val a = "content://image/1"
        val b = "content://image/2"
        val c = "content://image/3"
        state.selectImage(a)
        val collection = ImageCollection.single(a).append(listOf(b))!!
        assertTrue(state.replaceCollection(collection))
        state.crop = Crop(.2f)
        assertTrue(state.saveSet("both", 100))
        assertEquals(setOf(a, b), state.savedSets.single().references)
        assertEquals(Crop(.2f), state.multiCollection!!.editor.crop)
        storage.failNextCommit = true
        assertFalse(state.replaceCollection(ImageCollection.single(c)))
        assertEquals(setOf(a, b), state.collection!!.uris)
        assertTrue(released.isEmpty())
        assertTrue(state.replaceCollection(ImageCollection.single(c)))
        assertTrue(released.isEmpty())
        assertTrue(state.restoreSet("both"))
        assertEquals(listOf(c), released)
        assertTrue(state.clearSelection())
        assertEquals(listOf(c), released)
        assertTrue(state.deleteSet("both"))
        assertEquals(setOf(a, b, c), released.toSet())
    }

    /** The border is opt-in, survives clearing and reloading, and writing the same value is a no-op. */
    @Test fun `overlay border is a persistent independent display preference`() {
        val storage = Preferences()
        val state = OverlayState(storage.prefs) {}
        assertFalse(state.overlayBorder)
        state.overlayBorder = true
        val writes = storage.writes
        state.overlayBorder = true
        assertEquals(writes, storage.writes)
        assertTrue(state.selectImage("content://image/1"))
        val selected = state.selection
        state.overlayBorder = false
        assertEquals(selected, state.selection)
        state.overlayBorder = true
        assertTrue(state.clearSelection())
        val reloaded = OverlayState(storage.prefs) {}
        assertTrue(reloaded.overlayBorder)
        reloaded.overlayBorder = false
        assertFalse(state.overlayBorder)
    }

    /** Replaying absolute requests does not invalidate callbacks or reacquire resources. */
    @Test fun `identical collection and display requests do not write or change revision`() {
        val storage = Preferences()
        val released = mutableListOf<String>()
        val state = OverlayState(storage.prefs) { released.add(it) }
        val group = ImageCollection.single("content://image/1").append(listOf("content://image/2"))!!
        assertTrue(state.replaceCollection(group))
        state.opacity = .1f
        state.passThrough = true
        state.geometry = Geometry(1, 2, 300, 400)
        assertTrue(state.saveSet("copy", 123))
        val before = state.selection
        val writes = storage.writes
        repeat(2) {
            assertTrue(state.replaceCollection(group))
            assertTrue(state.updateCollection(group))
            state.crop = group.editor.crop
            state.pages = group.editor.pages
            state.opacity = -1f
            state.passThrough = true
            state.geometry = Geometry(1, 2, 300, 400)
            assertTrue(state.saveSet("copy", 123))
        }
        assertEquals(writes, storage.writes)
        assertEquals(before, state.selection)
        assertTrue(released.isEmpty())
    }

    /** Failed storage is retried; stale clears and repeated delivery cannot release twice. */
    @Test fun `failed clear retries once and repeated user toggles remain distinct`() {
        val storage = Preferences()
        val released = mutableListOf<String>()
        val state = OverlayState(storage.prefs) { released.add(it) }
        val uri = "content://image/retry"
        state.selectImage(uri)
        val expected = state.selection
        storage.failNextCommit = true
        assertFalse(state.clearSelection(expected))
        assertEquals(expected, state.selection)
        assertTrue(released.isEmpty())
        assertTrue(state.clearSelection(expected))
        assertFalse(state.clearSelection(expected))
        assertEquals(listOf(uri), released)
        state.passThrough = !state.passThrough
        assertTrue(state.passThrough)
        state.passThrough = !state.passThrough
        assertFalse(state.passThrough)
    }
}
