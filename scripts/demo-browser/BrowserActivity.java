package io.github.zerodivideerror.demo.browser;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.ViewGroup;

/** CI-only offline WebView, in a different app/window from ImageOverlay. */
public final class BrowserActivity extends Activity {
    private WebView browser;

    /** Show an original local recipe article; no network permissions or JavaScript. */
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(249,247,241));
        getWindow().setNavigationBarColor(Color.rgb(249,247,241));
        getWindow().getDecorView().setSystemUiVisibility(0x2000 | 0x10);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.rgb(249,247,241));
        TextView address = new TextView(this);
        address.setText("  ◉   Recipe journal  ·  Offline demo");
        address.setTextSize(13);
        address.setTextColor(Color.rgb(75,89,77));
        address.setPadding(18, 12, 12, 14);
        layout.addView(address);
        browser = new WebView(this);
        browser.getSettings().setJavaScriptEnabled(false);
        browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setAllowFileAccess(false);
        layout.addView(browser, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        browser.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                Log.i("DemoBrowser", "page-ready");
            }
        });
        browser.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (y > 100) Log.i("DemoBrowser", "page-scrolled");
        });
        browser.loadUrl("file:///android_asset/recipe.html");
    }

    /** Release the CI-only WebView promptly. */
    @Override protected void onDestroy() {
        if (browser != null) {
            ((ViewGroup) browser.getParent()).removeView(browser);
            browser.destroy();
            browser = null;
        }
        super.onDestroy();
    }
}
