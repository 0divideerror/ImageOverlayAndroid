package io.github.zerodivideerror.imageoverlay

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Manual update checks, update preferences, and access to the public distribution site. */
class UpdateActivity : Activity() {
    private val bg = 0xFFF6F7F3.toInt()
    private val ink = 0xFF162B25.toInt()
    private val green = 0xFF335E55.toInt()
    private lateinit var check: UpdateCheck
    private lateinit var checkButton: Button
    private lateinit var status: TextView
    private lateinit var download: Button

    /** Apply the user's selected language before rendering the update screen. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.localized(base))
    }

    /** Show settings and links even if metadata is unreachable, without making a request on entry. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check = UpdateCheck(this)
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
        val scroll =
            ScrollView(this).apply {
                setBackgroundColor(bg)
                addView(content)
            }
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        content.addView(action(R.string.back) { finish() })
        content.addView(
            label(getString(R.string.update_check), 24).apply { setTypeface(null, Typeface.BOLD) },
            spacing(),
        )
        content.addView(label(getString(R.string.about_version, installedName(this)), 15), spacing())
        content.addView(
            Switch(this).apply {
                setText(R.string.update_automatic)
                setTextColor(ink)
                isChecked = UpdateSettings.automatic(this@UpdateActivity)
                setOnCheckedChangeListener { _, enabled -> UpdateSettings.setAutomatic(this@UpdateActivity, enabled) }
            },
            spacing(),
        )
        content.addView(
            Switch(this).apply {
                setText(R.string.update_receive_preview)
                setTextColor(ink)
                isChecked = UpdateSettings.preview(this@UpdateActivity)
                setOnCheckedChangeListener { _, enabled ->
                    UpdateSettings.setPreview(this@UpdateActivity, enabled)
                    resetResult()
                }
            },
            spacing(),
        )
        content.addView(label(getString(R.string.update_privacy), 14), spacing())
        checkButton = action(R.string.update_check_now) { checkNow() }
        content.addView(checkButton, spacing())
        status = label("", 15)
        content.addView(status, spacing())
        download = action(R.string.update_download) {}
        download.visibility = View.GONE
        content.addView(download, spacing())
        content.addView(action(R.string.official_website) { openOfficialWebsite(this) }, spacing())
        setContentView(scroll)
    }

    /** Clear results based on old settings or a screen that is no longer active. */
    private fun resetResult() {
        check.cancel()
        checkButton.isEnabled = true
        status.text = ""
        download.visibility = View.GONE
        download.setOnClickListener(null)
    }

    /** Start a manual check with the current channel preference and display the outcome in place. */
    private fun checkNow() {
        resetResult()
        checkButton.isEnabled = false
        status.setText(R.string.update_checking)
        check.start(UpdateSettings.preview(this)) { result ->
            checkButton.isEnabled = true
            result.fold(
                onSuccess = { release ->
                    if (release == null) {
                        status.setText(R.string.update_current)
                    } else {
                        status.text = releaseMessage(this, release)
                        download.visibility = View.VISIBLE
                        download.setOnClickListener { openPublicPage(this, release.apkUrl) }
                    }
                },
                onFailure = { status.setText(R.string.update_failed) },
            )
        }
    }

    /** Never deliver a result after the update screen has left the foreground. */
    override fun onPause() {
        if (!checkButton.isEnabled) resetResult() else check.cancel()
        super.onPause()
    }

    /** Release request ownership with the screen. */
    override fun onDestroy() {
        check.close()
        super.onDestroy()
    }

    /** Create a wide button consistent with the other editor actions. */
    private fun action(
        title: Int,
        onClick: () -> Unit,
    ) = Button(this).apply {
        setText(title)
        setTextColor(green)
        isAllCaps = false
        minHeight = dp(48)
        background =
            GradientDrawable().apply {
                setColor(0xFFE4EBE4.toInt())
                cornerRadius = dp(12).toFloat()
            }
        setOnClickListener { onClick() }
    }

    /** Create scalable localized body text. */
    private fun label(
        value: String,
        size: Int,
    ) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(ink)
    }

    /** Add comfortable separation and full-width touch targets. */
    private fun spacing() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }

    /** Convert density-independent units to pixels. */
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
