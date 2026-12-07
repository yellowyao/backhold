package com.superyao.backhold;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Bundle;
import android.util.Log;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONException;
import org.json.JSONObject;

/** LSPosed 模块设置入口。页面与资源均随 APK 提供。 */
public final class SettingsActivity extends Activity {
    private FrameLayout root;
    private WebView web;
    private SettingsStore store;
    private final Runnable serviceChanged = () -> runOnUiThread(() -> {
        if (!isDestroyed()) web.evaluateJavascript("window.refreshSettings?.()", null);
    });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = (SettingsStore) getApplication();
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web);
        getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(root);
        applyColors();
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }

        });
        web.addJavascriptInterface(new SettingsBridge(), "BackHold");
        web.loadUrl("file:///android_asset/settings/index.html");
    }

    @Override protected void onStart() { super.onStart(); store.observe(serviceChanged); }
    @Override protected void onStop() { store.removeObserver(serviceChanged); super.onStop(); }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        applyColors();
    }

    private void applyColors() {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int background = Color.parseColor(dark ? "#131916" : "#F4F6F5");
        root.setBackgroundColor(background);
        web.setBackgroundColor(background);
        int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(dark ? 0 : bars, bars);
    }

    public final class SettingsBridge {
        @JavascriptInterface public String load() {
            try {
                Config saved = store.read();
                if (saved == null) return "null";
                return new JSONObject().put("saved", saved.toJson())
                        .put("defaults", Config.DEFAULTS.toJson()).put("limits", Config.limits()).toString();
            } catch (JSONException | RuntimeException e) {
                Log.e("BackHold", "settings form could not load", e);
                return "";
            }
        }

        @JavascriptInterface public boolean save(String json) {
            try { return store.save(new Config(json)); }
            catch (JSONException | RuntimeException e) { Log.w("BackHold", "settings not saved", e); return false; }
        }

        @JavascriptInterface public void close() { runOnUiThread(SettingsActivity.this::finish); }
    }

    @Override protected void onDestroy() {
        web.removeJavascriptInterface("BackHold");
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
