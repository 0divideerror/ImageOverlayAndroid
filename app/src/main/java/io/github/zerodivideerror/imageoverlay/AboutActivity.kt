package io.github.zerodivideerror.imageoverlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException

/** Presents offline app information and explicit links to update checks and the official website. */
class AboutActivity : Activity() {
    private val bg = 0xFFF6F7F3.toInt()
    private val ink = 0xFF162B25.toInt()
    private val green = 0xFF335E55.toInt()

    /** Resolve the same persisted language as the editor before loading localized text. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.localized(base))
    }

    /** Build a read-only, scrollable information screen with a fixed back button. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(bg)
                setPadding(dp(18), dp(16), dp(18), dp(12))
            }
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + dp(18), bars.top + dp(16), bars.right + dp(18), bars.bottom + dp(12))
                insets
            }
        }
        val header =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        header.addView(
            ImageButton(this).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(green)
                background =
                    GradientDrawable().apply {
                        setColor(0xFFE4EBE4.toInt())
                        cornerRadius = dp(12).toFloat()
                    }
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = getString(R.string.back)
                tooltipText = contentDescription
                setOnClickListener { finish() }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        header.addView(
            label(getString(R.string.about_title), 24, true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) },
        )
        root.addView(header)

        val scroll =
            ScrollView(this).apply {
                id = R.id.about_scroll
                isFillViewport = true
            }
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, dp(18))
            }

        content.addView(label(getString(R.string.about_version, installedName(this)), 14))
        addAction(content, R.string.update_check) { startActivity(Intent(this, UpdateActivity::class.java)) }
        addAction(content, R.string.official_website) { openOfficialWebsite(this) }
        addSection(content, R.string.about_privacy_title, getString(R.string.about_privacy_body))
        addSection(content, R.string.about_permissions_title, getString(R.string.about_permissions_body))
        addSection(content, R.string.about_license_title, getString(R.string.about_license_summary))
        val license = readBundledLicense()
        addSection(content, R.string.about_license_full, license, selectable = true)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    /** Add a full-width action with the same palette as the back button. */
    private fun addAction(
        parent: LinearLayout,
        title: Int,
        onClick: () -> Unit,
    ) {
        parent.addView(
            Button(this).apply {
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
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
        )
    }

    /** Read the authoritative English terms from the APK and always close the asset stream. */
    private fun readBundledLicense(): String =
        try {
            assets.open("LICENSE").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: IOException) {
            getString(R.string.about_license_unavailable)
        }

    /** Add a separated heading and localized paragraph, optionally allowing text selection. */
    private fun addSection(
        parent: LinearLayout,
        title: Int,
        body: String,
        selectable: Boolean = false,
    ) {
        parent.addView(
            View(this).apply { setBackgroundColor(0xFFD6DFD8.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1)).apply {
                topMargin = dp(20)
                bottomMargin = dp(14)
            },
        )
        parent.addView(label(getString(title), 19, true))
        parent.addView(
            label(body, 15).apply {
                setTextIsSelectable(selectable)
                setLineSpacing(dp(3).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
    }

    /** Create a text view in the editor's palette with scalable text sizes. */
    private fun label(
        value: String,
        size: Int,
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(ink)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    /** Convert density-independent dimensions into pixels. */
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
