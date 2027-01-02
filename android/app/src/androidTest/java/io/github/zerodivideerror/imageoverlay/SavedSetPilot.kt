package io.github.zerodivideerror.imageoverlay

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.uiAutomator
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises a disposable debug app whose edited image is seeded by the host. */
@RunWith(AndroidJUnit4::class)
class SavedSetPilot {
    /** Save a named edit, clear it, and restore it. The host separately verifies disk state. */
    @Test
    fun savedSetRestoresClearedEdit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val pkg = context.packageName
        check(pkg == "io.github.zerodivideerror.imageoverlay.preview")
        val config = Configurator.getInstance()
        val previous = config.getWaitForIdleTimeout()
        try {
            config.setWaitForIdleTimeout(100L)
            uiAutomator {
                /** Scope all matches to the visible preview app and wait for the intended state. */
                fun match(predicate: AccessibilityNodeInfo.() -> Boolean) =
                    onElement(timeoutMs = 10_000L) {
                        packageName?.toString() == pkg && isVisibleToUser && predicate()
                    }

                /** Require a positive enabled dialog button, allowing Android's uppercase style. */
                fun confirm(label: String) {
                    match {
                        isEnabled && className?.toString() == "android.widget.Button" &&
                            text?.toString().equals(label, ignoreCase = true)
                    }.click()
                }

                // The AndroidX shell helper opens a TCP socket. The preview has no INTERNET permission.
                instrumentation.startActivitySync(
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
                match { text?.toString() == "Image selected" }
                match { isEnabled && text?.toString() == "My sets" }.click()
                match { isEnabled && text?.toString() == "Save current set" }.click()
                match { isFocused && className?.toString() == "android.widget.EditText" }
                instrumentation.sendStringSync("pilot")
                match { isFocused && text?.toString() == "pilot" }
                confirm("Save")
                match { contentDescription?.toString()?.startsWith("Preview pilot.") == true }
                match { isEnabled && contentDescription?.toString() == "Back" }.click()
                match { isEnabled && contentDescription?.toString() == "Clear selection" }.click()
                match { contentDescription?.toString() == "Tap to select an image" }
                match { isEnabled && text?.toString() == "My sets" }.click()
                match { !isEnabled && text?.toString() == "Save current set" }
                match { isEnabled && contentDescription?.toString()?.startsWith("Preview pilot.") == true }.click()
                match { text?.toString() == "Restore the saved image, crop and page layout." }
                confirm("Load")
                match { text?.toString() == "Image selected" }
            }
        } finally {
            config.setWaitForIdleTimeout(previous)
        }
    }
}
