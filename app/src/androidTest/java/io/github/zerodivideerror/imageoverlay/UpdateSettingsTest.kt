package io.github.zerodivideerror.imageoverlay

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Validate independent persistent settings without contacting the network. */
@RunWith(AndroidJUnit4::class)
class UpdateSettingsTest {
    /** New installations enable automatic stable checks but not preview checks; explicit choices persist independently. */
    @Test
    fun defaultsAndIndependentPersistence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val original = preferences.all
        try {
            preferences.edit().clear().commit()
            assertTrue(UpdateSettings.automatic(context))
            assertFalse(UpdateSettings.preview(context))
            assertTrue(UpdateSettings.due(context, 10))
            UpdateSettings.setAutomatic(context, false)
            assertFalse(UpdateSettings.automatic(context))
            assertFalse(UpdateSettings.due(context, 10))
            UpdateSettings.setPreview(context, true)
            assertTrue(UpdateSettings.preview(context))
            assertFalse(UpdateSettings.automatic(context))
            UpdateSettings.setAutomatic(context, true)
            assertTrue(UpdateSettings.due(context, 10))
            UpdateSettings.recordAttempt(context, 10)
            assertFalse(UpdateSettings.due(context, 10 + UpdatePolicy.INTERVAL_MS - 1))
            assertTrue(UpdateSettings.due(context, 10 + UpdatePolicy.INTERVAL_MS))
            UpdateSettings.setPreview(context, false)
            assertFalse(UpdateSettings.preview(context))
            assertTrue(UpdateSettings.automatic(context))
        } finally {
            val editor = preferences.edit().clear()
            original.forEach { (key, value) ->
                when (value) {
                    is Boolean -> editor.putBoolean(key, value)
                    is Long -> editor.putLong(key, value)
                }
            }
            editor.commit()
        }
    }
}
