package ci.driver

import android.net.LocalServerSocket
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.uiAutomator
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Owns a read-only accessibility session independent of preview app resets. */
@RunWith(AndroidJUnit4::class)
class UiSession {
    /** Keep dialog, toggle and focus checks as strict as their host counterparts. */
    private fun AccessibilityNodeInfo.matches(q: JSONObject): Boolean {
        if (!isVisibleToUser || (q.has("enabled") && isEnabled != q.getBoolean("enabled")) ||
            (q.optBoolean("clickable") && !isClickable) || (q.optBoolean("focused") && !isFocused) ||
            !packageName.toString().contains(q.optString("package"), ignoreCase = true)
        ) {
            return false
        }
        if (q.has("toggle") && viewIdResourceName?.endsWith(":id/overlay_toggle_" + q.getString("toggle")) != true) {
            return false
        }
        val value = q.getString("value")
        if (q.optBoolean("dialog")) {
            return className?.toString() == "android.widget.Button" && text?.toString().equals(value, true)
        }
        val prefix = q.optBoolean("prefix")

        /** Only explicit prefix searches may match longer labels. */
        fun accepts(label: CharSequence?) =
            label != null &&
                (if (prefix) label.startsWith(value) else label.toString() == value)
        return when (q.getString("attr")) {
            "text" -> accepts(text)
            "content-desc" -> accepts(contentDescription)
            "class" -> accepts(className)
            "label" -> accepts(text) || accepts(contentDescription)
            "picker" -> true
            else -> error("Unsupported selector")
        }
    }

    /** Resolve in the active window and send just the clipped bounds back to the host. */
    private fun lookup(q: JSONObject): JSONObject {
        val result = JSONObject()
        try {
            uiAutomator {
                val timeout = q.getLong("timeout")
                val target =
                    if (q.getString("attr") == "label") {
                        val nodes = onElements(timeoutMs = timeout) { matches(q) }
                        nodes.firstOrNull { it.isClickable } ?: nodes.firstOrNull()
                    } else {
                        onElementOrNull(timeoutMs = timeout) { matches(q) }
                    }
                val rect = target?.visibleBounds
                if (rect != null && !rect.isEmpty) {
                    result.put("bounds", JSONArray(listOf(rect.left, rect.top, rect.right, rect.bottom)))
                }
            }
        } catch (_: StaleObjectException) {
            // A window transition invalidated this result. Host retries from a new root.
        }
        return result
    }

    /** Serve a single disposable shard through adb forward. No network permission is required. */
    @Test
    fun resolvesVisibleControlsAcrossPreviewRestarts() {
        val name = requireNotNull(InstrumentationRegistry.getArguments().getString("socketName"))
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val config = Configurator.getInstance()
        val previous = config.getWaitForIdleTimeout()
        try {
            config.setWaitForIdleTimeout(100L)
            LocalServerSocket(name).use { server ->
                var running = true
                while (running) {
                    server.accept().use { client ->
                        check(client.peerCredentials.uid in setOf(0, 2000))
                        client.soTimeout = 5000
                        val request = JSONObject(client.inputStream.bufferedReader().readLine() ?: return@use)
                        val response =
                            when (request.getString("op")) {
                                "ready" -> {
                                    JSONObject().put("ready", true)
                                }

                                "stop" -> {
                                    JSONObject().also { running = false }
                                }

                                "find" -> {
                                    lookup(request)
                                }

                                "snapshot" -> {
                                    val xml = ByteArrayOutputStream()
                                    device.dumpWindowHierarchy(xml)
                                    JSONObject().put("xml", xml.toString("UTF-8"))
                                }

                                else -> {
                                    error("Unsupported operation")
                                }
                            }
                        client.outputStream.write((response.toString() + "\n").toByteArray())
                    }
                }
            }
        } finally {
            config.setWaitForIdleTimeout(previous)
        }
    }
}
