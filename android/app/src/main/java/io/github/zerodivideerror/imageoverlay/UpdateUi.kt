package io.github.zerodivideerror.imageoverlay

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Per-device update settings and the time of the most recent check attempt. */
internal object UpdateSettings {
    private const val AUTO = "auto"
    private const val PREVIEW = "preview"
    private const val LAST = "last_attempt"

    /** Isolate update preferences from image and overlay state. */
    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** Automatic checks are enabled unless explicitly disabled. */
    fun automatic(context: Context) = prefs(context).getBoolean(AUTO, true)

    /** Preview metadata requires independent explicit opt-in. */
    fun preview(context: Context) = prefs(context).getBoolean(PREVIEW, false)

    /** Persist automatic-check preference independently from preview selection. */
    fun setAutomatic(
        context: Context,
        enabled: Boolean,
    ) = prefs(context).edit().putBoolean(AUTO, enabled).apply()

    /** Persist preview selection independently from automatic checks. */
    fun setPreview(
        context: Context,
        enabled: Boolean,
    ) = prefs(context).edit().putBoolean(PREVIEW, enabled).apply()

    /** Check scheduling from a snapshot of persisted settings and time. */
    fun due(
        context: Context,
        now: Long,
    ): Boolean {
        val preferences = prefs(context)
        val last = if (preferences.contains(LAST)) preferences.getLong(LAST, 0) else null
        return UpdatePolicy.due(automatic(context), last, now)
    }

    /** Reserve the timestamp before starting a request, including failed attempts. */
    fun recordAttempt(
        context: Context,
        now: Long,
    ) = prefs(context).edit().putLong(LAST, now).apply()
}

/** Owns a single asynchronous request per screen; stale or stopped-screen callbacks are discarded. */
internal class UpdateCheck(
    private val activity: Activity,
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private var job: Future<*>? = null

    /** Start a check from immutable input; return a failure rather than affecting normal application state. */
    fun start(
        preview: Boolean,
        complete: (Result<UpdateRelease?>) -> Unit,
    ) {
        cancel()
        val ticket = generation
        val installed = installedCode(activity)
        val version = installedName(activity)
        UpdateSettings.recordAttempt(activity, System.currentTimeMillis())
        job =
            executor.submit {
                val result =
                    runCatching {
                        UpdatePolicy.newest(installed, version, preview, UpdateMetadata.fetch(preview))
                    }
                main.post {
                    if (ticket == generation && !activity.isFinishing && !activity.isDestroyed) complete(result)
                }
            }
    }

    /** Invalidate callbacks immediately and interrupt pending work. */
    fun cancel() {
        generation++
        job?.cancel(true)
        job = null
    }

    /** Release the worker when the owning activity is destroyed. */
    fun close() {
        cancel()
        executor.shutdownNow()
    }
}

/** Read the installed code from Android, including distribution-specific code allocation. */
@Suppress("DEPRECATION")
internal fun installedCode(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

/** Read the localized version name without depending on build-config generation. */
@Suppress("DEPRECATION")
internal fun installedName(context: Context) =
    context.packageManager
        .getPackageInfo(context.packageName, 0)
        .versionName
        .orEmpty()

/** Determine which official website and release-note language to show. */
internal fun english(context: Context) =
    context.resources.configuration.locales[0]
        .language == "en"

/** Open an explicit public URL via Android's browser; missing handlers must not crash the app. */
internal fun openPublicPage(
    activity: Activity,
    url: String,
) {
    try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(activity, R.string.website_error, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(activity, R.string.website_error, Toast.LENGTH_SHORT).show()
    }
}

/** User-initiated browser navigation to the localized official landing page. */
internal fun openOfficialWebsite(activity: Activity) = openPublicPage(activity, UpdatePolicy.website(english(activity)))

/** Format a validated candidate with its channel and localized release notes as plain text. */
internal fun releaseMessage(
    activity: Activity,
    release: UpdateRelease,
): String {
    val channel = if (release.channel == UpdateChannel.STABLE) R.string.update_stable else R.string.update_preview
    return activity.getString(R.string.update_available, release.version, activity.getString(channel)) +
        "\n\n" +
        if (english(activity)) release.english else release.japanese
}

/** Offer the browser download and landing page without automatically downloading or installing anything. */
internal fun showUpdateNotice(
    activity: Activity,
    release: UpdateRelease,
): AlertDialog =
    AlertDialog
        .Builder(activity)
        .setTitle(R.string.update_check)
        .setMessage(releaseMessage(activity, release))
        .setPositiveButton(R.string.update_download) { _, _ -> openPublicPage(activity, release.apkUrl) }
        .setNeutralButton(R.string.official_website) { _, _ -> openOfficialWebsite(activity) }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
