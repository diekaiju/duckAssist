package org.duckassist.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.widget.EditText;
import android.app.AlertDialog;
import android.content.DialogInterface;
import androidx.core.content.FileProvider;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;
import android.content.ContentValues;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.io.File;
import android.Manifest;
import android.graphics.pdf.PdfRenderer;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.ParcelFileDescriptor;
import java.io.InputStream;
import android.content.pm.PackageManager;
import android.webkit.PermissionRequest;

import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.os.StrictMode;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import androidx.webkit.URLUtilCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.woheller69.freeDroidWarn.FreeDroidWarn;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public class MainActivity extends Activity {

    private WebView chatWebView;
    private float currentZoomLevel = 100f;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> mUploadMessage;
    private final static int FILE_CHOOSER_REQUEST_CODE = 1;
    private final static int CAMERA_REQUEST_CODE = 2;
    private final static int CAMERA_PERMISSION_REQUEST_CODE = 124;
    private final static int WEB_CAMERA_PERMISSION_REQUEST_CODE = 125;
    private PermissionRequest pendingWebPermissionRequest = null;
    private Uri cameraImageUri = null;
    private final String TAG = "duckAssist";
    private final boolean restricted = false;
    private boolean pendingVoiceChat = false;
    private boolean pendingAutoFocus = false;
    private boolean isPageLoadingComplete = false;
    private boolean pendingContinueLastChat = false;
    private Uri pendingSharedFileUri = null;
    private java.util.List<Uri> pendingSharedFileUris = null;
    private static boolean isSafeMode = false;
    private boolean isImageZoomActive = false;
    private boolean isPinchTextZoomEnabled = true;
    private boolean isSwipeSidebarEnabled = true;
    private boolean hasInjectedProgressJs = false;
    private boolean hasRunAutoDeleteThisSession = false;

    private void applyProxySettings() {
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        boolean enabled = prefs.getBoolean("proxy_enabled", false);
        String type = prefs.getString("proxy_type", "socks5");
        String host = prefs.getString("proxy_host", "").trim();
        int port = prefs.getInt("proxy_port", 1080);
        String username = prefs.getString("proxy_username", "");
        String password = prefs.getString("proxy_password", "");

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            if (enabled && !host.isEmpty()) {
                Log.w(TAG, "WebView PROXY_OVERRIDE is not supported on this device");
            }
            LocalProxyBridge.getInstance().stop();
            return;
        }

        if (!enabled || host.isEmpty() || port <= 0 || port > 65535) {
            LocalProxyBridge.getInstance().stop();
            ProxyController.getInstance().clearProxyOverride(
                    Runnable::run,
                    () -> Log.d(TAG, "Proxy override cleared"));
            return;
        }

        int localPort = LocalProxyBridge.getInstance().startOrUpdate(type, host, port, username, password);
        if (localPort > 0) {
            ProxyConfig config = new ProxyConfig.Builder()
                    .addProxyRule("http://127.0.0.1:" + localPort)
                    .build();
            ProxyController.getInstance().setProxyOverride(
                    config,
                    Runnable::run,
                    () -> Log.d(TAG, "Proxy override active via local bridge port " + localPort));
        } else {
            ProxyController.getInstance().clearProxyOverride(
                    Runnable::run,
                    () -> Log.w(TAG, "Failed to start local proxy bridge; cleared proxy override"));
        }
    }

    private void maybeShowSupportPrompt() {
        if (isFinishing() || isDestroyed() || isSafeMode) return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        if (prefs.getBoolean("kofi_prompt_dismissed_forever", false)) return;

        int launchCount = prefs.getInt("kofi_launch_count", 0) + 1;
        int lastSeenVersion = prefs.getInt("kofi_last_seen_version", -1);
        boolean isUpdate = false;
        if (lastSeenVersion == -1) {
            isUpdate = prefs.contains("text_zoom")
                    || new File(getFilesDir(), "duck_chats_cache.json").exists()
                    || getDatabasePath("duck_chats.db").exists();
        } else if (lastSeenVersion < BuildConfig.VERSION_CODE) {
            isUpdate = true;
        }

        prefs.edit()
                .putInt("kofi_launch_count", launchCount)
                .putInt("kofi_last_seen_version", BuildConfig.VERSION_CODE)
                .apply();

        if (!isUpdate) {
            if (launchCount < 5) return;
            long now = System.currentTimeMillis();
            long nextPromptTime = prefs.getLong("kofi_next_prompt_time", 0L);
            if (nextPromptTime > now) return;
        }

        showKofiSupportDialog();
    }

    private void showKofiSupportDialog() {
        if (isFinishing() || isDestroyed()) return;
        android.app.Dialog dialog = new android.app.Dialog(MainActivity.this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        WebView webView = new WebView(MainActivity.this);
        webView.setBackgroundColor(Color.TRANSPARENT);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);

        final long thirtyDaysMs = 30L * 24L * 60L * 60L * 1000L;
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void openKofi() {
                getSharedPreferences("duck_assist_prefs", MODE_PRIVATE)
                        .edit()
                        .putLong("kofi_next_prompt_time", System.currentTimeMillis() + thirtyDaysMs)
                        .apply();
                runOnUiThread(() -> {
                    dialog.dismiss();
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://ko-fi.com/D6L120QPE4")));
                    } catch (Throwable ignored) {
                    }
                });
            }

            @JavascriptInterface
            public void remindLater() {
                getSharedPreferences("duck_assist_prefs", MODE_PRIVATE)
                        .edit()
                        .putLong("kofi_next_prompt_time", System.currentTimeMillis() + thirtyDaysMs)
                        .apply();
                runOnUiThread(dialog::dismiss);
            }

            @JavascriptInterface
            public void dismissForever() {
                getSharedPreferences("duck_assist_prefs", MODE_PRIVATE)
                        .edit()
                        .putBoolean("kofi_prompt_dismissed_forever", true)
                        .apply();
                runOnUiThread(dialog::dismiss);
            }
        }, "AndroidKofi");

        String html = "<!DOCTYPE html><html><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1.0'>"
                + "<style>"
                + ":root{--bg:#212226;--text:#f5f6f7;--sub:#9fa2a6;--border:#2c2d30;--btn:#2c2d32;}"
                + "@media(prefers-color-scheme:light){:root{--bg:#ffffff;--text:#222222;--sub:#656565;--border:#e5e5e5;--btn:#f0f0f0;}}"
                + "*{box-sizing:border-box;margin:0;padding:0;font-family:system-ui,-apple-system,sans-serif;}"
                + "body{background:transparent;display:flex;align-items:center;justify-content:center;padding:16px;}"
                + ".card{width:100%;max-width:340px;background:var(--bg);color:var(--text);border:1px solid var(--border);border-radius:16px;padding:22px;text-align:center;box-shadow:0 12px 32px rgba(0,0,0,0.35);}"
                + "h2{font-size:17px;font-weight:700;margin-bottom:8px;}"
                + "p{font-size:13px;color:var(--sub);line-height:1.45;margin-bottom:16px;}"
                + ".kofi-btn{display:inline-block;cursor:pointer;border:none;background:none;padding:0;margin-bottom:14px;}"
                + ".kofi-btn img{height:32px;width:auto;display:block;}"
                + ".actions{display:flex;gap:8px;justify-content:center;}"
                + ".sec{flex:1;background:var(--btn);color:var(--text);border:1px solid var(--border);border-radius:8px;padding:9px 10px;font-size:12.5px;font-weight:600;cursor:pointer;}"
                + "</style></head><body><div class='card'>"
                + "<h2>Enjoying duckAssist?</h2>"
                + "<p>duckAssist is free, open-source, and ad-free. If it helps you, consider supporting the developer!</p>"
                + "<button class='kofi-btn' onclick='AndroidKofi.openKofi()'><img src='kofi_button.svg' alt='Support on Ko-fi'></button>"
                + "<div class='actions'>"
                + "<button class='sec' onclick='AndroidKofi.remindLater()'>Later</button>"
                + "<button class='sec' onclick='AndroidKofi.dismissForever()'>Don&#39;t show again</button>"
                + "</div></div></body></html>";

        webView.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null);
        dialog.setContentView(webView);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
    }

    private void runAutoDeleteChatsIfNeeded(WebView view, String url) {
        if (view == null || hasRunAutoDeleteThisSession) return;
        if (url == null || (!url.startsWith("https://duck.ai") && !url.startsWith("https://duckduckgo.com"))) return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        int days = prefs.getInt("auto_delete_days", 0);
        if (days <= 0) return;

        hasRunAutoDeleteThisSession = true;
        String js = "(function() {" +
                "  if (!window.indexedDB) return;" +
                "  var cutoff = Date.now() - (" + days + " * 86400000);" +
                "  var knownDbs = ['savedAIChatData', 'duck-ai-chats', 'saved-chats', 'aiChatData'];" +
                "  function parseTs(c) {" +
                "    if (!c) return 0;" +
                "    var raw = c.lastEdit || c.lastModified || c.updatedAt || c.createdAt || c.retainedAt;" +
                "    if (typeof raw === 'number' && raw > 0) {" +
                "      return raw < 100000000000 ? raw * 1000 : raw;" +
                "    }" +
                "    if (typeof raw === 'string' && raw) {" +
                "      var num = Number(raw);" +
                "      if (!isNaN(num) && num > 0) return num < 100000000000 ? num * 1000 : num;" +
                "      var parsed = Date.parse(raw);" +
                "      return isNaN(parsed) ? 0 : parsed;" +
                "    }" +
                "    return 0;" +
                "  }" +
                "  var getDbs = window.indexedDB.databases ? window.indexedDB.databases() : Promise.resolve([]);" +
                "  getDbs.then(function(dbs) {" +
                "    var names = new Set((dbs || []).map(function(d) { return d.name; }).filter(Boolean));" +
                "    if (names.size === 0) knownDbs.forEach(function(k) { names.add(k); });" +
                "    var dbList = Array.from(names);" +
                "    var totalDeleted = 0;" +
                "    var pending = dbList.length;" +
                "    if (pending === 0) return;" +
                "    function checkDone() {" +
                "      pending--;" +
                "      if (pending === 0 && totalDeleted > 0 && !window.__duckAutoDeleteReloaded) {" +
                "        window.__duckAutoDeleteReloaded = true;" +
                "        console.log('[DuckAssist] Auto-deleted ' + totalDeleted + ' old chat(s); reloading...');" +
                "        setTimeout(function() { location.reload(); }, 150);" +
                "      }" +
                "    }" +
                "    dbList.forEach(function(dbName) {" +
                "      try {" +
                "        var req = window.indexedDB.open(dbName);" +
                "        req.onerror = checkDone;" +
                "        req.onsuccess = function(e) {" +
                "          var db = e.target.result;" +
                "          var storeNames = Array.from(db.objectStoreNames).filter(function(s) { return s !== 'chat-images' && s !== 'sync-credentials' && s !== 'sync-state'; });" +
                "          if (storeNames.length === 0) { try { db.close(); } catch(err){} checkDone(); return; }" +
                "          var storePending = storeNames.length;" +
                "          storeNames.forEach(function(sName) {" +
                "            try {" +
                "              var tx = db.transaction(sName, 'readwrite');" +
                "              var store = tx.objectStore(sName);" +
                "              var curReq = store.openCursor();" +
                "              curReq.onsuccess = function(ev) {" +
                "                var cursor = ev.target.result;" +
                "                if (!cursor) return;" +
                "                var val = cursor.value;" +
                "                var cObj = (val && val.messages) ? val : (val && val.record && val.record.messages ? val.record : (val && val.value && val.value.messages ? val.value : null));" +
                "                if (cObj && cObj.pinned !== true) {" +
                "                  var ts = parseTs(cObj) || parseTs(val);" +
                "                  if (ts > 0 && ts < cutoff) {" +
                "                    cursor.delete();" +
                "                    totalDeleted++;" +
                "                  }" +
                "                }" +
                "                cursor.continue();" +
                "              };" +
                "              tx.oncomplete = function() { if (--storePending === 0) { try { db.close(); } catch(err){} checkDone(); } };" +
                "              tx.onerror = function() { if (--storePending === 0) { try { db.close(); } catch(err){} checkDone(); } };" +
                "            } catch(err) { if (--storePending === 0) { try { db.close(); } catch(e2){} checkDone(); } }" +
                "          });" +
                "        };" +
                "      } catch(err) { checkDone(); }" +
                "    });" +
                "  });" +
                "})();";
        safeEvaluateJavascript(view, js);
    }

    private void safeEvaluateJavascript(WebView view, String script) {
        if (isSafeMode || view == null || script == null)
            return;
        try {
            view.evaluateJavascript(script, null);
        } catch (Throwable t) {
            Log.e(TAG, "Error executing custom tweak script, enabling Safe Mode fallback", t);
            isSafeMode = true;

            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Script crash caught! Activating Safe Mode fallback...",
                        Toast.LENGTH_LONG).show();
                if (chatWebView != null) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            });
        }
    }

    private String pendingDownloadUrl;
    private String pendingDownloadUserAgent;
    private String pendingDownloadContentDisposition;
    private String pendingDownloadMimetype;
    private long pendingDownloadContentLength;

    private boolean isPendingBlob = false;
    private String pendingBlobData;
    private String pendingBlobMimetype;
    private String pendingBlobContentDisposition;
    private String pendingBlobCurrentUrl;

    private static final int DOWNLOAD_PERMISSION_REQUEST_CODE = 456;
    private final String DOWNLOAD_BLOB_HOOK_JS = "(function() {" +
            "    if (!window.blobHandlerInjected) {" +
            "        window.blobHandlerInjected = true;" +
            "        window.blobMap = window.blobMap || new Map();" +
            "        const oC = URL.createObjectURL;" +
            "        const oR = URL.revokeObjectURL;" +
            "        URL.createObjectURL = function(b) {" +
            "            const u = oC.call(URL, b);" +
            "            if (b instanceof Blob) window.blobMap.set(u, b);" +
            "            return u;" +
            "        };" +
            "        URL.revokeObjectURL = function(u) {" +
            "            setTimeout(function() { if (window.blobMap) window.blobMap.delete(u); }, 5000);" +
            "            return oR.call(URL, u);" +
            "        };" +
            "    }" +
            "})();";

    private final String BLOB_JS = "(function() {" +
            "    if (!window.idbImageFallbackInjected && typeof IDBDatabase !== 'undefined') {" +
            "        window.idbImageFallbackInjected = true;" +
            "        const origTx = IDBDatabase.prototype.transaction;" +
            "        window.__duckImgStore = window.__duckImgStore || new Map();" +
            "        function createFakeReq(res) {" +
            "            var listeners = {};" +
            "            var req = {" +
            "                result: res," +
            "                error: null," +
            "                readyState: 'done'," +
            "                onsuccess: null," +
            "                onerror: null," +
            "                addEventListener: function(type, cb) {" +
            "                    if (!listeners[type]) listeners[type] = [];" +
            "                    listeners[type].push(cb);" +
            "                }," +
            "                removeEventListener: function(type, cb) {" +
            "                    if (listeners[type]) listeners[type] = listeners[type].filter(function(fn) { return fn !== cb; });"
            +
            "                }" +
            "            };" +
            "            setTimeout(function() {" +
            "                var evt = { type: 'success', target: req, currentTarget: req };" +
            "                if (typeof req.onsuccess === 'function') { try { req.onsuccess.call(req, evt); } catch(e){} }"
            +
            "                if (listeners['success']) { listeners['success'].forEach(function(fn) { try { fn.call(req, evt); } catch(e){} }); }"
            +
            "            }, 0);" +
            "            return req;" +
            "        }" +
            "        IDBDatabase.prototype.transaction = function(storeNames, mode) {" +
            "            var names = Array.isArray(storeNames) ? storeNames : [storeNames];" +
            "            if (names.indexOf('chat-images') !== -1 && !this.objectStoreNames.contains('chat-images')) {" +
            "                console.warn('[DuckAssist] Providing fallback for missing chat-images store');" +
            "                var storeMap = window.__duckImgStore;" +
            "                var txListeners = {};" +
            "                var fakeTx = {" +
            "                    oncomplete: null," +
            "                    onerror: null," +
            "                    onabort: null," +
            "                    abort: function() {}," +
            "                    addEventListener: function(type, cb) {" +
            "                        if (!txListeners[type]) txListeners[type] = [];" +
            "                        txListeners[type].push(cb);" +
            "                    }," +
            "                    removeEventListener: function(type, cb) {" +
            "                        if (txListeners[type]) txListeners[type] = txListeners[type].filter(function(fn) { return fn !== cb; });"
            +
            "                    }," +
            "                    objectStore: function(name) {" +
            "                        return {" +
            "                            add: function(val) {" +
            "                                var key = (val && val.uuid) ? val.uuid : ('img_' + Date.now());" +
            "                                if (val) storeMap.set(key, val);" +
            "                                return createFakeReq(key);" +
            "                            }," +
            "                            put: function(val) {" +
            "                                var key = (val && val.uuid) ? val.uuid : ('img_' + Date.now());" +
            "                                if (val) storeMap.set(key, val);" +
            "                                return createFakeReq(key);" +
            "                            }," +
            "                            get: function(key) {" +
            "                                return createFakeReq(storeMap.get(key));" +
            "                            }," +
            "                            getAll: function() {" +
            "                                return createFakeReq(Array.from(storeMap.values()));" +
            "                            }," +
            "                            delete: function(key) {" +
            "                                storeMap.delete(key);" +
            "                                return createFakeReq(undefined);" +
            "                            }," +
            "                            clear: function() {" +
            "                                storeMap.clear();" +
            "                                return createFakeReq(undefined);" +
            "                            }," +
            "                            index: function(indexName) {" +
            "                                return {" +
            "                                    getAll: function(chatId) {" +
            "                                        var arr = Array.from(storeMap.values()).filter(function(v) { return v && v.chatId === chatId; });"
            +
            "                                        return createFakeReq(arr);" +
            "                                    }" +
            "                                };" +
            "                            }" +
            "                        };" +
            "                    }" +
            "                };" +
            "                setTimeout(function() {" +
            "                    var evt = { type: 'complete', target: fakeTx, currentTarget: fakeTx };" +
            "                    if (typeof fakeTx.oncomplete === 'function') { try { fakeTx.oncomplete.call(fakeTx, evt); } catch(e){} }"
            +
            "                    if (txListeners['complete']) { txListeners['complete'].forEach(function(fn) { try { fn.call(fakeTx, evt); } catch(e){} }); }"
            +
            "                }, 5);" +
            "                return fakeTx;" +
            "            }" +
            "            return origTx.apply(this, arguments);" +
            "        };" +
            "    }" +
            "})();";

    private final String IMAGE_ZOOM_MONITOR_JS = "(function() {" +
            "    if (window.imageZoomMonitorInjected) return;" +
            "    window.imageZoomMonitorInjected = true;" +
            "    var lastState = false;" +
            "    var check = function() {" +
            "        var el = document.querySelector('.UOuDiDFlbyCQchgZ4909');" +
            "        var isActive = false;" +
            "        if (el) {" +
            "            var style = window.getComputedStyle(el);" +
            "            isActive = style.display !== 'none' && style.visibility !== 'hidden';" +
            "        }" +
            "        if (isActive !== lastState) {" +
            "            lastState = isActive;" +
            "            if (window.Android && window.Android.setImageZoomActive) {" +
            "                window.Android.setImageZoomActive(isActive);" +
            "            }" +
            "        }" +
            "    };" +
            "    var target = document.body || document.documentElement;" +
            "    if (target) {" +
            "        var observer = new MutationObserver(check);" +
            "        observer.observe(target, { childList: true, subtree: true, attributes: true });" +
            "    }" +
            "})();";

    private final String AUTO_FOCUS_JS = "(function() {" +
            "  if (window.isVoiceChatActive || window.__duckAutoFocusDone) return;" +
            "  function isPageLoaded() {" +
            "    if (document.readyState !== 'complete') return false;" +
            "    var loader = document.getElementById('app-loader');" +
            "    if (loader) {" +
            "      var style = window.getComputedStyle(loader);" +
            "      if (style.display !== 'none' && style.visibility !== 'hidden' && parseFloat(style.opacity || '1') > 0) {"
            +
            "        return false;" +
            "      }" +
            "    }" +
            "    var input = document.querySelector('textarea[name=\"user-prompt\"], textarea, [contenteditable=\"true\"]');"
            +
            "    if (!input || input.disabled || input.offsetParent === null) return false;" +
            "    var rect = input.getBoundingClientRect();" +
            "    if (rect.width === 0 || rect.height === 0) return false;" +
            "    return true;" +
            "  }" +
            "  function doFocus() {" +
            "    if (window.isVoiceChatActive || window.__duckAutoFocusDone) return true;" +
            "    if (!isPageLoaded()) return false;" +
            "    window.__duckAutoFocusDone = true;" +
            "    setTimeout(function() {" +
            "      if (window.isVoiceChatActive) return;" +
            "      var input = document.querySelector('textarea[name=\"user-prompt\"], textarea, [contenteditable=\"true\"]');"
            +
            "      if (input && !input.disabled) {" +
            "        input.focus();" +
            "        input.click();" +
            "        if (window.Android && window.Android.showSoftKeyboard) {" +
            "          window.Android.showSoftKeyboard();" +
            "        }" +
            "      }" +
            "    }, 300);" +
            "    return true;" +
            "  }" +
            "  if (!doFocus()) {" +
            "    var attempts = 0;" +
            "    var interval = setInterval(function() {" +
            "      attempts++;" +
            "      if (doFocus() || attempts >= 40) {" +
            "        clearInterval(interval);" +
            "      }" +
            "    }, 150);" +
            "  }" +
            "})();";

    private final String CLIPBOARD_JS = "(function() {" +
            "    if (window.clipboardPatchInjected) return;" +
            "    window.clipboardPatchInjected = true;" +
            "    if (navigator.clipboard) {" +
            "        navigator.clipboard.writeText = function(text) {" +
            "            return new Promise((resolve, reject) => {" +
            "                try {" +
            "                    Android.copyToClipboard(text);" +
            "                    resolve();" +
            "                } catch(e) {" +
            "                    reject(e);" +
            "                }" +
            "            });" +
            "        };" +
            "        navigator.clipboard.readText = function() {" +
            "            return new Promise((resolve, reject) => {" +
            "                try {" +
            "                    var text = Android.readClipboardText();" +
            "                    resolve(text !== null && text !== undefined ? String(text) : '');" +
            "                } catch(e) {" +
            "                    reject(e);" +
            "                }" +
            "            });" +
            "        };" +
            "    }" +
            "    if (navigator.permissions && navigator.permissions.query) {" +
            "        var origQuery = navigator.permissions.query.bind(navigator.permissions);" +
            "        navigator.permissions.query = function(desc) {" +
            "            if (desc && (desc.name === 'clipboard-read' || desc.name === 'clipboard-write')) {" +
            "                return Promise.resolve({ state: 'granted', onchange: null });" +
            "            }" +
            "            return origQuery(desc);" +
            "        };" +
            "    }" +
            "})();";

    private final String AUTOCORRECT_JS = "(function() {" +
            "    if (window.__duckAutocorrectInjected) return;" +
            "    window.__duckAutocorrectInjected = true;" +
            "    function enableAutocorrect(el) {" +
            "        if (!el) return;" +
            "        if (el.getAttribute('autocorrect') !== 'on') el.setAttribute('autocorrect', 'on');" +
            "        if (el.getAttribute('spellcheck') !== 'true') el.setAttribute('spellcheck', 'true');" +
            "        if (el.getAttribute('autocomplete') === 'off') el.removeAttribute('autocomplete');" +
            "    }" +
            "    function scan() {" +
            "        var els = document.querySelectorAll('textarea, [contenteditable=\"true\"]');" +
            "        for (var i = 0; i < els.length; i++) enableAutocorrect(els[i]);" +
            "    }" +
            "    scan();" +
            "    var target = document.body || document.documentElement;" +
            "    if (target && typeof MutationObserver !== 'undefined') {" +
            "        new MutationObserver(scan).observe(target, { childList: true, subtree: true });" +
            "    }" +
            "})();";

    private final String SWIPE_SCROLL_JS = "(function() {" +
            "    if (window.swipeScrollInjected) return;" +
            "    window.swipeScrollInjected = true;" +
            "    document.addEventListener('scroll', function(e) {" +
            "        if (e.target && e.target.scrollTop !== undefined) {" +
            "            var isAtTop = e.target.scrollTop === 0;" +
            "            Android.setSwipeEnabled(isAtTop);" +
            "        }" +
            "    }, true);" +
            "    document.addEventListener('click', function(e) {" +
            "        var btn = e.target && e.target.closest('button, [role=\"button\"], a');" +
            "        if (btn) {" +
            "            var text = (btn.innerText || btn.textContent || '').toLowerCase();" +
            "            var hasVoiceSvg = btn.querySelector('path[d*=\"M5.625 0c.345 0 .625.28\"]');" +
            "            if (hasVoiceSvg || text.includes('voice chat')) {" +
            "                window.isVoiceChatActive = true;" +
            "            }" +
            "        }" +
            "    }, true);" +
            "})();";

    private final String RTL_RESOLVER_JS = "(function() {" +
            "    if (window.__aiRtlResolverInjected) {" +
            "        if (typeof window.__aiRtlFix === 'function') window.__aiRtlFix();" +
            "        return;" +
            "    }" +
            "    window.__aiRtlResolverInjected = true;" +
            "    console.log('[ai-rtl-resolver] Initializing DuckAI RTL resolver');" +
            "    function injectStyles() {" +
            "        if (document.getElementById('ai-rtl-resolver-style')) return;" +
            "        var style = document.createElement('style');" +
            "        style.id = 'ai-rtl-resolver-style';" +
            "        style.textContent = \"@import url('https://fonts.googleapis.com/css2?family=Vazirmatn:wght@400;700&display=swap'); \" +"
            +
            "            \".rtl, [dir=\\\"rtl\\\"], .vazir, .user-message-bubble-color { font-family: 'Vazirmatn', 'Segoe UI', Tahoma, Arial, sans-serif !important; } \" +"
            +
            "            \"[dir=\\\"rtl\\\"] { direction: rtl !important; text-align: right !important; } \" +" +
            "            \"[dir=\\\"ltr\\\"] { direction: ltr !important; text-align: left !important; } \" +" +
            "            \"[dir=\\\"rtl\\\"] ul, [dir=\\\"rtl\\\"] ol { padding-right: 1.5em !important; padding-left: 0 !important; } \" +"
            +
            "            \"[dir=\\\"rtl\\\"] blockquote { border-right: 4px solid #ccc !important; border-left: none !important; padding-right: 12px !important; padding-left: 0 !important; }\";"
            +
            "        (document.head || document.documentElement).appendChild(style);" +
            "    }" +
            "    var PERSIAN_WEIGHT_PERCENTAGE = 30;" +
            "    var PERSIAN_SCRIPT_REGEX = /[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]/;"
            +
            "    function isEmojiLike(char) {" +
            "        try { return /[\\p{Emoji}\\p{Emoji_Presentation}]/u.test(char); } catch(e) { return false; }" +
            "    }" +
            "    function isIgnorableChar(char) {" +
            "        return /[\\d\\s\\u200E\\u200F\\u200B#@$%^&*()\\-+=_{}[\\]\\\\|:;\"'<>,.?/~`!\\u00AB\\u00BB]/.test(char);"
            +
            "    }" +
            "    function isRtlScriptChar(char) {" +
            "        return PERSIAN_SCRIPT_REGEX.test(char);" +
            "    }" +
            "    var graphemeSegmenter;" +
            "    function segmentGraphemes(text) {" +
            "        if (typeof Intl !== 'undefined' && Intl.Segmenter) {" +
            "            graphemeSegmenter = graphemeSegmenter || new Intl.Segmenter('en', { granularity: 'grapheme' });"
            +
            "            return graphemeSegmenter.segment(text);" +
            "        }" +
            "        return Array.from(text).map(function(ch) { return { segment: ch }; });" +
            "    }" +
            "    function detectParagraphDirection(text) {" +
            "        var trimmed = text.trim();" +
            "        if (trimmed.length === 0) return 'ltr';" +
            "        var rtlCount = 0;" +
            "        var ltrCount = 0;" +
            "        var sawMeaningfulChar = false;" +
            "        for (var seg of segmentGraphemes(trimmed)) {" +
            "            var char = seg.segment;" +
            "            if (isEmojiLike(char) || isIgnorableChar(char)) continue;" +
            "            var isRtl = isRtlScriptChar(char);" +
            "            if (!sawMeaningfulChar) {" +
            "                if (isRtl) return 'rtl';" +
            "                sawMeaningfulChar = true;" +
            "            }" +
            "            if (isRtl) rtlCount++;" +
            "            else ltrCount++;" +
            "        }" +
            "        var totalRelevant = rtlCount + ltrCount;" +
            "        if (totalRelevant === 0) return 'ltr';" +
            "        var rtlPercentage = (rtlCount / totalRelevant) * 100;" +
            "        return rtlPercentage > PERSIAN_WEIGHT_PERCENTAGE ? 'rtl' : 'ltr';" +
            "    }" +
            "    function setElementDirection(element, direction) {" +
            "        if (!element || element.getAttribute('dir') === direction) return;" +
            "        element.setAttribute('dir', direction);" +
            "    }" +
            "    var directionCache = new WeakMap();" +
            "    function getElementText(element) {" +
            "        if (element instanceof HTMLTextAreaElement || element.tagName === 'TEXTAREA' || element.tagName === 'INPUT') {"
            +
            "            return element.value;" +
            "        }" +
            "        return element.textContent || '';" +
            "    }" +
            "    var LTR_ONLY_SELECTOR = 'pre, code, .code-block, [id^=\"heading-\"][id*=\"assistant-message\"], .katex, .katex-html';"
            +
            "    var APPLY_DIRECTION_SELECTOR = '[name=\"user-prompt\"], [data-testid=\"user-message\"] p, [id*=\"assistant-message\"]:not([id^=\"heading-\"]) p';"
            +
            "    var TABLES_SELECTOR = 'table';" +
            "    function applyDetectedDirection(elements, getText) {" +
            "        for (var i = 0; i < elements.length; i++) {" +
            "            var element = elements[i];" +
            "            var text = getText(element);" +
            "            var cached = directionCache.get(element);" +
            "            var direction;" +
            "            if (cached !== undefined && cached.text === text) {" +
            "                direction = cached.direction;" +
            "            } else {" +
            "                direction = detectParagraphDirection(text);" +
            "                directionCache.set(element, { text: text, direction: direction });" +
            "            }" +
            "            setElementDirection(element, direction);" +
            "        }" +
            "    }" +
            "    function applyTableDirection(tables) {" +
            "        for (var t = 0; t < tables.length; t++) {" +
            "            var table = tables[t];" +
            "            var text = '';" +
            "            var cells = table.querySelectorAll('th, td');" +
            "            for (var c = 0; c < cells.length; c++) {" +
            "                text += getElementText(cells[c]);" +
            "            }" +
            "            var tableDir = detectParagraphDirection(text);" +
            "            if (tableDir === 'rtl') {" +
            "                for (var c = 0; c < cells.length; c++) {" +
            "                    setElementDirection(cells[c], tableDir);" +
            "                    cells[c].style.textAlign = 'right';" +
            "                }" +
            "            }" +
            "        }" +
            "    }" +
            "    function forceLtrDirection(elements) {" +
            "        for (var i = 0; i < elements.length; i++) {" +
            "            setElementDirection(elements[i], 'ltr');" +
            "        }" +
            "    }" +
            "    function fixDuckaiDirection() {" +
            "        applyDetectedDirection(document.querySelectorAll(APPLY_DIRECTION_SELECTOR), getElementText);" +
            "        applyTableDirection(document.querySelectorAll(TABLES_SELECTOR));" +
            "        forceLtrDirection(document.querySelectorAll(LTR_ONLY_SELECTOR));" +
            "    }" +
            "    window.__aiRtlFix = fixDuckaiDirection;" +
            "    document.addEventListener('input', function(e) {" +
            "        if (e.target && (e.target.matches && e.target.matches('[name=\"user-prompt\"]') || e.target.tagName === 'TEXTAREA')) {"
            +
            "            var dir = detectParagraphDirection(e.target.value);" +
            "            setElementDirection(e.target, dir);" +
            "        }" +
            "    }, true);" +
            "    var mutationCallbacks = [fixDuckaiDirection];" +
            "    var bodyObserver;" +
            "    var pendingFrame;" +
            "    function flushMutationCallbacks() {" +
            "        pendingFrame = undefined;" +
            "        for (var i = 0; i < mutationCallbacks.length; i++) {" +
            "            try { mutationCallbacks[i](); } catch (err) { console.error('[ai-rtl-resolver] callback error', err); }"
            +
            "        }" +
            "        if (bodyObserver) bodyObserver.takeRecords();" +
            "    }" +
            "    function scheduleFlush() {" +
            "        if (pendingFrame !== undefined) return;" +
            "        pendingFrame = requestAnimationFrame(flushMutationCallbacks);" +
            "    }" +
            "    function observeBodyMutations() {" +
            "        var body = document.body || document.documentElement;" +
            "        if (!body) return;" +
            "        bodyObserver = new MutationObserver(scheduleFlush);" +
            "        bodyObserver.observe(body, { childList: true, subtree: true });" +
            "        window.__aiRtlObserver = bodyObserver;" +
            "    }" +
            "    injectStyles();" +
            "    fixDuckaiDirection();" +
            "    observeBodyMutations();" +
            "    if (!bodyObserver && document.readyState === 'loading') {" +
            "        document.addEventListener('DOMContentLoaded', function() {" +
            "            injectStyles();" +
            "            fixDuckaiDirection();" +
            "            observeBodyMutations();" +
            "        });" +
            "    }" +
            "})();";

    private final String RTL_CLEANUP_JS = "(function() {" +
            "    window.__aiRtlResolverInjected = false;" +
            "    if (window.__aiRtlObserver) {" +
            "        window.__aiRtlObserver.disconnect();" +
            "        window.__aiRtlObserver = null;" +
            "    }" +
            "    var style = document.getElementById('ai-rtl-resolver-style');" +
            "    if (style) style.remove();" +
            "    document.querySelectorAll('[dir=\"rtl\"]').forEach(function(el) {" +
            "        el.removeAttribute('dir');" +
            "    });" +
            "})();";

    private final String ENABLE_BROWSER_ZOOM_JS = "(function() {" +
            "    var meta = document.querySelector('meta[name=\"viewport\"]');" +
            "    if (!meta && document.head) {" +
            "        meta = document.createElement('meta');" +
            "        meta.name = 'viewport';" +
            "        document.head.appendChild(meta);" +
            "    }" +
            "    if (meta) {" +
            "        meta.setAttribute('content', 'width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=5.0, user-scalable=yes');" +
            "    }" +
            "    if (document.documentElement) {" +
            "        document.documentElement.style.touchAction = 'pan-x pan-y pinch-zoom';" +
            "    }" +
            "})();";

    private final String OPEN_SIDEBAR_JS = "(function() {" +
            "    var sidebarPath = document.querySelector('path[d*=\"M9.41 10.125a.625.625 0 1 1 0 1.25H1.624\"]');" +
            "    var sidebarBtn = sidebarPath ? sidebarPath.closest('button, [role=\"button\"]') : null;" +
            "    if (!sidebarBtn) {" +
            "        sidebarBtn = document.querySelector('button[aria-label*=\"sidebar\"], button[aria-label*=\"Sidebar\"]');" +
            "    }" +
            "    if (sidebarBtn && sidebarBtn.offsetParent !== null) {" +
            "        sidebarBtn.click();" +
            "    }" +
            "})();";

    private final String CLOSE_SIDEBAR_JS = "(function() {" +
            "    var closePath = document.querySelector('path[d*=\"M10.817 1.183c.244.244.244.64\"]');" +
            "    var closeBtn = closePath ? closePath.closest('button, [role=\"button\"]') : null;" +
            "    if (!closeBtn) {" +
            "        closeBtn = document.querySelector('button[aria-label*=\"Close sidebar\"], button[aria-label*=\"close sidebar\"]');" +
            "    }" +
            "    if (closeBtn && closeBtn.offsetParent !== null) {" +
            "        closeBtn.click();" +
            "    }" +
            "})();";

    private final String VOICE_JS = "(function() {" +
            "  window.isVoiceChatActive = true;" +
            "  console.log('Voice Chat Trigger Started');" +
            "  function tryClick() {" +
            "    var sidebarPath = document.querySelector('path[d*=\"M9.41 10.125a.625.625 0 1 1 0 1.25H1.624\"]');" +
            "    var sidebarBtn = sidebarPath ? sidebarPath.closest('button, [role=\"button\"]') : null;" +
            "    if (!sidebarBtn) {" +
            "        sidebarBtn = document.querySelector('button[aria-label*=\"sidebar\"], button[aria-label*=\"Sidebar\"]');"
            +
            "    }" +
            "    if (sidebarBtn && sidebarBtn.offsetParent !== null) {" +
            "      console.log('Opening sidebar first...');" +
            "      sidebarBtn.click();" +
            "    }" +
            "    var allPaths = document.querySelectorAll('path[d*=\"M5.625 0c.345 0 .625.28\"]');" +
            "    for (var i = 0; i < allPaths.length; i++) {" +
            "        var btn = allPaths[i].closest('button, [role=\"button\"]');" +
            "        if (btn) {" +
            "            console.log('Voice Chat found by SVG icon!');" +
            "            btn.click();" +
            "            return true;" +
            "        }" +
            "    }" +
            "    var elements = document.querySelectorAll('button, [role=\"button\"], div > span, a');" +
            "    for (var i = 0; i < elements.length; i++) {" +
            "      var text = (elements[i].innerText || elements[i].textContent || '').trim();" +
            "      if (text.toLowerCase().includes('voice chat')) {" +
            "        console.log('Target found by text: ' + text);" +
            "        var clickTarget = elements[i];" +
            "        while (clickTarget && clickTarget.tagName !== 'BUTTON' && clickTarget.getAttribute('role') !== 'button' && clickTarget.tagName !== 'A') {"
            +
            "           clickTarget = clickTarget.parentElement;" +
            "        }" +
            "        if (!clickTarget) clickTarget = elements[i];" +
            "        clickTarget.click();" +
            "        return true;" +
            "      }" +
            "    }" +
            "    return false;" +
            "  }" +
            "  if (!tryClick()) {" +
            "    console.log('Waiting for buttons...');" +
            "    var observer = new MutationObserver(function(mutations, obs) {" +
            "      if (tryClick()) {" +
            "        obs.disconnect();" +
            "        clearInterval(fallbackInterval);" +
            "      }" +
            "    });" +
            "    observer.observe(document.body, { childList: true, subtree: true });" +
            "    var fallbackInterval = setInterval(tryClick, 1000);" +
            "    setTimeout(function() { " +
            "      observer.disconnect(); " +
            "      clearInterval(fallbackInterval); " +
            "      console.log('Timeout after 15s');" +
            "    }, 15000);" +
            "  }" +
            "})();";

    private final String SETTINGS_INJECT_JS = "(function() {" +
            "    if (window.duckAssistSettingsButtonInjected) return;" +
            "    function injectButton() {" +
            "        var webSettingsPath = document.querySelector('path[d^=\"M5.647 14.153\"]');" +
            "        var webSettingsBtn = webSettingsPath ? webSettingsPath.closest('button, [role=\"button\"]') : null;"
            +
            "        if (webSettingsBtn && !document.querySelector('.duckassist-native-settings-btn')) {" +
            "            console.log('Found web settings button, injecting our button beside it');" +
            "            var ourBtn = webSettingsBtn.cloneNode(true);" +
            "            ourBtn.classList.add('duckassist-native-settings-btn');" +
            "            var svg = ourBtn.querySelector('svg');" +
            "            if (svg) {" +
            "                svg.innerHTML = '<path fill=\"currentColor\" d=\"M22.7 19l-9.1-9.1c.9-2.3.4-5-1.5-6.9-2-2-5-2.4-7.4-1.3L9 6 6 9 1.6 4.3C.5 6.7.9 9.8 2.9 11.8c1.9 1.9 4.6 2.4 6.9 1.5l9.1 9.1c.4.4 1 .4 1.4 0l2.3-2.3c.5-.4.5-1.1.1-1.1z\"/>';"
            +
            "            }" +
            "            ourBtn.style.marginLeft = '8px';" +
            "            ourBtn.style.marginRight = '8px';" +
            "            ourBtn.addEventListener('click', function(e) {" +
            "                e.stopPropagation();" +
            "                e.preventDefault();" +
            "                if (typeof Android !== 'undefined' && Android.showSettingsDialog) {" +
            "                    Android.showSettingsDialog();" +
            "                }" +
            "            });" +
            "            webSettingsBtn.parentNode.insertBefore(ourBtn, webSettingsBtn.nextSibling);" +
            "            window.duckAssistSettingsButtonInjected = true;" +
            "            return true;" +
            "        }" +
            "        return false;" +
            "    }" +
            "    if (!injectButton()) {" +
            "        var target = document.body || document.documentElement;" +
            "        if (target) {" +
            "            var observer = new MutationObserver(function(mutations) {" +
            "                if (injectButton()) {" +
            "                    observer.disconnect();" +
            "                }" +
            "            });" +
            "            observer.observe(target, { childList: true, subtree: true });" +
            "        }" +
            "    }" +
            "})();";

    private final String CONTINUE_CHAT_JS = "(function() {" +
            "  console.log('Continue Last Chat Trigger Started');" +
            "  var attempts = 0;" +
            "  var sidebarClicked = false;" +
            "  function tryClickLastChat() {" +
            "    attempts++;" +
            "    if (attempts > 10) {" +
            "      console.log('Stopping after 10 attempts');" +
            "      if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "        Android.onContinueLastChatSuccess();" +
            "      }" +
            "      return true;" +
            "    }" +
            "    var targetPath = document.querySelector('path[d^=\"M8.25 3.5C7.56 3.5\"], path[d*=\"M8.25 3.5\"]');" +
            "    if (targetPath) {" +
            "      console.log('Last chat SVG found!');" +
            "      var svgEl = targetPath.closest('svg');" +
            "      if (svgEl) {" +
            "        var parent1 = svgEl.parentElement;" +
            "        if (parent1) {" +
            "          var parent2 = parent1.parentElement;" +
            "          if (parent2) {" +
            "            console.log('Clicking parent of parent of SVG');" +
            "            parent2.click();" +
            "            var parent3 = parent2.parentElement;" +
            "            if (parent3) {" +
            "              parent3.click();" +
            "              var parent4 = parent3.parentElement;" +
            "              if (parent4) {" +
            "                parent4.click();" +
            "              }" +
            "            }" +
            "            if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "              Android.onContinueLastChatSuccess();" +
            "            }" +
            "            return true;" +
            "          }" +
            "        }" +
            "      }" +
            "      var container = targetPath.closest('a, [role=\"link\"], li');" +
            "      if (container) {" +
            "        console.log('Clicking fallback container');" +
            "        container.click();" +
            "        if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "          Android.onContinueLastChatSuccess();" +
            "        }" +
            "        return true;" +
            "      }" +
            "    }" +
            "    if (!sidebarClicked) {" +
            "      var sidebarPath = document.querySelector('path[d*=\"M9.41 10.125a.625.625 0 1 1 0 1.25H1.624\"]');" +
            "      var sidebarBtn = sidebarPath ? sidebarPath.closest('button, [role=\"button\"]') : null;" +
            "      if (!sidebarBtn) {" +
            "          sidebarBtn = document.querySelector('button[aria-label*=\"sidebar\"], button[aria-label*=\"Sidebar\"]');"
            +
            "      }" +
            "      if (sidebarBtn && sidebarBtn.offsetParent !== null) {" +
            "        console.log('Opening sidebar...');" +
            "        sidebarBtn.click();" +
            "        sidebarClicked = true;" +
            "      }" +
            "    }" +
            "    return false;" +
            "  }" +
            "  if (!tryClickLastChat()) {" +
            "    var observer = new MutationObserver(function(mutations, obs) {" +
            "      if (tryClickLastChat()) {" +
            "        obs.disconnect();" +
            "        clearInterval(fallbackInterval);" +
            "      }" +
            "    });" +
            "    observer.observe(document.body, { childList: true, subtree: true });" +
            "    var fallbackInterval = setInterval(tryClickLastChat, 1000);" +
            "    setTimeout(function() { " +
            "      observer.disconnect(); " +
            "      clearInterval(fallbackInterval); " +
            "      if (typeof Android !== 'undefined' && Android.onContinueLastChatSuccess) {" +
            "        Android.onContinueLastChatSuccess();" +
            "      }" +
            "    }, 12000);" +
            "  }" +
            "})();";

    private String lastFetchedChatsJson = "{}";
    private android.app.Dialog settingsDialog = null;
    private android.app.Dialog chatsViewerDialog = null;
    private android.app.Dialog scriptsManagerDialog = null;
    private android.app.Dialog supportDialog = null;
    private boolean isRequestingViewer = false;

    private final String DUMP_CHATS_JS = "(function() {" +
            "  function convertBlobs(obj, depth, seen) {" +
            "    depth = depth || 0;" +
            "    seen = seen || new Set();" +
            "    return new Promise(function(resolve) {" +
            "      if (!obj || depth > 20) return resolve(obj);" +
            "      if (typeof Date !== 'undefined' && obj instanceof Date) {" +
            "        return resolve(obj.toISOString());" +
            "      }" +
            "      if (typeof Blob !== 'undefined' && (obj instanceof Blob || obj instanceof File)) {" +
            "        if (!window.__duckCaptureBlobs) return resolve(null);" +
            "        try {" +
            "          let reader = new FileReader();" +
            "          reader.onloadend = function() { resolve(reader.result); };" +
            "          reader.onerror = function() { resolve(null); };" +
            "          reader.readAsDataURL(obj);" +
            "        } catch(e) { resolve(null); }" +
            "        return;" +
            "      }" +
            "      if (typeof ArrayBuffer !== 'undefined' && (obj instanceof ArrayBuffer || ArrayBuffer.isView(obj))) {"
            +
            "        if (!window.__duckCaptureBlobs) return resolve(null);" +
            "        try {" +
            "          let bytes = new Uint8Array(obj.buffer || obj);" +
            "          let blob = new Blob([bytes]);" +
            "          let reader = new FileReader();" +
            "          reader.onloadend = function() { resolve(reader.result); };" +
            "          reader.onerror = function() { resolve(null); };" +
            "          reader.readAsDataURL(blob);" +
            "        } catch(e) { resolve(null); }" +
            "        return;" +
            "      }" +
            "      if (Array.isArray(obj)) {" +
            "        if (seen.has(obj)) return resolve('[]');" +
            "        seen.add(obj);" +
            "        var promises = obj.map(function(item) { return convertBlobs(item, depth + 1, seen); });" +
            "        Promise.all(promises).then(resolve).catch(function() { resolve(obj); });" +
            "        return;" +
            "      }" +
            "      if (typeof obj === 'object') {" +
            "        if (seen.has(obj)) return resolve('{}');" +
            "        seen.add(obj);" +
            "        var keys = Object.keys(obj);" +
            "        var promises = keys.map(function(k) { return convertBlobs(obj[k], depth + 1, seen); });" +
            "        Promise.all(promises).then(function(values) {" +
            "          var newObj = {};" +
            "          keys.forEach(function(k, idx) { newObj[k] = values[idx]; });" +
            "          resolve(newObj);" +
            "        }).catch(function() { resolve(obj); });" +
            "        return;" +
            "      }" +
            "      resolve(obj);" +
            "    });" +
            "  }" +
            "  function dump() {" +
            "    let knownDbs = ['savedAIChatData', 'duck-ai-chats', 'saved-chats', 'aiChatData'];" +
            "    let getDbs = (window.indexedDB && window.indexedDB.databases) ? window.indexedDB.databases() : Promise.resolve([]);"
            +
            "    getDbs.then(async (dbs) => {" +
            "      let dbNamesSet = new Set((dbs || []).map(d => d.name).filter(Boolean));" +
            "      if (dbNamesSet.size === 0) {" +
            "        knownDbs.forEach(k => dbNamesSet.add(k));" +
            "      }" +
            "      let dbNames = Array.from(dbNamesSet);" +
            "      let result = {};" +
            "      for (let dbName of dbNames) {" +
            "        let res = await new Promise((resolve) => {" +
            "          try {" +
            "            let req = window.indexedDB.open(dbName);" +
            "            req.onerror = () => resolve(null);" +
            "            req.onsuccess = (e) => {" +
            "              let db = e.target.result;" +
            "              db.onversionchange = () => { try { db.close(); } catch(err){} };" +
            "              let storeNames = Array.from(db.objectStoreNames);" +
            "              if (storeNames.length === 0) {" +
            "                try { db.close(); } catch(err){}" +
            "                resolve(null);" +
            "                return;" +
            "              }" +
            "              let dbData = {};" +
            "              let completed = 0;" +
            "              let hasTimedOut = false;" +
            "              let timeoutTimer = setTimeout(() => {" +
            "                hasTimedOut = true;" +
            "                try { db.close(); } catch(err){}" +
            "                resolve(dbData);" +
            "              }, 15000);" +
            "              storeNames.forEach((storeName) => {" +
            "                try {" +
            "                  let tx = db.transaction(storeName, 'readonly');" +
            "                  let store = tx.objectStore(storeName);" +
            "                  let getAllReq = store.getAll();" +
            "                  getAllReq.onsuccess = async () => {" +
            "                    if (hasTimedOut) return;" +
            "                    try {" +
            "                      if (window.__duckCaptureBlobs) {" +
            "                        dbData[storeName] = await convertBlobs(getAllReq.result);" +
            "                      } else {" +
            "                        dbData[storeName] = getAllReq.result;" +
            "                      }" +
            "                    } catch(err) {" +
            "                      dbData[storeName] = getAllReq.result;" +
            "                    }" +
            "                    completed++;" +
            "                    if (completed === storeNames.length) {" +
            "                      clearTimeout(timeoutTimer);" +
            "                      try { db.close(); } catch(err){}" +
            "                      resolve(dbData);" +
            "                    }" +
            "                  };" +
            "                  getAllReq.onerror = () => {" +
            "                    if (hasTimedOut) return;" +
            "                    completed++;" +
            "                    if (completed === storeNames.length) {" +
            "                      clearTimeout(timeoutTimer);" +
            "                      try { db.close(); } catch(err){}" +
            "                      resolve(dbData);" +
            "                    }" +
            "                  };" +
            "                } catch(err) {" +
            "                  if (hasTimedOut) return;" +
            "                  completed++;" +
            "                  if (completed === storeNames.length) {" +
            "                    clearTimeout(timeoutTimer);" +
            "                    try { db.close(); } catch(e){}" +
            "                    resolve(dbData);" +
            "                  }" +
            "                }" +
            "              });" +
            "            };" +
            "          } catch(err) { resolve(null); }" +
            "        });" +
            "        if (res && Object.keys(res).length > 0) result[dbName] = res;" +
            "      }" +
            "      if (window.__duckCaptureBlobs && window.__duckImgStore && window.__duckImgStore.size > 0) {" +
            "        result['savedAIChatData'] = result['savedAIChatData'] || {};" +
            "        result['savedAIChatData']['chat-images'] = result['savedAIChatData']['chat-images'] || [];" +
            "        for (let [k, item] of window.__duckImgStore.entries()) {" +
            "          try {" +
            "            let converted = await convertBlobs(item);" +
            "            if (converted) result['savedAIChatData']['chat-images'].push(converted);" +
            "          } catch(e) {}" +
            "        }" +
            "      }" +
            "      let localData = {};" +
            "      try {" +
            "        for (let i = 0; i < localStorage.length; i++) {" +
            "          let key = localStorage.key(i);" +
            "          localData[key] = localStorage.getItem(key);" +
            "        }" +
            "      } catch(e){}" +
            "      let blobData = {};" +
            "      if (window.__duckCaptureBlobs && window.blobMap && window.blobMap instanceof Map) {" +
            "        for (let [bUrl, bObj] of window.blobMap.entries()) {" +
            "          try {" +
            "            blobData[bUrl] = await convertBlobs(bObj);" +
            "          } catch(e) {}" +
            "        }" +
            "      }" +
            "      let domImages = [];" +
            "      if (window.__duckCaptureBlobs) {" +
            "        try {" +
            "        let imgs = document.querySelectorAll('img');" +
            "        for (let i = 0; i < imgs.length; i++) {" +
            "          let img = imgs[i];" +
            "          let src = img.src || '';" +
            "          if (src) {" +
            "            try {" +
            "              if (img.naturalWidth > 30 && img.naturalHeight > 30) {" +
            "                let canvas = document.createElement('canvas');" +
            "                canvas.width = img.naturalWidth;" +
            "                canvas.height = img.naturalHeight;" +
            "                let ctx = canvas.getContext('2d');" +
            "                ctx.drawImage(img, 0, 0);" +
            "                let b64 = canvas.toDataURL('image/jpeg', 0.9);" +
            "                domImages.push({ src: src, alt: img.alt || '', dataUrl: b64 });" +
            "              } else if (src.startsWith('data:')) {" +
            "                domImages.push({ src: src, alt: img.alt || '', dataUrl: src });" +
            "              }" +
            "            } catch(e) {}" +
            "          }" +
            "        }" +
            "        } catch(e) {}" +
            "      }" +
            "      if (typeof Android !== 'undefined' && Android.onChatsFetched) {" +
            "        Android.onChatsFetched(JSON.stringify({" +
            "          indexedDB: result," +
            "          localStorage: localData," +
            "          blobMap: blobData," +
            "          domImages: domImages" +
            "        }));" +
            "      }" +
            "    }).catch(err => {" +
            "      if (typeof Android !== 'undefined' && Android.onChatsFetched) {" +
            "        Android.onChatsFetched(JSON.stringify({error: err.toString()}));" +
            "      }" +
            "    });" +
            "  }" +
            "  setTimeout(dump, 150);" +
            "})();";

    private void clearCacheData() {
        if (chatWebView != null) {
            chatWebView.clearCache(true);
        }
        Log.d(TAG, "Cache cleared.");
    }

    private Uri saveUriToTempFile(Uri uri, String extension) {
        try {
            InputStream is = getContentResolver().openInputStream(uri);
            if (is == null)
                return null;
            File tempFile = new File(getCacheDir(), "shared_file_" + System.currentTimeMillis() + extension);
            FileOutputStream fos = new FileOutputStream(tempFile);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) != -1) {
                fos.write(buffer, 0, read);
            }
            fos.flush();
            fos.close();
            is.close();
            return Uri.fromFile(tempFile);
        } catch (Exception e) {
            Log.e(TAG, "Error saving shared file to temp file", e);
            return null;
        }
    }

    protected void setActivityTheme() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setTheme(android.R.style.Theme_DeviceDefault_DayNight);
        }
    }

    protected int getLayoutResourceId() {
        return R.layout.activity_main;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        StrictMode.VmPolicy.Builder StrictBuilder = new StrictMode.VmPolicy.Builder();
        StrictMode.setVmPolicy(StrictBuilder.build());

        setActivityTheme();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            Log.e(TAG, "Uncaught error/exception intercepted. Activating Safe Mode fallback to pure duck.ai webview",
                    throwable);
            isSafeMode = true;
            runOnUiThread(() -> {
                try {
                    if (chatWebView != null) {
                        chatWebView.loadUrl("https://duck.ai/");
                    }
                } catch (Throwable ignored) {
                }
            });
        });

        setContentView(getLayoutResourceId());

        progressBar = findViewById(R.id.progressBar);
        chatWebView = findViewById(R.id.chatWebView);

        WebSettings webSettings = chatWebView.getSettings();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        }
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(true);
        webSettings.setSupportZoom(true);
        webSettings.setBuiltInZoomControls(true);
        webSettings.setDisplayZoomControls(false);
        webSettings.setAllowFileAccess(true);
        webSettings.setAllowContentAccess(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            webSettings.setMediaPlaybackRequiresUserGesture(false);
        }
        webSettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webSettings.setDatabaseEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setSaveFormData(false);
        webSettings.setGeolocationEnabled(false);

        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        if (!prefs.contains("experimental_blob_capture")) {
            boolean isExistingUser = !prefs.getAll().isEmpty()
                    || new File(getFilesDir(), "duck_chats_cache.json").exists()
                    || getDatabasePath("duck_chats.db").exists();
            prefs.edit().putBoolean("experimental_blob_capture", isExistingUser).apply();
        }
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String cached = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
                if (cached != null && !cached.equals("{}") && !cached.isEmpty()) {
                    lastFetchedChatsJson = cached;
                } else {
                    SharedPreferences p = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    String oldPrefsJson = p.getString("cached_chats_json", null);
                    if (oldPrefsJson != null && !oldPrefsJson.equals("{}") && !oldPrefsJson.isEmpty()) {
                        lastFetchedChatsJson = oldPrefsJson;
                        ChatDatabaseHelper.getInstance(MainActivity.this).saveCachedChatsJson(oldPrefsJson);
                    } else {
                        lastFetchedChatsJson = "{}";
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to load cached_chats_json in background", t);
                lastFetchedChatsJson = "{}";
            }
        });
        isPinchTextZoomEnabled = prefs.getBoolean("pinch_text_zoom", true);
        isSwipeSidebarEnabled = prefs.getBoolean("swipe_sidebar", true);
        int savedZoom = prefs.getInt("text_zoom", 100);
        currentZoomLevel = (float) savedZoom;
        webSettings.setTextZoom(isPinchTextZoomEnabled ? savedZoom : 100);

        applyProxySettings();

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(chatWebView, false);

        chatWebView.setWebViewClient(new MyWebViewClient());
        chatWebView.setWebChromeClient(new MyWebChromeClient());

        chatWebView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
            if (url.startsWith("blob:")) {
                String escapedCD = contentDisposition != null ? contentDisposition.replace("'", "\\'") : "";
                chatWebView.evaluateJavascript(
                        "(function() {" +
                                "  var url = '" + url + "';" +
                                "  var blob = window.blobMap ? window.blobMap.get(url) : null;" +
                                "  console.log('Download request for: ' + url + ' (Map found: ' + (window.blobMap !== undefined) + ')');"
                                +
                                "  if (blob) {" +
                                "    var reader = new FileReader();" +
                                "    reader.onloadend = function() {" +
                                "      Android.processBlob(reader.result, blob.type, '" + escapedCD
                                + "', window.location.href);" +
                                "    };" +
                                "    reader.readAsDataURL(blob);" +
                                "  } else {" +
                                "    console.warn('Blob not found in map, trying XHR fallback...');" +
                                "    var xhr = new XMLHttpRequest();" +
                                "    xhr.open('GET', url, true);" +
                                "    xhr.responseType = 'blob';" +
                                "    xhr.onload = function() {" +
                                "      if (this.status == 200) {" +
                                "        var reader = new FileReader();" +
                                "        reader.readAsDataURL(this.response);" +
                                "        reader.onloadend = function() {" +
                                "          Android.processBlob(reader.result, '" + mimetype + "', '" + escapedCD
                                + "', window.location.href);" +
                                "        };" +
                                "      }" +
                                "    };" +
                                "    xhr.onerror = function() { console.error('Blob fetch failed: CSP or not found'); };"
                                +
                                "    xhr.send();" +
                                "  }" +
                                "})();",
                        null);
                return;
            } else if (url.startsWith("data:")) {
                processBlob(url, mimetype, contentDisposition, url);
                return;
            }
            if (checkDownloadPermissions()) {
                promptAndStartStandardDownload(url, userAgent, contentDisposition, mimetype, contentLength);
            } else {
                pendingDownloadUrl = url;
                pendingDownloadUserAgent = userAgent;
                pendingDownloadContentDisposition = contentDisposition;
                pendingDownloadMimetype = mimetype;
                pendingDownloadContentLength = contentLength;
                isPendingBlob = false;
            }
        });

        chatWebView.addJavascriptInterface(this, "Android");

        ScaleGestureDetector scaleGestureDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    private int lastAppliedZoom = Math.round(currentZoomLevel);
                    private long lastApplyTimeMs = 0L;

                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector detector) {
                        lastAppliedZoom = Math.round(currentZoomLevel);
                        lastApplyTimeMs = 0L;
                        return true;
                    }

                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        float scale = detector.getScaleFactor();
                        currentZoomLevel = Math.max(50f, Math.min(currentZoomLevel * scale, 300f));
                        int newZoom = Math.round(currentZoomLevel);
                        long now = android.os.SystemClock.uptimeMillis();
                        if (Math.abs(newZoom - lastAppliedZoom) >= 4 && (now - lastApplyTimeMs) >= 80L) {
                            lastAppliedZoom = newZoom;
                            lastApplyTimeMs = now;
                            chatWebView.getSettings().setTextZoom(newZoom);
                        }
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector detector) {
                        int finalZoom = Math.round(currentZoomLevel);
                        if (finalZoom != lastAppliedZoom) {
                            lastAppliedZoom = finalZoom;
                            chatWebView.getSettings().setTextZoom(finalZoom);
                        }
                        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                        prefs.edit().putInt("text_zoom", finalZoom).apply();
                    }
                });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            scaleGestureDetector.setQuickScaleEnabled(false);
        }

        final float swipeThresholdPx = 72f * getResources().getDisplayMetrics().density;
        final float maxSwipeVerticalPx = 100f * getResources().getDisplayMetrics().density;
        chatWebView.setOnTouchListener(new View.OnTouchListener() {
            private float downX = 0f;
            private float downY = 0f;
            private boolean multiTouchSeen = false;

            @SuppressLint("ClickableViewAccessibility")
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getPointerCount() > 1) {
                    multiTouchSeen = true;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getX();
                        downY = event.getY();
                        multiTouchSeen = false;
                        break;
                    case MotionEvent.ACTION_UP:
                        if (isSwipeSidebarEnabled && !multiTouchSeen && !scaleGestureDetector.isInProgress()) {
                            float dx = event.getX() - downX;
                            float dy = Math.abs(event.getY() - downY);
                            if (Math.abs(dx) > swipeThresholdPx && Math.abs(dx) > dy * 1.8f && dy < maxSwipeVerticalPx) {
                                String currentUrl = chatWebView.getUrl();
                                if (currentUrl != null && (currentUrl.startsWith("https://duck.ai")
                                        || currentUrl.startsWith("https://duckduckgo.com"))) {
                                    safeEvaluateJavascript(chatWebView, dx > 0 ? OPEN_SIDEBAR_JS : CLOSE_SIDEBAR_JS);
                                }
                            }
                        }
                        break;
                }
                if (!isPinchTextZoomEnabled || isImageZoomActive) {
                    return false;
                }
                scaleGestureDetector.onTouchEvent(event);
                return event.getPointerCount() > 1 || scaleGestureDetector.isInProgress();
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, 123);
            }
        }

        boolean restored = false;
        if (savedInstanceState != null) {
            if (chatWebView.restoreState(savedInstanceState) != null) {
                restored = true;
            }
        }
        if (!restored) {
            handleIntent(getIntent(), false);
        }
        FreeDroidWarn.showWarningOnUpgrade(this, BuildConfig.VERSION_CODE);
        if (!(this instanceof ChatActivity)) {
            new Handler(Looper.getMainLooper()).postDelayed(this::maybeShowSupportPrompt, 1500);
        }
    }

    @JavascriptInterface
    public void showToast(final String message) {
        runOnUiThread(() -> {
            if (message != null && !message.isEmpty()) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public void showSoftKeyboard() {
        runOnUiThread(() -> {
            if (settingsDialog != null && settingsDialog.isShowing())
                return;
            if (supportDialog != null && supportDialog.isShowing())
                return;
            if (promptDialog != null && promptDialog.isShowing())
                return;
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing())
                return;
            if (scriptsManagerDialog != null && scriptsManagerDialog.isShowing())
                return;
            if (chatWebView != null) {
                chatWebView.requestFocus();
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(
                        Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(chatWebView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            }
        });
    }

    @JavascriptInterface
    public void requestWebViewFocus() {
        runOnUiThread(() -> {
            chatWebView.requestFocus();
            chatWebView.requestFocusFromTouch();
        });
    }

    @JavascriptInterface
    public void triggerShortcut() {
        // Safe no-op
    }

    @JavascriptInterface
    public void triggerShortcutNative() {
        // Safe no-op
    }

    @JavascriptInterface
    public void setImageZoomActive(boolean active) {
        runOnUiThread(() -> {
            isImageZoomActive = active;
        });
    }

    @JavascriptInterface
    public String getChatsJson() {
        if (lastFetchedChatsJson == null || lastFetchedChatsJson.equals("{}") || lastFetchedChatsJson.isEmpty()) {
            lastFetchedChatsJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
            if (lastFetchedChatsJson == null || lastFetchedChatsJson.equals("{}") || lastFetchedChatsJson.isEmpty()) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                lastFetchedChatsJson = prefs.getString("cached_chats_json", "{}");
            }
        }
        return lastFetchedChatsJson;
    }

    @JavascriptInterface
    public void dismissViewer() {
        runOnUiThread(() -> {
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing()) {
                chatsViewerDialog.dismiss();
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        });
    }

    @JavascriptInterface
    public void onContinueLastChatSuccess() {
        runOnUiThread(() -> pendingContinueLastChat = false);
    }

    @JavascriptInterface
    public void setSwipeEnabled(final boolean enabled) {
        // No-op
    }

    @JavascriptInterface
    public void copyToClipboard(final String text) {
        runOnUiThread(() -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("Copied Text", text);
            if (clipboard != null) {
                clipboard.setPrimaryClip(clip);
                Toast.makeText(MainActivity.this, R.string.url_copied, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @JavascriptInterface
    public String readClipboardText() {
        final java.util.concurrent.atomic.AtomicReference<String> result = new java.util.concurrent.atomic.AtomicReference<>(
                "");
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        runOnUiThread(() -> {
            try {
                String url = chatWebView != null ? chatWebView.getUrl() : null;
                if (url != null && (url.startsWith("https://duck.ai")
                        || url.startsWith("https://www.duck.ai")
                        || url.startsWith("https://duckduckgo.com")
                        || url.startsWith("https://www.duckduckgo.com"))) {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null && clipboard.hasPrimaryClip()) {
                        ClipData clip = clipboard.getPrimaryClip();
                        if (clip != null && clip.getItemCount() > 0) {
                            CharSequence text = clip.getItemAt(0).coerceToText(MainActivity.this);
                            if (text != null) {
                                result.set(text.toString());
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Failed to read clipboard", t);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(1, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return result.get();
    }

    @JavascriptInterface
    public void processBlob(String base64Data, String mimetype, String contentDisposition, String currentUrl) {
        if (checkDownloadPermissions()) {
            promptAndSaveBlob(base64Data, mimetype, contentDisposition, currentUrl);
        } else {
            isPendingBlob = true;
            pendingBlobData = base64Data;
            pendingBlobMimetype = mimetype;
            pendingBlobContentDisposition = contentDisposition;
            pendingBlobCurrentUrl = currentUrl;
        }
    }

    private interface DuckEmailCallback {
        void onResult(boolean ok, String message);
    }

    private void requestDuckEmailAlias(DuckEmailCallback callback) {
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        String token = prefs.getString("ddg_email_token", "").trim();
        if (token.isEmpty()) {
            runOnUiThread(() -> callback.onResult(false, "Please set your DuckDuckGo Email API token in Settings."));
            return;
        }
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            javax.net.ssl.HttpsURLConnection conn = null;
            try {
                java.net.URL url = new java.net.URL("https://quack.duckduckgo.com/api/email/addresses");
                int localProxyPort = LocalProxyBridge.getInstance().getLocalPort();
                if (localProxyPort > 0) {
                    java.net.Proxy proxy = new java.net.Proxy(
                            java.net.Proxy.Type.HTTP,
                            new java.net.InetSocketAddress("127.0.0.1", localProxyPort));
                    conn = (javax.net.ssl.HttpsURLConnection) url.openConnection(proxy);
                } else {
                    conn = (javax.net.ssl.HttpsURLConnection) url.openConnection();
                }
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(0);
                conn.setRequestProperty("Authorization", "Bearer " + token);
                conn.setRequestProperty("Accept", "application/json");

                int code = conn.getResponseCode();
                java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (is != null) {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                    }
                }
                if (code < 200 || code >= 300) {
                    String errMsg = (code == 401 || code == 403)
                            ? "Invalid or expired API token (HTTP " + code + ")"
                            : "Request failed (HTTP " + code + ")";
                    runOnUiThread(() -> callback.onResult(false, errMsg));
                    return;
                }
                org.json.JSONObject json = new org.json.JSONObject(sb.toString());
                String addr = json.optString("address", "").trim();
                if (addr.isEmpty()) {
                    runOnUiThread(() -> callback.onResult(false, "Empty response from DuckDuckGo."));
                    return;
                }
                if (!addr.contains("@")) {
                    addr = addr + "@duck.com";
                }
                final String finalAlias = addr;
                runOnUiThread(() -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("Duck.com Alias", finalAlias));
                    }
                    Toast.makeText(MainActivity.this, "Copied " + finalAlias + " to clipboard", Toast.LENGTH_SHORT).show();
                    callback.onResult(true, finalAlias);
                });
            } catch (Throwable t) {
                Log.e(TAG, "Error generating Duck.com alias", t);
                String msg = "Error: " + (t.getMessage() != null ? t.getMessage() : "Network failure");
                runOnUiThread(() -> callback.onResult(false, msg));
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    @JavascriptInterface
    public void generateDuckEmailAliasQuick() {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, "Generating @duck.com alias...", Toast.LENGTH_SHORT).show());
        requestDuckEmailAlias((ok, msg) -> {
            if (!ok) {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    @JavascriptInterface
    public void showSettingsDialog() {
        runOnUiThread(() -> {
            if (settingsDialog != null && settingsDialog.isShowing()) {
                settingsDialog.dismiss();
            }
            settingsDialog = new android.app.Dialog(MainActivity.this);
            settingsDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getSettingsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    org.json.JSONObject obj = new org.json.JSONObject();
                    try {
                        obj.put("use_drawer_assistant", prefs.getBoolean("use_drawer_assistant", true));
                        obj.put("show_on_lock_screen", prefs.getBoolean("show_on_lock_screen", false));
                        obj.put("use_drawer_shared", prefs.getBoolean("use_drawer_shared", true));
                        obj.put("trigger_voice_assistant", prefs.getBoolean("trigger_voice_assistant", true));
                        obj.put("continue_last_chat", prefs.getBoolean("continue_last_chat", false));
                        obj.put("auto_focus_keyboard", prefs.getBoolean("auto_focus_keyboard", false));
                        obj.put("rtl_resolver", prefs.getBoolean("rtl_resolver", false));
                        obj.put("use_new_upload", prefs.getBoolean("use_new_upload", true));
                        obj.put("pinch_text_zoom", prefs.getBoolean("pinch_text_zoom", true));
                        obj.put("swipe_sidebar", prefs.getBoolean("swipe_sidebar", true));
                        obj.put("prompt_on_launch", prefs.getBoolean("prompt_on_launch", false));
                        obj.put("ask_duck_suffix", prefs.getString("ask_duck_suffix", ""));
                        obj.put("shared_doc_suffix", prefs.getString("shared_doc_suffix", ""));
                        obj.put("proxy_enabled", prefs.getBoolean("proxy_enabled", false));
                        obj.put("proxy_type", prefs.getString("proxy_type", "socks5"));
                        obj.put("proxy_host", prefs.getString("proxy_host", ""));
                        obj.put("proxy_port", prefs.getInt("proxy_port", 1080));
                        obj.put("proxy_username", prefs.getString("proxy_username", ""));
                        obj.put("proxy_password", prefs.getString("proxy_password", ""));
                        obj.put("keep_deleted_chats", prefs.getBoolean("keep_deleted_chats", false));
                        obj.put("auto_delete_days", prefs.getInt("auto_delete_days", 0));
                        obj.put("ddg_email_token", prefs.getString("ddg_email_token", ""));
                        obj.put("ddg_email_shortcut", prefs.getBoolean("ddg_email_shortcut", false));
                        obj.put("experimental_blob_capture", prefs.getBoolean("experimental_blob_capture", false));
                    } catch (Exception e) {
                        Log.e(TAG, "Error generating settings JSON", e);
                    }
                    return obj.toString();
                }

                private void applySettingsFromJson(String jsonStr) throws org.json.JSONException {
                    org.json.JSONObject obj = new org.json.JSONObject(jsonStr);
                    boolean autoFocus = obj.optBoolean("auto_focus_keyboard", false);
                    boolean promptLaunch = obj.optBoolean("prompt_on_launch", false);
                    if (autoFocus) {
                        promptLaunch = false;
                    } else if (promptLaunch) {
                        autoFocus = false;
                    }
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    boolean oldRtl = prefs.getBoolean("rtl_resolver", false);
                    boolean newRtl = obj.optBoolean("rtl_resolver", false);
                    boolean oldPinchTextZoom = prefs.getBoolean("pinch_text_zoom", true);
                    boolean newPinchTextZoom = obj.optBoolean("pinch_text_zoom", true);
                    isPinchTextZoomEnabled = newPinchTextZoom;
                    boolean newSwipeSidebar = obj.optBoolean("swipe_sidebar", true);
                    isSwipeSidebarEnabled = newSwipeSidebar;
                    boolean oldExpBlob = prefs.getBoolean("experimental_blob_capture", false);
                    boolean newExpBlob = obj.optBoolean("experimental_blob_capture", false);
                    int oldAutoDeleteDays = prefs.getInt("auto_delete_days", 0);
                    int newAutoDeleteDays = obj.optInt("auto_delete_days", 0);
                    if (newAutoDeleteDays < 0) newAutoDeleteDays = 0;
                    boolean oldEmailShortcut = prefs.getBoolean("ddg_email_shortcut", false);
                    boolean newEmailShortcut = obj.optBoolean("ddg_email_shortcut", false);

                    boolean oldProxyEnabled = prefs.getBoolean("proxy_enabled", false);
                    String oldProxyType = prefs.getString("proxy_type", "socks5");
                    String oldProxyHost = prefs.getString("proxy_host", "");
                    int oldProxyPort = prefs.getInt("proxy_port", 1080);
                    String oldProxyUser = prefs.getString("proxy_username", "");
                    String oldProxyPass = prefs.getString("proxy_password", "");

                    boolean newProxyEnabled = obj.optBoolean("proxy_enabled", false);
                    String newProxyType = obj.optString("proxy_type", "socks5");
                    String newProxyHost = obj.optString("proxy_host", "").trim();
                    int newProxyPort = obj.optInt("proxy_port", 1080);
                    if (newProxyPort <= 0 || newProxyPort > 65535) {
                        newProxyPort = 1080;
                    }
                    String newProxyUser = obj.optString("proxy_username", "");
                    String newProxyPass = obj.optString("proxy_password", "");

                    boolean proxyChanged = newProxyEnabled != oldProxyEnabled
                            || !newProxyType.equals(oldProxyType)
                            || !newProxyHost.equals(oldProxyHost)
                            || newProxyPort != oldProxyPort
                            || !newProxyUser.equals(oldProxyUser)
                            || !newProxyPass.equals(oldProxyPass);

                    prefs.edit()
                            .putBoolean("use_drawer_assistant", obj.optBoolean("use_drawer_assistant", true))
                            .putBoolean("show_on_lock_screen", obj.optBoolean("show_on_lock_screen", false))
                            .putBoolean("use_drawer_shared", obj.optBoolean("use_drawer_shared", true))
                            .putBoolean("trigger_voice_assistant", obj.optBoolean("trigger_voice_assistant", true))
                            .putBoolean("continue_last_chat", obj.optBoolean("continue_last_chat", false))
                            .putBoolean("auto_focus_keyboard", autoFocus)
                            .putBoolean("rtl_resolver", newRtl)
                            .putBoolean("use_new_upload", obj.optBoolean("use_new_upload", true))
                            .putBoolean("pinch_text_zoom", newPinchTextZoom)
                            .putBoolean("swipe_sidebar", newSwipeSidebar)
                            .putBoolean("prompt_on_launch", promptLaunch)
                            .putString("ask_duck_suffix", obj.optString("ask_duck_suffix", ""))
                            .putString("shared_doc_suffix", obj.optString("shared_doc_suffix", ""))
                            .putBoolean("proxy_enabled", newProxyEnabled)
                            .putString("proxy_type", newProxyType)
                            .putString("proxy_host", newProxyHost)
                            .putInt("proxy_port", newProxyPort)
                            .putString("proxy_username", newProxyUser)
                            .putString("proxy_password", newProxyPass)
                            .putBoolean("keep_deleted_chats", obj.optBoolean("keep_deleted_chats", false))
                            .putInt("auto_delete_days", newAutoDeleteDays)
                            .putString("ddg_email_token", obj.optString("ddg_email_token", "").trim())
                            .putBoolean("ddg_email_shortcut", newEmailShortcut)
                            .putBoolean("experimental_blob_capture", newExpBlob)
                            .apply();
                    if (newEmailShortcut != oldEmailShortcut) {
                        android.content.ComponentName comp = new android.content.ComponentName(
                                MainActivity.this, DuckEmailProcessActivity.class);
                        getPackageManager().setComponentEnabledSetting(
                                comp,
                                newEmailShortcut
                                        ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                PackageManager.DONT_KILL_APP);
                    }
                    if (newAutoDeleteDays > 0 && newAutoDeleteDays != oldAutoDeleteDays && chatWebView != null) {
                        hasRunAutoDeleteThisSession = false;
                        runOnUiThread(() -> runAutoDeleteChatsIfNeeded(chatWebView, chatWebView.getUrl()));
                    }
                    if (newExpBlob && !oldExpBlob && chatWebView != null) {
                        runOnUiThread(() -> safeEvaluateJavascript(chatWebView, BLOB_JS));
                    }
                    if (proxyChanged) {
                        runOnUiThread(MainActivity.this::applyProxySettings);
                    }
                    if (chatWebView != null && (newRtl != oldRtl || newPinchTextZoom != oldPinchTextZoom)) {
                        runOnUiThread(() -> {
                            if (newRtl != oldRtl) {
                                if (newRtl) {
                                    safeEvaluateJavascript(chatWebView, RTL_RESOLVER_JS);
                                } else {
                                    safeEvaluateJavascript(chatWebView, RTL_CLEANUP_JS);
                                }
                            }
                            if (newPinchTextZoom != oldPinchTextZoom) {
                                if (newPinchTextZoom) {
                                    int savedZoom = prefs.getInt("text_zoom", 100);
                                    currentZoomLevel = (float) savedZoom;
                                    chatWebView.getSettings().setTextZoom(savedZoom);
                                } else {
                                    chatWebView.getSettings().setTextZoom(100);
                                    safeEvaluateJavascript(chatWebView, ENABLE_BROWSER_ZOOM_JS);
                                }
                            }
                        });
                    }
                }

                @JavascriptInterface
                public void saveSettings(String jsonStr) {
                    try {
                        applySettingsFromJson(jsonStr);
                        runOnUiThread(() -> {
                            if (settingsDialog != null) {
                                settingsDialog.dismiss();
                            }
                            Toast.makeText(MainActivity.this, "Settings saved successfully", Toast.LENGTH_SHORT).show();
                        });
                    } catch (Exception e) {
                        Log.e(TAG, "Error saving settings", e);
                    }
                }

                @JavascriptInterface
                public void saveSettingsAuto(String jsonStr) {
                    try {
                        applySettingsFromJson(jsonStr);
                    } catch (Exception e) {
                        Log.e(TAG, "Error auto-saving settings", e);
                    }
                }

                @JavascriptInterface
                public void dismissSettings() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void openChatsViewer() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        fetchChatsAndShowViewer();
                    });
                }

                @JavascriptInterface
                public void exportAllChats(String format) {
                    exportAllSavedChats(format);
                }

                @JavascriptInterface
                public void generateDuckEmailAlias() {
                    requestDuckEmailAlias((ok, msg) -> webView.evaluateJavascript(
                            "if(window.onDuckEmailAliasResult)onDuckEmailAliasResult(" + ok + ","
                                    + org.json.JSONObject.quote(msg) + ");",
                            null));
                }

                @JavascriptInterface
                public void openDuckEmailWeb() {
                    runOnUiThread(() -> {
                        try {
                            Intent browserProbe = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"));
                            android.content.pm.ResolveInfo defaultBrowser = getPackageManager().resolveActivity(
                                    browserProbe, PackageManager.MATCH_DEFAULT_ONLY);
                            Intent emailIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/email"));
                            if (defaultBrowser != null && defaultBrowser.activityInfo != null
                                    && !getPackageName().equals(defaultBrowser.activityInfo.packageName)
                                    && !"android".equals(defaultBrowser.activityInfo.packageName)) {
                                emailIntent.setPackage(defaultBrowser.activityInfo.packageName);
                            } else {
                                java.util.List<android.content.pm.ResolveInfo> browsers = getPackageManager()
                                        .queryIntentActivities(browserProbe, PackageManager.MATCH_ALL);
                                for (android.content.pm.ResolveInfo ri : browsers) {
                                    if (ri.activityInfo != null && !getPackageName().equals(ri.activityInfo.packageName)) {
                                        emailIntent.setPackage(ri.activityInfo.packageName);
                                        break;
                                    }
                                }
                            }
                            startActivity(emailIntent);
                        } catch (Throwable t) {
                            Log.e(TAG, "Error opening DuckDuckGo Email in browser", t);
                            Toast.makeText(MainActivity.this, "No browser found", Toast.LENGTH_SHORT).show();
                        }
                    });
                }

                @JavascriptInterface
                public void openScriptsManager() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        showScriptsManagerDialog();
                    });
                }

                @JavascriptInterface
                public void openSupportPage() {
                    runOnUiThread(() -> {
                        if (settingsDialog != null) {
                            settingsDialog.dismiss();
                        }
                        showSupportDialog();
                    });
                }
            }, "AndroidSettings");

            webView.loadUrl("file:///android_asset/settings.html");

            settingsDialog.setContentView(webView);
            settingsDialog.show();

            Window window = settingsDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    @JavascriptInterface
    public void onChatsFetched(String jsonStr) {
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            if (jsonStr == null || jsonStr.isEmpty() || jsonStr.equals("{}")) {
                if (isRequestingViewer) {
                    isRequestingViewer = false;
                    runOnUiThread(this::showChatsViewerDialog);
                }
                return;
            }
            try {
                org.json.JSONObject obj = new org.json.JSONObject(jsonStr);
                if (obj.has("error")) {
                    Log.w(TAG, "Fetched chats root contains error, skipping overwrite: " + obj.getString("error"));
                    if (isRequestingViewer) {
                        isRequestingViewer = false;
                        runOnUiThread(this::showChatsViewerDialog);
                    }
                    return;
                }
            } catch (Throwable e) {
                Log.w(TAG, "Fetched chats could not be parsed or caused OutOfMemoryError, skipping overwrite", e);
                if (isRequestingViewer) {
                    isRequestingViewer = false;
                    runOnUiThread(this::showChatsViewerDialog);
                }
                return;
            }
            String finalJsonStr = jsonStr;
            try {
                org.json.JSONObject newObj = new org.json.JSONObject(jsonStr);
                String oldJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
                if (oldJson != null && !oldJson.isEmpty() && !oldJson.equals("{}")) {
                    try {
                        org.json.JSONObject oldObj = new org.json.JSONObject(oldJson);

                        // Merge blobMap
                        org.json.JSONObject oldBlobMap = oldObj.optJSONObject("blobMap");
                        org.json.JSONObject newBlobMap = newObj.optJSONObject("blobMap");
                        if (oldBlobMap != null) {
                            if (newBlobMap == null) {
                                newObj.put("blobMap", oldBlobMap);
                            } else {
                                java.util.Iterator<String> keys = oldBlobMap.keys();
                                while (keys.hasNext()) {
                                    String k = keys.next();
                                    if (!newBlobMap.has(k)) {
                                        newBlobMap.put(k, oldBlobMap.get(k));
                                    }
                                }
                            }
                        }

                        // Merge domImages
                        org.json.JSONArray oldDomImgs = oldObj.optJSONArray("domImages");
                        org.json.JSONArray newDomImgs = newObj.optJSONArray("domImages");
                        if (oldDomImgs != null && oldDomImgs.length() > 0) {
                            if (newDomImgs == null) {
                                newObj.put("domImages", oldDomImgs);
                            } else {
                                java.util.Set<String> existingSrcs = new java.util.HashSet<>();
                                for (int i = 0; i < newDomImgs.length(); i++) {
                                    org.json.JSONObject item = newDomImgs.optJSONObject(i);
                                    if (item != null && item.has("src")) {
                                        existingSrcs.add(item.optString("src"));
                                    }
                                }
                                for (int i = 0; i < oldDomImgs.length(); i++) {
                                    org.json.JSONObject item = oldDomImgs.optJSONObject(i);
                                    if (item != null) {
                                        String src = item.optString("src");
                                        if (src == null || !existingSrcs.contains(src)) {
                                            newDomImgs.put(item);
                                            if (src != null)
                                                existingSrcs.add(src);
                                        }
                                    }
                                }
                            }
                        }

                        // Merge indexedDB (when keep_deleted_chats is on, never lose previous chats on partial dumps;
                        // when off, mirror Duck.ai's current indexedDB so deleted chats are also removed)
                        boolean keepDeletedChats = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE)
                                .getBoolean("keep_deleted_chats", false);
                        org.json.JSONObject oldIdb = oldObj.optJSONObject("indexedDB");
                        org.json.JSONObject newIdb = newObj.optJSONObject("indexedDB");
                        if (oldIdb != null && (keepDeletedChats || newIdb == null || newIdb.length() == 0)) {
                            if (newIdb == null) {
                                newObj.put("indexedDB", oldIdb);
                            } else {
                                java.util.Iterator<String> dbNames = oldIdb.keys();
                                while (dbNames.hasNext()) {
                                    String dbName = dbNames.next();
                                    org.json.JSONObject oldStores = oldIdb.optJSONObject(dbName);
                                    org.json.JSONObject newStores = newIdb.optJSONObject(dbName);
                                    if (oldStores != null) {
                                        if (newStores == null) {
                                            newIdb.put(dbName, oldStores);
                                        } else {
                                            java.util.Iterator<String> storeNames = oldStores.keys();
                                            while (storeNames.hasNext()) {
                                                String sName = storeNames.next();
                                                org.json.JSONArray oldItems = oldStores.optJSONArray(sName);
                                                org.json.JSONArray newItems = newStores.optJSONArray(sName);
                                                if (oldItems != null && oldItems.length() > 0) {
                                                    if (newItems == null) {
                                                        newStores.put(sName, oldItems);
                                                    } else {
                                                        java.util.Map<String, org.json.JSONObject> itemMap = new java.util.LinkedHashMap<>();
                                                        for (int i = 0; i < oldItems.length(); i++) {
                                                            org.json.JSONObject it = oldItems.optJSONObject(i);
                                                            if (it != null) {
                                                                String key = it.optString("chatId",
                                                                        it.optString("uuid", it.optString("id", it
                                                                                .optString("key", String.valueOf(i)))));
                                                                itemMap.put(key, it);
                                                            }
                                                        }
                                                        for (int i = 0; i < newItems.length(); i++) {
                                                            org.json.JSONObject it = newItems.optJSONObject(i);
                                                            if (it != null) {
                                                                String key = it.optString("chatId",
                                                                        it.optString("uuid", it.optString("id", it
                                                                                .optString("key", String.valueOf(i)))));
                                                                itemMap.put(key, it);
                                                            }
                                                        }
                                                        org.json.JSONArray mergedArr = new org.json.JSONArray();
                                                        for (org.json.JSONObject it : itemMap.values()) {
                                                            mergedArr.put(it);
                                                        }
                                                        newStores.put(sName, mergedArr);
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignore) {
                    }
                }
                finalJsonStr = newObj.toString();
            } catch (Throwable e) {
                Log.w(TAG, "Fetched chats merge error", e);
            }
            lastFetchedChatsJson = finalJsonStr;
            ChatDatabaseHelper.getInstance(MainActivity.this).saveCachedChatsJson(finalJsonStr);
            if (isRequestingViewer || (chatsViewerDialog != null && chatsViewerDialog.isShowing())) {
                isRequestingViewer = false;
                runOnUiThread(this::showChatsViewerDialog);
            }
        });
    }

    private void evaluateDumpChatsJs() {
        if (chatWebView == null)
            return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        boolean captureBlobs = prefs.getBoolean("experimental_blob_capture", false);
        chatWebView.evaluateJavascript("window.__duckCaptureBlobs = " + captureBlobs + ";" + DUMP_CHATS_JS, null);
    }

    private void fetchChatsAndShowViewer() {
        runOnUiThread(() -> {
            isRequestingViewer = true;
            String currentUrl = chatWebView.getUrl();
            if (currentUrl != null
                    && (currentUrl.startsWith("https://duck.ai") || currentUrl.startsWith("https://duckduckgo.com"))) {
                evaluateDumpChatsJs();
            } else {
                showChatsViewerDialog();
            }
        });
    }

    private void showChatsViewerDialog() {
        runOnUiThread(() -> {
            if (chatsViewerDialog != null && chatsViewerDialog.isShowing()) {
                chatsViewerDialog.dismiss();
            }
            chatsViewerDialog = new android.app.Dialog(MainActivity.this);
            chatsViewerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getChatsJson() {
                    return lastFetchedChatsJson;
                }

                @JavascriptInterface
                public void openSettings() {
                    runOnUiThread(() -> {
                        if (chatsViewerDialog != null) {
                            chatsViewerDialog.dismiss();
                        }
                        showSettingsDialog();
                    });
                }

                @JavascriptInterface
                public void exportSingleChatMarkdown(String filename, String markdown) {
                    exportSingleSavedChat(filename, markdown);
                }

                @JavascriptInterface
                public void dismissViewer() {
                    runOnUiThread(() -> {
                        if (chatsViewerDialog != null) {
                            chatsViewerDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void copyToClipboard(String text) {
                    runOnUiThread(() -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        ClipData clip = ClipData.newPlainText("Copied JSON", text);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(clip);
                            Toast.makeText(MainActivity.this, "Copied debug info to clipboard!", Toast.LENGTH_SHORT)
                                    .show();
                        }
                    });
                }

                @JavascriptInterface
                public void processBlob(String base64Data, String mimetype, String contentDisposition,
                        String currentUrl) {
                    MainActivity.this.processBlob(base64Data, mimetype, contentDisposition, currentUrl);
                }
            }, "AndroidChatsViewer");

            webView.loadUrl("file:///android_asset/chats_viewer.html");
            chatsViewerDialog.setContentView(webView);
            chatsViewerDialog.show();

            Window window = chatsViewerDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    private Uri saveBytesToDownloads(String filename, String mimetype, byte[] bytes) throws java.io.IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimetype);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + File.separator + "duck.ai");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(bytes);
                }
            }
            return uri;
        } else {
            File dir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "duck.ai");
            if (!dir.exists()) dir.mkdirs();
            File file = new File(dir, filename);
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            MediaScannerConnection.scanFile(MainActivity.this,
                    new String[] { file.getAbsolutePath() }, new String[] { mimetype }, null);
            return Uri.fromFile(file);
        }
    }

    private void exportSingleSavedChat(String desiredFilename, String markdown) {
        if (markdown == null || markdown.isEmpty()) return;
        if (!checkDownloadPermissions()) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "Storage permission required to export chat", Toast.LENGTH_SHORT).show());
            return;
        }
        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String filename = resolveUniqueDownloadFilename(desiredFilename);
                byte[] bytes = markdown.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                Uri finalUri = saveBytesToDownloads(filename, "text/markdown", bytes);
                runOnUiThread(() -> {
                    if (finalUri != null) {
                        Toast.makeText(MainActivity.this,
                                "Saved to Downloads/duck.ai/" + filename,
                                Toast.LENGTH_SHORT).show();
                        showDownloadNotification(filename, "text/markdown", finalUri);
                    }
                });
            } catch (Throwable t) {
                Log.e(TAG, "Failed to export single chat", t);
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Export failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private java.util.List<org.json.JSONObject> extractCleanChatsFromDump(String cachedJson) throws org.json.JSONException {
        java.util.Map<String, org.json.JSONObject> byId = new java.util.LinkedHashMap<>();
        org.json.JSONObject root = new org.json.JSONObject(cachedJson);
        org.json.JSONObject idb = root.optJSONObject("indexedDB");
        if (idb != null) {
            java.util.Iterator<String> dbNames = idb.keys();
            while (dbNames.hasNext()) {
                org.json.JSONObject stores = idb.optJSONObject(dbNames.next());
                if (stores == null) continue;
                java.util.Iterator<String> storeNames = stores.keys();
                while (storeNames.hasNext()) {
                    String sName = storeNames.next();
                    if ("chat-images".equals(sName)) continue;
                    org.json.JSONArray items = stores.optJSONArray(sName);
                    if (items == null) continue;
                    for (int i = 0; i < items.length(); i++) {
                        org.json.JSONObject raw = items.optJSONObject(i);
                        if (raw == null) continue;
                        org.json.JSONObject chat = raw;
                        org.json.JSONArray msgs = chat.optJSONArray("messages");
                        if (msgs == null && chat.optJSONObject("value") != null) {
                            chat = chat.optJSONObject("value");
                            msgs = chat.optJSONArray("messages");
                        }
                        if (msgs == null) continue;

                        String id = chat.optString("chatId",
                                chat.optString("uuid", chat.optString("id", chat.optString("key", "chat_" + byId.size()))));
                        org.json.JSONObject clean = new org.json.JSONObject();
                        clean.put("id", id);
                        clean.put("title", chat.optString("title", "Untitled Chat").replaceAll("[\\r\\n]+", " ").trim());
                        clean.put("model", chat.optString("model", "Duck.ai Model"));
                        Object createdAt = chat.has("lastModified") ? chat.opt("lastModified")
                                : (chat.has("updatedAt") ? chat.opt("updatedAt") : chat.opt("createdAt"));
                        if (createdAt != null) clean.put("createdAt", createdAt);
                        clean.put("messages", msgs);
                        byId.put(id, clean);
                    }
                }
            }
        }
        return new java.util.ArrayList<>(byId.values());
    }

    private String extractPartsText(org.json.JSONArray parts) {
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            Object item = parts.opt(i);
            if (item == null || item == org.json.JSONObject.NULL) continue;
            String piece = "";
            if (item instanceof String) {
                piece = (String) item;
            } else if (item instanceof org.json.JSONObject) {
                org.json.JSONObject p = (org.json.JSONObject) item;
                String type = p.optString("type", "");
                if ("file".equals(type) || "document".equals(type) || "attachment".equals(type)
                        || p.has("fileName") || p.has("file")) {
                    String fName = p.optString("fileName", p.optString("name",
                            p.optJSONObject("file") != null ? p.optJSONObject("file").optString("name", "Document")
                                    : p.optString("title", "Document")));
                    piece = p.optString("text", p.optString("content", "📎 [Attached: " + fName + "]"));
                } else {
                    piece = p.optString("text", p.optString("content", p.optString("value", p.optString("delta", ""))));
                }
            }
            if (!piece.isEmpty()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(piece);
            }
        }
        return sb.toString();
    }

    private String extractMessageTextForExport(org.json.JSONObject msg) {
        if (msg == null) return "";
        String partsText = extractPartsText(msg.optJSONArray("parts"));
        if (!partsText.isEmpty()) return partsText;

        String[] keys = new String[] { "content", "message", "text", "body", "value", "prompt", "response", "reply", "answer", "query" };
        for (String key : keys) {
            if (!msg.has(key) || msg.isNull(key)) continue;
            Object val = msg.opt(key);
            if (val instanceof String) {
                String s = (String) val;
                if (!s.isEmpty()) return s;
            } else if (val instanceof org.json.JSONObject) {
                org.json.JSONObject obj = (org.json.JSONObject) val;
                String nestedParts = extractPartsText(obj.optJSONArray("parts"));
                if (!nestedParts.isEmpty()) return nestedParts;
                String nested = obj.optString("text", obj.optString("content", obj.optString("message", obj.optString("value", ""))));
                if (!nested.isEmpty()) return nested;
                if (obj.has("fileName")) return "📎 [Attached: " + obj.optString("fileName") + "]";
            } else if (val instanceof org.json.JSONArray) {
                String arrText = extractPartsText((org.json.JSONArray) val);
                if (!arrText.isEmpty()) return arrText;
            }
        }
        return "";
    }

    private boolean isUserRoleForExport(org.json.JSONObject msg) {
        if (msg == null) return false;
        String raw = msg.optString("role", msg.optString("sender", msg.optString("type", ""))).toLowerCase(Locale.US);
        return "user".equals(raw) || "human".equals(raw) || "client".equals(raw) || "me".equals(raw);
    }

    private String normalizeMarkdownMath(String text) {
        if (text == null || text.isEmpty()) return "";
        java.util.regex.Pattern codePattern = java.util.regex.Pattern.compile("(```[\\s\\S]*?```|`[^`\\n]+`)");
        java.util.regex.Matcher matcher = codePattern.matcher(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            out.append(convertLatexDelimiters(text.substring(last, matcher.start())));
            out.append(matcher.group());
            last = matcher.end();
        }
        out.append(convertLatexDelimiters(text.substring(last)));
        return out.toString();
    }

    private String convertLatexDelimiters(String segment) {
        if (segment.isEmpty()) return segment;
        segment = segment.replaceAll("\\\\\\[([\\s\\S]*?)\\\\\\]", "\n\\$\\$\n$1\n\\$\\$\n");
        segment = segment.replaceAll("\\\\\\(([\\s\\S]*?)\\\\\\)", "\\$$1\\$");
        return segment;
    }

    private String formatExportDate(String rawDate) {
        if (rawDate == null || rawDate.isEmpty()) return "";
        try {
            long ts = Long.parseLong(rawDate);
            if (ts > 0) {
                if (ts < 100000000000L) ts *= 1000L;
                return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ts));
            }
        } catch (NumberFormatException ignored) {
        }
        return rawDate;
    }

    private void exportAllSavedChats(String format) {
        final boolean isZip = "zip".equalsIgnoreCase(format) || "md".equalsIgnoreCase(format) || "markdown".equalsIgnoreCase(format);
        final String ext = isZip ? ".zip" : ".json";
        final String mimetype = isZip ? "application/zip" : "application/json";
        final String timestamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(new Date());
        final String desiredName = "duckassist_chats_" + timestamp + ext;

        if (!checkDownloadPermissions()) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "Storage permission required to export chats", Toast.LENGTH_SHORT).show());
            return;
        }

        java.util.concurrent.Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String cachedJson = ChatDatabaseHelper.getInstance(MainActivity.this).getCachedChatsJson();
                if (cachedJson == null || cachedJson.isEmpty() || cachedJson.equals("{}")) {
                    cachedJson = lastFetchedChatsJson;
                }
                if (cachedJson == null || cachedJson.isEmpty() || cachedJson.equals("{}")) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "No saved chats to export", Toast.LENGTH_SHORT).show());
                    return;
                }

                java.util.List<org.json.JSONObject> chats = extractCleanChatsFromDump(cachedJson);
                if (chats.isEmpty()) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "No saved chats to export", Toast.LENGTH_SHORT).show());
                    return;
                }

                byte[] bytes;
                if (isZip) {
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    java.util.Set<String> usedNames = new java.util.HashSet<>();
                    try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(baos)) {
                        for (int idx = 0; idx < chats.size(); idx++) {
                            org.json.JSONObject chat = chats.get(idx);
                            String title = chat.optString("title", "Untitled Chat");
                            String model = chat.optString("model", "Duck.ai Model");
                            String createdAt = formatExportDate(chat.optString("createdAt", ""));
                            StringBuilder md = new StringBuilder();
                            md.append("# ").append(title).append("\n");
                            md.append("*Model: ").append(model);
                            if (!createdAt.isEmpty()) md.append(" • ").append(createdAt);
                            md.append("*\n\n");

                            org.json.JSONArray msgs = chat.optJSONArray("messages");
                            if (msgs != null) {
                                for (int m = 0; m < msgs.length(); m++) {
                                    org.json.JSONObject msg = msgs.optJSONObject(m);
                                    if (msg == null) continue;
                                    String label = isUserRoleForExport(msg) ? "**User:**" : "**Assistant:**";
                                    String txt = normalizeMarkdownMath(extractMessageTextForExport(msg));
                                    if (!txt.isEmpty()) {
                                        md.append(label).append("\n\n").append(txt).append("\n\n");
                                    }
                                }
                            }

                            String baseName = title.replaceAll("[^a-zA-Z0-9._-]+", "_").replaceAll("^_+|_+$", "");
                            if (baseName.isEmpty()) baseName = "chat_" + (idx + 1);
                            if (baseName.length() > 60) baseName = baseName.substring(0, 60);
                            String entryName = baseName + ".md";
                            int dup = 1;
                            while (!usedNames.add(entryName.toLowerCase(Locale.US))) {
                                entryName = baseName + "_" + (++dup) + ".md";
                            }
                            zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
                            zos.write(md.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                            zos.closeEntry();
                        }
                    }
                    bytes = baos.toByteArray();
                } else {
                    org.json.JSONObject exportObj = new org.json.JSONObject();
                    exportObj.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(new Date()));
                    exportObj.put("count", chats.size());
                    exportObj.put("chats", new org.json.JSONArray(chats));
                    bytes = exportObj.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }

                String filename = resolveUniqueDownloadFilename(desiredName);
                Uri finalUri = saveBytesToDownloads(filename, mimetype, bytes);
                final int count = chats.size();
                runOnUiThread(() -> {
                    if (finalUri != null) {
                        Toast.makeText(MainActivity.this,
                                "Exported " + count + " chats to Downloads/duck.ai/" + filename,
                                Toast.LENGTH_LONG).show();
                        showDownloadNotification(filename, mimetype, finalUri);
                    }
                });
            } catch (Throwable t) {
                Log.e(TAG, "Failed to export all chats", t);
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Export failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private final String DEFAULT_SAMPLE_USER_SCRIPT = "// ==UserScript==\n" +
            "// @name         Duck.ai Ultra Clean Unified\n" +
            "// @namespace    http://tampermonkey.net/\n" +
            "// @version      8.1\n" +
            "// @description  Unified, clean split-screen with centered items and coordinated floating buttons.\n" +
            "// @author       iJahangard (https://github.com/iJahangard)\n" +
            "// @match        *://*.duck.ai/*\n" +
            "// @match        *://*.duckduckgo.com/*\n" +
            "// @run-at       document-idle\n" +
            "// @grant        GM_addStyle\n" +
            "// ==/UserScript==\n" +
            "\n" +
            "(function() {\n" +
            "    'use strict';\n" +
            "\n" +
            "    GM_addStyle(`\n" +
            "        /* Main Container */\n" +
            "        .duck-main-box {\n" +
            "            position: relative !important;\n" +
            "            width: 100% !important;\n" +
            "            max-width: 100% !important;\n" +
            "            padding: 0 46px 0 0 !important;\n" +
            "            margin-bottom: -6px !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-ta-row {\n" +
            "            width: 100% !important;\n" +
            "            margin: 0 !important;\n" +
            "            padding: 0 !important;\n" +
            "            display: block !important;\n" +
            "        }\n" +
            "\n" +
            "        textarea[name=\"user-prompt\"] {\n" +
            "            width: 100% !important;\n" +
            "            min-height: 40px !important;\n" +
            "            max-height: 160px !important;\n" +
            "            border-radius: 18px !important;\n" +
            "            padding: 10px 15px !important;\n" +
            "            margin: 0 !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            line-height: 1.4 !important;\n" +
            "        }\n" +
            "\n" +
            "        /* Floating buttons */\n" +
            "        .duck-fab-btn, .duck-fab-4 {\n" +
            "            position: absolute !important;\n" +
            "            right: 0px !important;\n" +
            "            width: 38px !important;\n" +
            "            height: 38px !important;\n" +
            "            border-radius: 50% !important;\n" +
            "            display: flex !important;\n" +
            "            justify-content: center !important;\n" +
            "            align-items: center !important;\n" +
            "            z-index: 10 !important;\n" +
            "            transition: transform 0.2s ease, filter 0.2s ease !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-fab-btn {\n" +
            "            background-color: var(--dynamic-send-bg, #3b82f6) !important;\n" +
            "            color: var(--dynamic-send-color, #ffffff) !important;\n" +
            "        }\n" +
            "        .duck-fab-btn svg { color: #ffffff !important; }\n" +
            "        .duck-fab-btn:hover, .duck-send-btn:hover, .duck-stop-btn:hover {\n" +
            "            transform: scale(0.9) !important;\n" +
            "            filter: brightness(1.2) !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-fab-4 { bottom: 160px !important; padding: 0 !important; justify-content: right !important; }\n"
            +
            "        .duck-fab-1 { bottom: 120px !important; }\n" +
            "        .duck-fab-2 { bottom: 80px !important; }\n" +
            "        .duck-fab-3 { bottom: 40px !important; }\n" +
            "\n" +
            "        .duck-send-btn, .duck-stop-btn {\n" +
            "            position: absolute !important;\n" +
            "            right: 0px !important;\n" +
            "            bottom: -12px !important;\n" +
            "            width: 40px !important;\n" +
            "            height: 40px !important;\n" +
            "            border-radius: 50% !important;\n" +
            "            display: flex !important;\n" +
            "            justify-content: center !important;\n" +
            "            align-items: center !important;\n" +
            "            z-index: 10 !important;\n" +
            "            transition: transform 0.2s ease, filter 0.2s ease !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            margin: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .duck-stop-btn { background-color: #E60023 !important; }\n" +
            "        .duck-stop-btn svg { color: #ffffff !important; }\n" +
            "\n" +
            "        .duck-send-btn { background-color: #DE5833 !important; }\n" +
            "        .duck-send-btn svg { color: #ffffff !important; }\n" +
            "\n" +
            "        [data-testid=\"duckai-top-toolbar\"],\n" +
            "        [data-testid=\"duckai-top-toolbar\"] > div {\n" +
            "            height: 36px !important;\n" +
            "            min-height: 38px !important;\n" +
            "            max-height: 38px !important;\n" +
            "            box-sizing: border-box !important;\n" +
            "            align-items: right !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV, .WylRI_oUZA16s0qnjS1p {\n" +
            "            width: 100% !important;\n" +
            "            display: flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            flex-wrap: nowrap !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            text-align: center !important;\n" +
            "            gap: 8px !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV > .pjSWjOTlZyJAUFYWwJd7,\n" +
            "        .WylRI_oUZA16s0qnjS1p > .pjSWjOTlZyJAUFYWwJd7,\n" +
            "        .WylRI_oUZA16s0qnjS1p .PLoPNq8ZrjT3PBQhCQ4Q,\n" +
            "        .WylRI_oUZA16s0qnjS1p .sVQf5w9mw0rZOdrXmKsG,\n" +
            "        .WylRI_oUZA16s0qnjS1p [data-testid=\"feedback-prompt\"] {\n" +
            "            background-color: transparent !important;\n" +
            "            width: auto !important;\n" +
            "            margin: 0 !important;\n" +
            "            display: flex !important;\n" +
            "            flex: 0 0 auto !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "        }\n" +
            "\n" +
            "        .TmiyHFYeTH6BRfiFO5eV button, .WylRI_oUZA16s0qnjS1p button {\n" +
            "            float: none !important;\n" +
            "            display: inline-flex !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            margin: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .WylRI_oUZA16s0qnjS1p button i, .WylRI_oUZA16s0qnjS1p button svg {\n" +
            "            display: block !important;\n" +
            "            margin: 0 !important;\n" +
            "            flex-shrink: 0 !important;\n" +
            "        }\n" +
            "\n" +
            "        .WylRI_oUZA16s0qnjS1p .sVQf5w9mw0rZOdrXmKsG > .pjSWjOTlZyJAUFYWwJd7 {\n" +
            "            margin: 0 4px !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY {\n" +
            "            width: 80% !important;\n" +
            "            display: flex !important;\n" +
            "            margin-top: 20px !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            text-align: center !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY > .BB8BdTLAPMS9cAdduzJV {\n" +
            "            background-color: transparent !important;\n" +
            "            display: flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            flex-wrap: nowrap !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            gap: 8px !important;\n" +
            "            width: auto !important;\n" +
            "            margin: 0 auto !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY button {\n" +
            "            height: 40px !important;\n" +
            "            margin-right: 46px !important;\n" +
            "            display: inline-flex !important;\n" +
            "            flex-direction: row !important;\n" +
            "            align-items: center !important;\n" +
            "            justify-content: center !important;\n" +
            "            flex: 0 0 auto !important;\n" +
            "            white-space: nowrap !important;\n" +
            "            float: none !important;\n" +
            "        }\n" +
            "\n" +
            "        .DRAot9rDvc5ggNSzK6hY button svg {\n" +
            "            display: inline-block !important;\n" +
            "            width: 16px !important;\n" +
            "            height: 16px !important;\n" +
            "            margin-right: 8px !important;\n" +
            "            vertical-align: middle !important;\n" +
            "        }\n" +
            "    `);\n" +
            "\n" +
            "    function getCommonAncestor(node1, node2) {\n" +
            "        let parents = [];\n" +
            "        let current = node1;\n" +
            "        while (current) {\n" +
            "            parents.push(current);\n" +
            "            current = current.parentElement;\n" +
            "        }\n" +
            "        current = node2;\n" +
            "        while (current) {\n" +
            "            if (parents.includes(current)) return current;\n" +
            "            current = current.parentElement;\n" +
            "        }\n" +
            "        return null;\n" +
            "    }\n" +
            "\n" +
            "    function syncSendButtonStyles() {\n" +
            "        const sendBtn = document.querySelector('button[aria-label=\"Send\"]');\n" +
            "        if (sendBtn) {\n" +
            "            const computedStyle = window.getComputedStyle(sendBtn);\n" +
            "            const bgColor = computedStyle.backgroundColor;\n" +
            "            if (bgColor !== 'rgba(0, 0, 0, 0)' && bgColor !== 'transparent') {\n" +
            "                document.documentElement.style.setProperty('--dynamic-send-bg', bgColor);\n" +
            "                const rgb = bgColor.match(/\\d+/g);\n" +
            "                if (rgb && rgb.length >= 3) {\n" +
            "                    const r = parseInt(rgb[0]);\n" +
            "                    const g = parseInt(rgb[1]);\n" +
            "                    const b = parseInt(rgb[2]);\n" +
            "                    const yiq = ((r * 299) + (g * 587) + (b * 114)) / 1000;\n" +
            "                    const textColor = yiq >= 128 ? '#000000' : '#ffffff';\n" +
            "                    document.documentElement.style.setProperty('--dynamic-send-color', textColor);\n" +
            "                }\n" +
            "            }\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    function optimizeLayout() {\n" +
            "        const textarea = document.querySelector('textarea[name=\"user-prompt\"]');\n" +
            "        const sendBtn = document.querySelector('button[aria-label=\"Send\"]');\n" +
            "        const stopBtn = document.querySelector('button[aria-label=\"Stop generating\"]');\n" +
            "        if (textarea && (sendBtn || stopBtn)) {\n" +
            "            const activeActionBtn = sendBtn || stopBtn;\n" +
            "            const mainBox = getCommonAncestor(textarea, activeActionBtn);\n" +
            "            if (mainBox) {\n" +
            "                mainBox.classList.add('duck-main-box');\n" +
            "                Array.from(mainBox.children).forEach(child => {\n" +
            "                    if (child.contains(textarea)) child.classList.add('duck-ta-row');\n" +
            "                    if (child.contains(activeActionBtn)) child.classList.add('duck-tb-row');\n" +
            "                });\n" +
            "            }\n" +
            "            const mapWrapper = (selector, classNames) => {\n" +
            "                const btn = document.querySelector(selector);\n" +
            "                if (btn && btn.parentElement) {\n" +
            "                    classNames.split(' ').forEach(cls => btn.parentElement.classList.add(cls));\n" +
            "                }\n" +
            "            };\n" +
            "            mapWrapper('button[data-testid=\"duckai-attach-button\"]', 'duck-fab-btn duck-fab-1');\n" +
            "            mapWrapper('button[data-testid=\"duckai-tools-button\"]', 'duck-fab-btn duck-fab-2');\n" +
            "            mapWrapper('button[data-testid=\"duckai-reasoning-button\"]', 'duck-fab-btn duck-fab-3');\n" +
            "            mapWrapper('button[data-testid=\"model-picker-button\"]', 'duck-fab-4');\n" +
            "            mapWrapper('button[aria-label=\"Send\"]', 'duck-send-btn');\n" +
            "            mapWrapper('button[aria-label=\"Stop generating\"]', 'duck-stop-btn');\n" +
            "            syncSendButtonStyles();\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    function setupAutoGrow() {\n" +
            "        const textarea = document.querySelector('textarea[name=\"user-prompt\"]');\n" +
            "        if (textarea && !textarea.dataset.autogrow) {\n" +
            "            textarea.dataset.autogrow = \"true\";\n" +
            "            const resize = () => {\n" +
            "                textarea.style.height = '48px';\n" +
            "                textarea.style.height = Math.min(textarea.scrollHeight, 150) + 'px';\n" +
            "            };\n" +
            "            textarea.addEventListener('input', resize);\n" +
            "            resize();\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    const observer = new MutationObserver(() => {\n" +
            "        optimizeLayout();\n" +
            "        setupAutoGrow();\n" +
            "    });\n" +
            "    if (document.body) {\n" +
            "        observer.observe(document.body, { childList: true, subtree: true });\n" +
            "    }\n" +
            "})();";

    private void showScriptsManagerDialog() {
        runOnUiThread(() -> {
            if (scriptsManagerDialog != null && scriptsManagerDialog.isShowing()) {
                scriptsManagerDialog.dismiss();
            }
            scriptsManagerDialog = new android.app.Dialog(MainActivity.this);
            scriptsManagerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            webView.setWebChromeClient(new WebChromeClient());

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public String getScriptsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    String json = prefs.getString("user_scripts", null);
                    if (json == null || json.trim().isEmpty()) {
                        json = getDefaultScriptsJson();
                        prefs.edit().putString("user_scripts", json).apply();
                    }
                    return json;
                }

                @JavascriptInterface
                public void saveScriptsJson(String json) {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    prefs.edit().putString("user_scripts", json).apply();
                    if (chatWebView != null) {
                        runOnUiThread(() -> {
                            String currentUrl = chatWebView.getUrl();
                            injectUserScripts(chatWebView, currentUrl);
                        });
                    }
                }

                @JavascriptInterface
                public void dismissScriptsManager() {
                    runOnUiThread(() -> {
                        if (scriptsManagerDialog != null) {
                            scriptsManagerDialog.dismiss();
                        }
                    });
                }
            }, "AndroidScripts");

            webView.loadUrl("file:///android_asset/scripts_manager.html");
            scriptsManagerDialog.setContentView(webView);
            scriptsManagerDialog.show();

            Window window = scriptsManagerDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    public void showSupportDialog() {
        runOnUiThread(() -> {
            if (supportDialog != null && supportDialog.isShowing()) {
                supportDialog.dismiss();
            }
            supportDialog = new android.app.Dialog(MainActivity.this);
            supportDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(true);
            ws.setAllowContentAccess(true);
            ws.setAllowFileAccessFromFileURLs(true);
            ws.setAllowUniversalAccessFromFileURLs(true);
            webView.setWebChromeClient(new WebChromeClient());
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    if (url == null)
                        return false;
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                        startActivity(intent);
                        return true;
                    } catch (Throwable t) {
                        Log.e(TAG, "Error opening external link: " + url, t);
                        return false;
                    }
                }
            });

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void dismiss() {
                    runOnUiThread(() -> {
                        if (supportDialog != null) {
                            supportDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void openUrl(String url) {
                    if (url == null || url.isEmpty())
                        return;
                    runOnUiThread(() -> {
                        try {
                            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                            startActivity(intent);
                        } catch (Throwable t) {
                            Log.e(TAG, "Error opening external link: " + url, t);
                        }
                    });
                }

                @JavascriptInterface
                public String getAppVersion() {
                    return BuildConfig.VERSION_NAME;
                }

                @JavascriptInterface
                public String getRepoStatsJson() {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    int downloads = prefs.getInt("github_downloads_count", 160);
                    int stars = prefs.getInt("github_stars_count", 87);
                    try {
                        org.json.JSONObject obj = new org.json.JSONObject();
                        obj.put("downloads", downloads);
                        obj.put("stars", stars);
                        return obj.toString();
                    } catch (Exception e) {
                        return "{\"downloads\":160,\"stars\":87}";
                    }
                }
            }, "AndroidSupport");

            fetchGitHubStatsAsync(webView);

            webView.loadUrl("file:///android_asset/support.html");
            supportDialog.setContentView(webView);
            supportDialog.show();

            Window window = supportDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            }
        });
    }

    private void fetchGitHubStatsAsync(final WebView supportWebView) {
        new Thread(() -> {
            try {
                int downloads = 0;
                int stars = -1;

                // 1. Fetch releases for download count
                java.net.URL releasesUrl = new java.net.URL(
                        "https://api.github.com/repos/diekaiju/duckAssist/releases");
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) releasesUrl.openConnection();
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "duckAssist-Android");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);

                if (conn.getResponseCode() == 200) {
                    java.io.BufferedReader in = new java.io.BufferedReader(
                            new java.io.InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = in.readLine()) != null) {
                        sb.append(line);
                    }
                    in.close();
                    org.json.JSONArray releases = new org.json.JSONArray(sb.toString());
                    for (int i = 0; i < releases.length(); i++) {
                        org.json.JSONObject rel = releases.getJSONObject(i);
                        org.json.JSONArray assets = rel.optJSONArray("assets");
                        if (assets != null) {
                            for (int j = 0; j < assets.length(); j++) {
                                downloads += assets.getJSONObject(j).optInt("download_count", 0);
                            }
                        }
                    }
                }
                conn.disconnect();

                // 2. Fetch repository metadata for star count
                java.net.URL repoUrl = new java.net.URL("https://api.github.com/repos/diekaiju/duckAssist");
                java.net.HttpURLConnection repoConn = (java.net.HttpURLConnection) repoUrl.openConnection();
                repoConn.setRequestMethod("GET");
                repoConn.setRequestProperty("User-Agent", "duckAssist-Android");
                repoConn.setConnectTimeout(6000);
                repoConn.setReadTimeout(6000);

                if (repoConn.getResponseCode() == 200) {
                    java.io.BufferedReader in = new java.io.BufferedReader(
                            new java.io.InputStreamReader(repoConn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = in.readLine()) != null) {
                        sb.append(line);
                    }
                    in.close();
                    org.json.JSONObject repoJson = new org.json.JSONObject(sb.toString());
                    stars = repoJson.optInt("stargazers_count", -1);
                }
                repoConn.disconnect();

                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                SharedPreferences.Editor editor = prefs.edit();
                if (downloads > 0) {
                    editor.putInt("github_downloads_count", downloads);
                }
                if (stars >= 0) {
                    editor.putInt("github_stars_count", stars);
                }
                editor.apply();

                final int finalDownloads = (downloads > 0) ? downloads : prefs.getInt("github_downloads_count", 160);
                final int finalStars = (stars >= 0) ? stars : prefs.getInt("github_stars_count", 87);

                if (supportWebView != null) {
                    runOnUiThread(() -> {
                        try {
                            supportWebView.evaluateJavascript(
                                    "if (typeof window.updateLiveStats === 'function') { window.updateLiveStats("
                                            + finalDownloads + ", " + finalStars + "); }",
                                    null);
                        } catch (Throwable t) {
                            Log.e(TAG, "Error updating stats in support webview", t);
                        }
                    });
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to fetch GitHub stats", t);
            }
        }).start();
    }

    private String getDefaultScriptsJson() {
        try {
            org.json.JSONArray array = new org.json.JSONArray();
            org.json.JSONObject script = new org.json.JSONObject();
            script.put("id", "default_duck_clean");
            script.put("name", "Duck.ai Ultra Clean Unified");
            script.put("author", "iJahangard (https://github.com/iJahangard)");
            script.put("description",
                    "Unified, clean split-screen with centered items and coordinated floating buttons. Created by iJahangard.");
            script.put("match", "*://*.duck.ai/*, *://*.duckduckgo.com/*");
            script.put("enabled", false);
            script.put("code", DEFAULT_SAMPLE_USER_SCRIPT);
            array.put(script);
            return array.toString();
        } catch (Exception e) {
            Log.e(TAG, "Error building default scripts JSON", e);
            return "[]";
        }
    }

    private void injectUserScripts(WebView view, String url) {
        if (isSafeMode || view == null)
            return;
        try {
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            String scriptsJson = prefs.getString("user_scripts", null);
            if (scriptsJson == null || scriptsJson.trim().isEmpty()) {
                scriptsJson = getDefaultScriptsJson();
                prefs.edit().putString("user_scripts", scriptsJson).apply();
            }
            org.json.JSONArray array = new org.json.JSONArray(scriptsJson);
            for (int i = 0; i < array.length(); i++) {
                org.json.JSONObject item = array.getJSONObject(i);
                if (!item.optBoolean("enabled", false)) {
                    continue;
                }
                String code = item.optString("code", "");
                if (code.trim().isEmpty()) {
                    continue;
                }

                String matchPatterns = item.optString("match", "*://*.duck.ai/*");
                if (!matchesAnyPattern(url, matchPatterns)) {
                    continue;
                }

                String wrapped = wrapUserScriptCode(code);
                safeEvaluateJavascript(view, wrapped);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error injecting user scripts", e);
        }
    }

    private boolean matchesAnyPattern(String url, String matchPatterns) {
        if (url == null || matchPatterns == null || matchPatterns.trim().isEmpty()) {
            return true;
        }
        String[] patterns = matchPatterns.split(",");
        for (String pattern : patterns) {
            String p = pattern.trim();
            if (p.isEmpty() || p.equals("*"))
                return true;
            String regex = p.replace(".", "\\.")
                    .replace("**", ".*")
                    .replace("*", ".*")
                    .replace("?", ".");
            if (url.matches(regex) || url.contains("duck.ai") || url.contains("duckduckgo.com")) {
                return true;
            }
        }
        return false;
    }

    private String wrapUserScriptCode(String code) {
        return "(function() {\n" +
                "  try {\n" +
                "    if (typeof window.GM_addStyle === 'undefined') {\n" +
                "      window.GM_addStyle = function(css) {\n" +
                "        var head = document.getElementsByTagName('head')[0] || document.documentElement;\n" +
                "        var style = document.createElement('style');\n" +
                "        style.type = 'text/css';\n" +
                "        style.appendChild(document.createTextNode(css));\n" +
                "        head.appendChild(style);\n" +
                "        return style;\n" +
                "      };\n" +
                "    }\n" +
                "    if (typeof GM_addStyle === 'undefined') {\n" +
                "      var GM_addStyle = window.GM_addStyle;\n" +
                "    }\n" +
                "    if (typeof unsafeWindow === 'undefined') {\n" +
                "      var unsafeWindow = window;\n" +
                "    }\n" +
                code + "\n" +
                "  } catch (err) {\n" +
                "    console.error('UserScript execution error:', err);\n" +
                "  }\n" +
                "})();";
    }

    private String formatMarkdownFilename(String filename, String mimetype) {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());

        if (filename == null || filename.isEmpty()) {
            return "Duck_AI_Chat_" + timestamp + ".md";
        }

        // Change .txt, .text, or .bin extensions to .md
        if (filename.toLowerCase().endsWith(".txt")) {
            filename = filename.substring(0, filename.length() - 4) + ".md";
        } else if (filename.toLowerCase().endsWith(".text")) {
            filename = filename.substring(0, filename.length() - 5) + ".md";
        } else if (filename.toLowerCase().endsWith(".bin")) {
            filename = filename.substring(0, filename.length() - 4) + ".md";
        }

        // If no extension exists, append .md
        if (!filename.contains(".")) {
            filename += ".md";
        }

        int dotIndex = filename.lastIndexOf('.');
        String baseName = (dotIndex > 0) ? filename.substring(0, dotIndex).trim() : filename;
        String ext = (dotIndex > 0) ? filename.substring(dotIndex) : "";

        // Ensure timestamp is present on markdown exports and generic names
        if (baseName.equalsIgnoreCase("download") || baseName.equalsIgnoreCase("chat")
                || baseName.equalsIgnoreCase("export") || baseName.equalsIgnoreCase("duckduckgo_chat")
                || baseName.equalsIgnoreCase("duck_ai_chat")) {
            filename = "Duck_AI_Chat_" + timestamp + ext;
        } else if (ext.equalsIgnoreCase(".md") && !baseName.matches(".*_\\d{8}_\\d{6}$")) {
            filename = baseName + "_" + timestamp + ext;
        }

        return filename;
    }

    private String resolveUniqueDownloadFilename(String desiredName) {
        if (desiredName == null || desiredName.trim().isEmpty()) {
            desiredName = "download";
        }
        desiredName = desiredName.trim();
        int dotIndex = desiredName.lastIndexOf('.');
        String base = dotIndex > 0 ? desiredName.substring(0, dotIndex) : desiredName;
        String ext = dotIndex > 0 ? desiredName.substring(dotIndex) : "";

        String candidate = desiredName;
        int counter = 1;
        while (downloadFileExists(candidate)) {
            candidate = base + " (" + counter + ")" + ext;
            counter++;
            if (counter > 500) break;
        }
        return candidate;
    }

    private boolean downloadFileExists(String filename) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            String selection = MediaStore.MediaColumns.DISPLAY_NAME + " = ? AND "
                    + MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?";
            String[] selectionArgs = new String[] { filename, "%" + Environment.DIRECTORY_DOWNLOADS + "%duck.ai%" };
            try (android.database.Cursor cursor = getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[] { MediaStore.MediaColumns._ID },
                    selection,
                    selectionArgs,
                    null)) {
                return cursor != null && cursor.moveToFirst();
            } catch (Exception e) {
                return false;
            }
        } else {
            File path = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "duck.ai");
            return new File(path, filename).exists();
        }
    }

    private void promptAndSaveBlob(String base64Data, String mimetype, String contentDisposition, String currentUrl) {
        runOnUiThread(() -> {
            String filename = URLUtilCompat.getFilenameFromContentDisposition(contentDisposition);
            if (filename == null || filename.isEmpty()) {
                filename = URLUtilCompat.guessFileName(currentUrl, contentDisposition, mimetype);
            }
            filename = resolveUniqueDownloadFilename(formatMarkdownFilename(filename, mimetype));
            final String defaultFilename = filename;
            final String finalMimetype = defaultFilename.endsWith(".md") ? "text/markdown" : mimetype;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Save File");

            final EditText input = new EditText(MainActivity.this);
            input.setSingleLine(true);
            input.setText(defaultFilename);
            int dotIndex = defaultFilename.lastIndexOf('.');
            if (dotIndex > 0) {
                input.setSelection(0, dotIndex);
            } else {
                input.selectAll();
            }

            android.widget.FrameLayout container = new android.widget.FrameLayout(MainActivity.this);
            android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            params.leftMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.rightMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            params.bottomMargin = (int) (8 * getResources().getDisplayMetrics().density);
            input.setLayoutParams(params);
            container.addView(input);
            builder.setView(container);

            builder.setPositiveButton("Save", (dialog, which) -> {
                String chosenName = input.getText().toString().trim();
                if (chosenName.isEmpty()) {
                    chosenName = defaultFilename;
                }
                if (defaultFilename.endsWith(".md") && !chosenName.toLowerCase().endsWith(".md")) {
                    chosenName += ".md";
                }
                executeSaveBlobToFile(base64Data, finalMimetype, chosenName);
            });
            builder.setNegativeButton(android.R.string.cancel, (dialog, which) -> dialog.cancel());
            builder.show();
        });
    }

    private void executeSaveBlobToFile(String base64Data, String mimetype, String filename) {
        if (base64Data.contains(",")) {
            base64Data = base64Data.split(",")[1];
        }

        if (filename.endsWith(".md")) {
            mimetype = "text/markdown";
        }

        filename = resolveUniqueDownloadFilename(filename);
        final String finalFilename = filename;
        final String finalMimetype = mimetype;
        try {
            Uri fileUri = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
                values.put(MediaStore.MediaColumns.MIME_TYPE, mimetype);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + File.separator + "duck.ai");

                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream outputStream = getContentResolver().openOutputStream(uri)) {
                        byte[] data = Base64.decode(base64Data, Base64.DEFAULT);
                        outputStream.write(data);
                        fileUri = uri;
                    }
                }
            } else {
                File path = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "duck.ai");
                if (!path.exists()) {
                    path.mkdirs();
                }
                File file = new File(path, filename);
                try (FileOutputStream os = new FileOutputStream(file)) {
                    byte[] data = Base64.decode(base64Data, Base64.DEFAULT);
                    os.write(data);
                    fileUri = Uri.fromFile(file);
                }
                MediaScannerConnection.scanFile(this, new String[] { file.getAbsolutePath() },
                        new String[] { mimetype }, null);
            }

            if (fileUri != null) {
                final Uri finalUri = fileUri;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, getString(R.string.download) + " " + finalFilename,
                            Toast.LENGTH_SHORT).show();
                    showDownloadNotification(finalFilename, finalMimetype, finalUri);
                });
            }
        } catch (Exception e) {
            Log.e(TAG, "Blob download failed", e);
        }
    }

    private void promptAndStartStandardDownload(String url, String userAgent, String contentDisposition,
            String mimetype, long contentLength) {
        runOnUiThread(() -> {
            String filename = URLUtilCompat.getFilenameFromContentDisposition(contentDisposition);
            if (filename == null || filename.isEmpty()) {
                filename = URLUtilCompat.guessFileName(url, contentDisposition, mimetype);
            }
            filename = resolveUniqueDownloadFilename(formatMarkdownFilename(filename, mimetype));
            final String defaultFilename = filename;
            final String finalMimetype = defaultFilename.endsWith(".md") ? "text/markdown" : mimetype;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Download File");

            final EditText input = new EditText(MainActivity.this);
            input.setSingleLine(true);
            input.setText(defaultFilename);
            int dotIndex = defaultFilename.lastIndexOf('.');
            if (dotIndex > 0) {
                input.setSelection(0, dotIndex);
            } else {
                input.selectAll();
            }

            android.widget.FrameLayout container = new android.widget.FrameLayout(MainActivity.this);
            android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            params.leftMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.rightMargin = (int) (20 * getResources().getDisplayMetrics().density);
            params.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
            params.bottomMargin = (int) (8 * getResources().getDisplayMetrics().density);
            input.setLayoutParams(params);
            container.addView(input);
            builder.setView(container);

            builder.setPositiveButton("Download", (dialog, which) -> {
                String chosenName = input.getText().toString().trim();
                if (chosenName.isEmpty()) {
                    chosenName = defaultFilename;
                }
                if (defaultFilename.endsWith(".md") && !chosenName.toLowerCase().endsWith(".md")) {
                    chosenName += ".md";
                }
                executeStandardDownload(url, userAgent, finalMimetype, chosenName);
            });
            builder.setNegativeButton(android.R.string.cancel, (dialog, which) -> dialog.cancel());
            builder.show();
        });
    }

    private void executeStandardDownload(String url, String userAgent, String mimetype, String filename) {
        filename = resolveUniqueDownloadFilename(filename);
        Uri source = Uri.parse(url);
        DownloadManager.Request request = new DownloadManager.Request(source);
        request.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url));
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);

        if (filename.endsWith(".md")) {
            mimetype = "text/markdown";
            request.setMimeType(mimetype);
        }

        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                "duck.ai" + File.separator + filename);
        Toast.makeText(this, getString(R.string.download) + " " + filename, Toast.LENGTH_SHORT).show();
        DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        if (dm != null)
            dm.enqueue(request);
    }

    private boolean checkDownloadPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.WRITE_EXTERNAL_STORAGE },
                        DOWNLOAD_PERMISSION_REQUEST_CODE);
                return false;
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS },
                        DOWNLOAD_PERMISSION_REQUEST_CODE);
                return false;
            }
        }
        return true;
    }

    private void showDownloadNotification(String filename, String mimeType, Uri uri) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        String channelId = "duck_downloads";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(channelId, "Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT);
            notificationManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, mimeType != null ? mimeType : "*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent, flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, channelId);
        } else {
            builder = new Notification.Builder(this);
        }

        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(filename)
                .setContentText("Download completed")
                .setContentIntent(pendingIntent)
                .setAutoCancel(true);

        if (notificationManager != null) {
            notificationManager.notify((int) System.currentTimeMillis(), builder.build());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == DOWNLOAD_PERMISSION_REQUEST_CODE) {
            boolean writeGranted = true;
            for (int i = 0; i < permissions.length; i++) {
                if (Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(permissions[i])) {
                    writeGranted = grantResults[i] == PackageManager.PERMISSION_GRANTED;
                }
            }
            if (writeGranted) {
                if (isPendingBlob) {
                    if (pendingBlobData != null) {
                        promptAndSaveBlob(pendingBlobData, pendingBlobMimetype, pendingBlobContentDisposition,
                                pendingBlobCurrentUrl);
                    }
                } else {
                    if (pendingDownloadUrl != null) {
                        promptAndStartStandardDownload(pendingDownloadUrl, pendingDownloadUserAgent,
                                pendingDownloadContentDisposition, pendingDownloadMimetype,
                                pendingDownloadContentLength);
                    }
                }
            } else {
                Toast.makeText(this, "Permission denied. Cannot download file.", Toast.LENGTH_SHORT).show();
            }
            clearPendingDownload();
        } else if (requestCode == CAMERA_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openCamera();
            } else {
                Toast.makeText(this, "Camera permission denied.", Toast.LENGTH_SHORT).show();
                if (mUploadMessage != null) {
                    mUploadMessage.onReceiveValue(null);
                    mUploadMessage = null;
                }
            }
        } else if (requestCode == WEB_CAMERA_PERMISSION_REQUEST_CODE) {
            PermissionRequest pending = pendingWebPermissionRequest;
            pendingWebPermissionRequest = null;
            if (pending != null) {
                if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    java.util.List<String> grantList = new java.util.ArrayList<>();
                    for (String resource : pending.getResources()) {
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)
                                || PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                            grantList.add(resource);
                        }
                    }
                    if (!grantList.isEmpty()) {
                        pending.grant(grantList.toArray(new String[0]));
                    } else {
                        pending.deny();
                    }
                } else {
                    pending.deny();
                }
            }
        }
    }

    private void clearPendingDownload() {
        pendingDownloadUrl = null;
        pendingDownloadUserAgent = null;
        pendingDownloadContentDisposition = null;
        pendingDownloadMimetype = null;
        pendingDownloadContentLength = 0;
        isPendingBlob = false;
        pendingBlobData = null;
        pendingBlobMimetype = null;
        pendingBlobContentDisposition = null;
        pendingBlobCurrentUrl = null;
    }

    private void showCustomBanner(String message) {
        runOnUiThread(() -> {
            View root = findViewById(android.R.id.content);
            if (root instanceof android.view.ViewGroup) {
                android.view.ViewGroup viewGroup = (android.view.ViewGroup) root;

                View oldBanner = viewGroup.findViewWithTag("attention_banner");
                if (oldBanner != null) {
                    viewGroup.removeView(oldBanner);
                }

                android.widget.LinearLayout bannerCard = new android.widget.LinearLayout(this);
                bannerCard.setTag("attention_banner");
                bannerCard.setOrientation(android.widget.LinearLayout.VERTICAL);

                android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
                shape.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
                shape.setColor(Color.parseColor("#d32f2f"));
                shape.setCornerRadius(12 * getResources().getDisplayMetrics().density);
                bannerCard.setBackground(shape);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    bannerCard.setElevation(16 * getResources().getDisplayMetrics().density);
                }

                android.widget.TextView textView = new android.widget.TextView(this);
                textView.setText(message);
                textView.setTextColor(Color.WHITE);
                textView.setTextSize(16);
                textView.setTypeface(
                        android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                int padding = (int) (16 * getResources().getDisplayMetrics().density);
                textView.setPadding(padding, padding, padding, padding);
                textView.setGravity(android.view.Gravity.CENTER);

                bannerCard.addView(textView);

                android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT);
                int margin = (int) (16 * getResources().getDisplayMetrics().density);
                lp.setMargins(margin, margin + (int) (24 * getResources().getDisplayMetrics().density), margin, margin);
                lp.gravity = android.view.Gravity.TOP;

                bannerCard.setTranslationY(-300);
                viewGroup.addView(bannerCard, lp);

                bannerCard.animate()
                        .translationY(0)
                        .setDuration(400)
                        .setInterpolator(new android.view.animation.OvershootInterpolator())
                        .start();

                bannerCard.postDelayed(() -> {
                    bannerCard.animate()
                            .translationY(-400)
                            .setDuration(300)
                            .withEndAction(() -> viewGroup.removeView(bannerCard))
                            .start();
                }, 6000);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        runOnUiThread(() -> {
            if (chatWebView != null && chatWebView.getUrl() != null
                    && chatWebView.getUrl().startsWith("https://duck")) {
                evaluateDumpChatsJs();
            }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (chatWebView != null) {
            chatWebView.saveState(outState);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent, true);
    }

    private void handleIntent(Intent intent, boolean isResuming) {
        if (intent == null)
            return;
        String action = intent.getAction();
        String type = intent.getType();
        Uri data = intent.getData();
        Log.d(TAG, "handleIntent: action = " + action + ", type = " + type + ", data = "
                + (data != null ? data.toString() : "null"));
        if (intent.getExtras() != null) {
            for (String key : intent.getExtras().keySet()) {
                Log.d(TAG, "  extra: " + key + " = " + intent.getExtras().get(key));
            }
        }

        if (Intent.ACTION_VIEW.equals(action)) {
            data = intent.getData();
            if (data != null) {
                String query = data.getQueryParameter("q");
                if (query != null && !query.isEmpty()) {
                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                    boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                    if (continueLastChat) {
                        pendingContinueLastChat = true;
                    }
                    try {
                        org.json.JSONObject handoffObj = new org.json.JSONObject();
                        handoffObj.put("aiChatPrompt", query);
                        handoffObj.put("aiChatAutoPrompt", false);
                        String handoffJson = handoffObj.toString();

                        Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                                .appendQueryParameter("q", query)
                                .appendQueryParameter("handoff", handoffJson);
                        chatWebView.loadUrl(builder.build().toString());
                    } catch (org.json.JSONException e) {
                        Log.e(TAG, "Error building handoff JSON", e);
                        chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(query));
                    }
                } else {
                    chatWebView.loadUrl(data.toString());
                }
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        } else if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)
                || Intent.ACTION_PROCESS_TEXT.equals(action)) {
            String sharedText = null;
            java.util.ArrayList<Uri> streamUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            Uri streamUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (streamUris != null && !streamUris.isEmpty()) {
                pendingSharedFileUris = streamUris;
                pendingSharedFileUri = streamUris.get(0);
            } else if (streamUri != null) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean useNewUpload = prefs.getBoolean("use_new_upload", true);
                String ext = DocConverter.getFileExtension(this, streamUri, type);
                if (useNewUpload && ("pdf".equalsIgnoreCase(ext) || "application/pdf".equals(type)
                        || (type != null && type.contains("pdf")))) {
                    String filename = DocConverter.getFileName(this, streamUri);
                    DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this,
                            "Checking " + filename + "...", null);
                    DocConverter.getInstance(this).processNativePdf(streamUri,
                            new DocConverter.DocumentProcessingCallback() {
                                @Override
                                public void onStatusUpdate(String status) {
                                    progress.setMessage(status);
                                }

                                @Override
                                public void onTextReady(String text) {
                                }

                                @Override
                                public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                    progress.dismiss();
                                    pendingSharedFileUris = pdfUris;
                                    pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0)
                                            : null;
                                    if (pdfUris != null && pdfUris.size() > 1) {
                                        showCustomBanner("PDF split into " + pdfUris.size()
                                                + " parts (15 pages max each)! Tap 📎 to attach");
                                    } else {
                                        showCustomBanner("Tap 📎 to attach the shared file");
                                    }
                                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                                    boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                                    if (continueLastChat) {
                                        pendingContinueLastChat = true;
                                    }
                                    String docSuffix = prefs.getString("shared_doc_suffix", "");
                                    if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                        loadDuckChatPrompt(docSuffix);
                                    } else {
                                        chatWebView.loadUrl("https://duck.ai/chat");
                                    }
                                }

                                @Override
                                public void onError(String errorMessage) {
                                    progress.dismiss();
                                    pendingSharedFileUri = saveUriToTempFile(streamUri, ".pdf");
                                }
                            });
                    return;
                } else if (useNewUpload && (DocConverter.isSupportedDoc(this, streamUri, type)
                        || DocConverter.isPlainTextDoc(this, streamUri, type))) {
                    String filename = DocConverter.getFileName(this, streamUri);
                    DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this,
                            "Processing " + filename + "...", null);
                    DocConverter.getInstance(this).processDocument(streamUri, type,
                            new DocConverter.DocumentProcessingCallback() {
                                @Override
                                public void onStatusUpdate(String status) {
                                    progress.setMessage(status);
                                }

                                @Override
                                public void onTextReady(String text) {
                                    progress.dismiss();
                                    loadDuckChatPrompt(text);
                                }

                                @Override
                                public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                    progress.dismiss();
                                    pendingSharedFileUris = pdfUris;
                                    pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0)
                                            : null;
                                    if (pdfUris != null && pdfUris.size() > 1) {
                                        showCustomBanner("Document split into " + pdfUris.size()
                                                + " parts (15 pages max each)! Tap 📎 to attach");
                                    } else {
                                        showCustomBanner("Tap 📎 to attach the converted document");
                                    }
                                    SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                                    String docSuffix = prefs.getString("shared_doc_suffix", "");
                                    if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                        loadDuckChatPrompt(docSuffix);
                                    } else {
                                        chatWebView.loadUrl("https://duck.ai/chat");
                                    }
                                }

                                @Override
                                public void onError(String errorMessage) {
                                    progress.dismiss();
                                    Toast.makeText(MainActivity.this, "Failed: " + errorMessage, Toast.LENGTH_LONG)
                                            .show();
                                }
                            });
                    return;
                } else {
                    if (type != null && type.startsWith("image/")) {
                        String imgExt = ".jpg";
                        if (type.contains("png"))
                            imgExt = ".png";
                        else if (type.contains("webp"))
                            imgExt = ".webp";
                        pendingSharedFileUri = saveUriToTempFile(streamUri, imgExt);
                    } else {
                        pendingSharedFileUri = saveUriToTempFile(streamUri,
                                (ext != null && !ext.isEmpty()) ? ("." + ext) : "");
                    }
                }
            } else if (Intent.ACTION_SEND.equals(action) && "text/plain".equals(type)) {
                sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
            } else if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
                CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
                if (text != null)
                    sharedText = text.toString();
            }

            if (pendingSharedFileUris != null || pendingSharedFileUri != null) {
                if (pendingSharedFileUris != null && pendingSharedFileUris.size() > 1) {
                    showCustomBanner("Shared " + pendingSharedFileUris.size() + " files! Tap 📎 to attach");
                } else {
                    showCustomBanner("Tap 📎 to attach the shared file");
                }
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
                if (continueLastChat) {
                    pendingContinueLastChat = true;
                }
                String docSuffix = prefs.getString("shared_doc_suffix", "");
                if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                    loadDuckChatPrompt(docSuffix);
                } else {
                    chatWebView.loadUrl("https://duck.ai/chat");
                }
            } else if (sharedText != null) {
                loadDuckChatPrompt(sharedText);
            } else {
                chatWebView.loadUrl("https://duck.ai/");
            }
        } else if (Intent.ACTION_ASSIST.equals(action)) {
            Log.d(TAG, "Assistance shortcut triggered");
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            boolean showOnLockScreen = prefs.getBoolean("show_on_lock_screen", false);
            if (!showOnLockScreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
                if (km != null && km.isKeyguardLocked()) {
                    Log.d(TAG, "Device locked and show_on_lock_screen is off; requesting keyguard dismiss");
                    km.requestDismissKeyguard(this, new android.app.KeyguardManager.KeyguardDismissCallback() {
                        @Override
                        public void onDismissSucceeded() {
                            runOnUiThread(() -> handleIntent(intent, isResuming));
                        }

                        @Override
                        public void onDismissCancelled() {
                            runOnUiThread(() -> finish());
                        }

                        @Override
                        public void onDismissError() {
                            runOnUiThread(() -> finish());
                        }
                    });
                    return;
                }
            }
            pendingAutoFocus = false;
            boolean triggerVoice = prefs.getBoolean("trigger_voice_assistant", true);
            if (triggerVoice) {
                pendingVoiceChat = true;
                String currentUrl = chatWebView.getUrl();
                if (currentUrl != null && currentUrl.startsWith("https://duck.ai")) {
                    safeEvaluateJavascript(chatWebView, "window.isVoiceChatActive = true;");
                    chatWebView.evaluateJavascript(VOICE_JS, null);
                } else {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            } else {
                pendingVoiceChat = false;
                if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                        || chatWebView.getUrl().equals("about:blank")) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            }
        } else if (Intent.ACTION_MAIN.equals(action) || action == null) {
            pendingVoiceChat = false;
            safeEvaluateJavascript(chatWebView, "window.isVoiceChatActive = false;");
            SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            boolean autoFocus = prefs.getBoolean("auto_focus_keyboard", false);
            if (autoFocus && !prefs.getBoolean("prompt_on_launch", false)) {
                String currentUrl = chatWebView.getUrl();
                if (currentUrl != null && currentUrl.startsWith("https://duck.ai") && isPageLoadingComplete) {
                    safeEvaluateJavascript(chatWebView, "window.__duckAutoFocusDone = false;");
                    safeEvaluateJavascript(chatWebView, AUTO_FOCUS_JS);
                    pendingAutoFocus = false;
                } else {
                    pendingAutoFocus = true;
                    if (currentUrl == null || currentUrl.isEmpty() || currentUrl.equals("about:blank")) {
                        chatWebView.loadUrl("https://duck.ai/");
                    }
                }
            } else {
                pendingAutoFocus = false;
                if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                        || chatWebView.getUrl().equals("about:blank")) {
                    chatWebView.loadUrl("https://duck.ai/");
                }
            }
            if (prefs.getBoolean("prompt_on_launch", false)) {
                showPromptOnLaunchDialog();
            }
        } else {
            if (chatWebView.getUrl() == null || chatWebView.getUrl().isEmpty()
                    || chatWebView.getUrl().equals("about:blank")) {
                chatWebView.loadUrl("https://duck.ai/");
            }
        }
    }

    private void loadDuckChatPrompt(String promptText) {
        if (promptText == null || promptText.trim().isEmpty())
            return;
        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        boolean continueLastChat = prefs.getBoolean("continue_last_chat", false);
        if (continueLastChat) {
            pendingContinueLastChat = true;
        }
        String suffix = prefs.getString("shared_doc_suffix", "");
        if (suffix == null || suffix.trim().isEmpty()) {
            suffix = prefs.getString("ask_duck_suffix", "");
        }
        String fullPrompt = promptText;
        if (suffix != null && !suffix.trim().isEmpty()) {
            fullPrompt = promptText + "\n\n" + suffix;
        }

        try {
            org.json.JSONObject handoffObj = new org.json.JSONObject();
            handoffObj.put("aiChatPrompt", fullPrompt);
            handoffObj.put("aiChatAutoPrompt", false);
            String handoffJson = handoffObj.toString();

            Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                    .appendQueryParameter("q", fullPrompt)
                    .appendQueryParameter("handoff", handoffJson);
            chatWebView.loadUrl(builder.build().toString());
        } catch (org.json.JSONException e) {
            Log.e(TAG, "Error building handoff JSON", e);
            chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(fullPrompt));
        }
    }

    private android.app.Dialog promptDialog = null;

    public void showPromptOnLaunchDialog() {
        runOnUiThread(() -> {
            if (promptDialog != null && promptDialog.isShowing()) {
                promptDialog.dismiss();
            }
            promptDialog = new android.app.Dialog(MainActivity.this);
            promptDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            WebView webView = new WebView(MainActivity.this);
            webView.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);

            webView.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void sendPrompt(String text) {
                    runOnUiThread(() -> {
                        if (promptDialog != null && promptDialog.isShowing()) {
                            promptDialog.dismiss();
                        }
                        if (text == null || text.trim().isEmpty())
                            return;

                        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                        String suffix = prefs.getString("ask_duck_suffix", "");
                        String promptText = text.trim();
                        if (suffix != null && !suffix.trim().isEmpty()) {
                            promptText = promptText + "\n\n" + suffix;
                        }

                        try {
                            org.json.JSONObject handoffObj = new org.json.JSONObject();
                            handoffObj.put("aiChatPrompt", promptText);
                            handoffObj.put("aiChatAutoPrompt", true);
                            String handoffJson = handoffObj.toString();

                            Uri.Builder builder = Uri.parse("https://duck.ai/chat").buildUpon()
                                    .appendQueryParameter("q", promptText)
                                    .appendQueryParameter("handoff", handoffJson);
                            chatWebView.loadUrl(builder.build().toString());
                        } catch (org.json.JSONException e) {
                            Log.e(TAG, "Error building handoff JSON", e);
                            chatWebView.loadUrl("https://duck.ai/chat?q=" + Uri.encode(promptText));
                        }
                    });
                }

                @JavascriptInterface
                public void dismissPrompt() {
                    runOnUiThread(() -> {
                        if (promptDialog != null && promptDialog.isShowing()) {
                            promptDialog.dismiss();
                        }
                    });
                }

                @JavascriptInterface
                public void showSoftKeyboard() {
                    runOnUiThread(() -> {
                        webView.requestFocus();
                        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager) getSystemService(
                                Context.INPUT_METHOD_SERVICE);
                        if (imm != null) {
                            imm.showSoftInput(webView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                        }
                    });
                }
            }, "AndroidPrompt");

            webView.loadUrl("file:///android_asset/prompt_dialog.html");
            promptDialog.setContentView(webView);
            promptDialog.show();

            Window window = promptDialog.getWindow();
            if (window != null) {
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
    }

    private void checkAndTriggerAutoFocus(WebView view) {
        if (!pendingVoiceChat && pendingAutoFocus && isPageLoadingComplete) {
            pendingAutoFocus = false;
            safeEvaluateJavascript(view, "window.__duckAutoFocusDone = false;");
            safeEvaluateJavascript(view, AUTO_FOCUS_JS);
        }
    }

    private class MyWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            if (url == null)
                return false;
            if (url.startsWith("blob:") || url.startsWith("data:") || url.startsWith("javascript:")
                    || url.startsWith("file:")) {
                return false;
            }
            Uri uri = Uri.parse(url);
            String host = uri.getHost();

            // Allow duck.ai and duckduckgo.com links to load inside the app
            if (host != null && (host.endsWith("duck.ai") || host.endsWith("duckduckgo.com"))) {
                return false;
            }

            // Redirect all other external links to the default browser
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                startActivity(intent);
            } catch (Throwable t) {
                Log.e(TAG, "Error opening external link: " + url, t);
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            isPageLoadingComplete = false;
            hasInjectedProgressJs = false;
            progressBar.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            progressBar.setVisibility(View.GONE);
            if (isSafeMode)
                return;
            isPageLoadingComplete = true;
            safeEvaluateJavascript(view, DOWNLOAD_BLOB_HOOK_JS);
            SharedPreferences prefs = view.getContext().getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
            if (prefs.getBoolean("experimental_blob_capture", false)) {
                safeEvaluateJavascript(view, BLOB_JS);
            }
            safeEvaluateJavascript(view, CLIPBOARD_JS);
            safeEvaluateJavascript(view, AUTOCORRECT_JS);
            safeEvaluateJavascript(view, IMAGE_ZOOM_MONITOR_JS);
            if (!prefs.getBoolean("pinch_text_zoom", true)) {
                safeEvaluateJavascript(view, ENABLE_BROWSER_ZOOM_JS);
            }
            if (prefs.getBoolean("rtl_resolver", false)) {
                safeEvaluateJavascript(view, RTL_RESOLVER_JS);
            }
            checkAndTriggerAutoFocus(view);
            safeEvaluateJavascript(view, SETTINGS_INJECT_JS);
            safeEvaluateJavascript(view, SWIPE_SCROLL_JS);
            injectUserScripts(view, url);
            runAutoDeleteChatsIfNeeded(view, url);
            if (pendingContinueLastChat) {
                safeEvaluateJavascript(view, CONTINUE_CHAT_JS);
            }
            if (pendingVoiceChat) {
                safeEvaluateJavascript(view, "window.isVoiceChatActive = true;");
                safeEvaluateJavascript(view,
                        "setTimeout(function() {" +
                                VOICE_JS +
                                "}, 1500);");
                pendingVoiceChat = false;
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (request.isForMainFrame()) {
                    String url = request.getUrl().toString();
                    if (url.contains("duck.ai") || url.contains("duckduckgo.com")) {
                        Log.d(TAG, "Connection failed for main frame, replacing with local chats: "
                                + error.getDescription());
                        runOnUiThread(() -> {
                            view.loadUrl("file:///android_asset/chats_viewer.html");
                        });
                        return; // Prevent calling super, which displays the default "Webpage not available"
                                // error page
                    }
                }
            }
            super.onReceivedError(view, request, error);
        }

        @Override
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            if (failingUrl.contains("duck.ai") || failingUrl.contains("duckduckgo.com")) {
                Log.d(TAG, "Connection failed (legacy), replacing with local chats: " + description);
                runOnUiThread(() -> {
                    view.loadUrl("file:///android_asset/chats_viewer.html");
                });
                return; // Prevent calling super
            }
            super.onReceivedError(view, errorCode, description, failingUrl);
        }
    }

    private class MyWebChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            super.onProgressChanged(view, newProgress);
            if (isSafeMode)
                return;
            if (newProgress > 5 && !hasInjectedProgressJs) {
                hasInjectedProgressJs = true;
                safeEvaluateJavascript(view, DOWNLOAD_BLOB_HOOK_JS);
                SharedPreferences prefs = view.getContext().getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                if (prefs.getBoolean("experimental_blob_capture", false)) {
                    safeEvaluateJavascript(view, BLOB_JS);
                }
                safeEvaluateJavascript(view, CLIPBOARD_JS);
                safeEvaluateJavascript(view, SETTINGS_INJECT_JS);
                safeEvaluateJavascript(view, SWIPE_SCROLL_JS);
                if (prefs.getBoolean("rtl_resolver", false)) {
                    safeEvaluateJavascript(view, RTL_RESOLVER_JS);
                }
            }
            if (newProgress == 100) {
                checkAndTriggerAutoFocus(view);
            }
        }

        @Override
        public boolean onConsoleMessage(android.webkit.ConsoleMessage consoleMessage) {
            Log.d(TAG, "JS Console: " + consoleMessage.message() + " (Line " + consoleMessage.lineNumber() + ")");
            return true;
        }

        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            MainActivity.this.runOnUiThread(() -> {
                boolean needsCamera = false;
                java.util.List<String> grantList = new java.util.ArrayList<>();
                for (String resource : request.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                        needsCamera = true;
                        grantList.add(resource);
                    } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                        grantList.add(resource);
                    }
                }

                if (grantList.isEmpty()) {
                    request.deny();
                    return;
                }

                if (needsCamera
                        && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    if (pendingWebPermissionRequest != null) {
                        pendingWebPermissionRequest.deny();
                    }
                    pendingWebPermissionRequest = request;
                    requestPermissions(new String[] { Manifest.permission.CAMERA },
                            WEB_CAMERA_PERMISSION_REQUEST_CODE);
                    return;
                }

                request.grant(grantList.toArray(new String[0]));
            });
        }

        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback,
                WebChromeClient.FileChooserParams fileChooserParams) {
            if (pendingSharedFileUris != null && !pendingSharedFileUris.isEmpty()) {
                filePathCallback.onReceiveValue(pendingSharedFileUris.toArray(new Uri[0]));
                pendingSharedFileUris = null;
                pendingSharedFileUri = null;
                return true;
            }
            if (pendingSharedFileUri != null) {
                filePathCallback.onReceiveValue(new Uri[] { pendingSharedFileUri });
                pendingSharedFileUri = null;
                return true;
            }
            if (mUploadMessage != null) {
                mUploadMessage.onReceiveValue(null);
            }
            mUploadMessage = filePathCallback;

            AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
            builder.setTitle("Select Option");
            builder.setItems(new CharSequence[] { "Camera", "File Manager" }, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    if (which == 0) {
                        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(new String[] { Manifest.permission.CAMERA },
                                    CAMERA_PERMISSION_REQUEST_CODE);
                        } else {
                            openCamera();
                        }
                    } else {
                        openFileManager();
                    }
                }
            });
            builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(DialogInterface dialog) {
                    if (mUploadMessage != null) {
                        mUploadMessage.onReceiveValue(null);
                        mUploadMessage = null;
                    }
                }
            });
            builder.show();
            return true;
        }
    }

    private void openCamera() {
        try {
            File photoFile = new File(getExternalCacheDir(), "camera_photo_" + System.currentTimeMillis() + ".jpg");
            cameraImageUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photoFile);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
            startActivityForResult(intent, CAMERA_REQUEST_CODE);
        } catch (Exception e) {
            Log.e(TAG, "Error opening camera", e);
            Toast.makeText(this, "Failed to open camera", Toast.LENGTH_SHORT).show();
            if (mUploadMessage != null) {
                mUploadMessage.onReceiveValue(null);
                mUploadMessage = null;
            }
        }
    }

    private void openFileManager() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(Intent.createChooser(i, "File Chooser"), FILE_CHOOSER_REQUEST_CODE);
    }

    private void processMultiplePickedFiles(
            final Uri[] files,
            final int index,
            final java.util.List<Uri> collected,
            final DocConverter.ProgressDialogController progress) {
        if (index >= files.length) {
            runOnUiThread(() -> {
                if (progress != null) progress.dismiss();
                if (mUploadMessage != null) {
                    mUploadMessage.onReceiveValue(collected.isEmpty() ? null : collected.toArray(new Uri[0]));
                    mUploadMessage = null;
                }
            });
            return;
        }
        final Uri fileUri = files[index];
        if (fileUri == null) {
            processMultiplePickedFiles(files, index + 1, collected, progress);
            return;
        }
        String ext = DocConverter.getFileExtension(this, fileUri, null);
        if ("pdf".equalsIgnoreCase(ext)) {
            if (progress != null) progress.setMessage("Checking PDF (" + (index + 1) + "/" + files.length + ")...");
            DocConverter.getInstance(this).processNativePdf(fileUri, new DocConverter.DocumentProcessingCallback() {
                @Override
                public void onStatusUpdate(String status) {
                    if (progress != null) progress.setMessage(status);
                }

                @Override
                public void onTextReady(String text) {}

                @Override
                public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                    if (pdfUris != null && !pdfUris.isEmpty()) {
                        collected.addAll(pdfUris);
                    } else {
                        collected.add(fileUri);
                    }
                    processMultiplePickedFiles(files, index + 1, collected, progress);
                }

                @Override
                public void onError(String errorMessage) {
                    collected.add(fileUri);
                    processMultiplePickedFiles(files, index + 1, collected, progress);
                }
            });
            return;
        }
        if (DocConverter.isSupportedDoc(this, fileUri, null)) {
            String filename = DocConverter.getFileName(this, fileUri);
            if (progress != null) progress.setMessage("Converting " + filename + " (" + (index + 1) + "/" + files.length + ")...");
            DocConverter.getInstance(this).processDocument(fileUri, null, new DocConverter.DocumentProcessingCallback() {
                @Override
                public void onStatusUpdate(String status) {
                    if (progress != null) progress.setMessage(status);
                }

                @Override
                public void onTextReady(String text) {
                    collected.add(fileUri);
                    processMultiplePickedFiles(files, index + 1, collected, progress);
                }

                @Override
                public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                    if (pdfUris != null && !pdfUris.isEmpty()) {
                        collected.addAll(pdfUris);
                    } else {
                        collected.add(fileUri);
                    }
                    processMultiplePickedFiles(files, index + 1, collected, progress);
                }

                @Override
                public void onError(String errorMessage) {
                    collected.add(fileUri);
                    processMultiplePickedFiles(files, index + 1, collected, progress);
                }
            });
            return;
        }
        collected.add(fileUri);
        processMultiplePickedFiles(files, index + 1, collected, progress);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent intent) {
        super.onActivityResult(requestCode, resultCode, intent);
        if (requestCode == FILE_CHOOSER_REQUEST_CODE) {
            if (null == mUploadMessage)
                return;
            Uri[] result = null;
            if (resultCode == RESULT_OK && intent != null) {
                try {
                    result = WebChromeClient.FileChooserParams.parseResult(resultCode, intent);
                } catch (Exception ignored) {
                }
                if (result == null) {
                    if (intent.getClipData() != null) {
                        int count = intent.getClipData().getItemCount();
                        result = new Uri[count];
                        for (int idx = 0; idx < count; idx++) {
                            result[idx] = intent.getClipData().getItemAt(idx).getUri();
                        }
                    } else if (intent.getData() != null) {
                        result = new Uri[] { intent.getData() };
                    } else if (intent.getDataString() != null) {
                        result = new Uri[] { Uri.parse(intent.getDataString()) };
                    }
                }
            }

            if (result != null && result.length > 0 && result[0] != null) {
                SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
                boolean useNewUpload = prefs.getBoolean("use_new_upload", true);
                if (useNewUpload) {
                    if (result.length > 1) {
                        DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this,
                                "Processing " + result.length + " files...", null);
                        processMultiplePickedFiles(result, 0, new java.util.ArrayList<>(), progress);
                        return;
                    }
                    Uri fileUri = result[0];
                    String ext = DocConverter.getFileExtension(this, fileUri, null);
                    if ("pdf".equalsIgnoreCase(ext)) {
                        DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this,
                                "Checking PDF pages...", null);
                        DocConverter.getInstance(this).processNativePdf(fileUri,
                                new DocConverter.DocumentProcessingCallback() {
                                    @Override
                                    public void onStatusUpdate(String status) {
                                        progress.setMessage(status);
                                    }

                                    @Override
                                    public void onTextReady(String text) {
                                    }

                                    @Override
                                    public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                        progress.dismiss();
                                        if (pdfUris != null && pdfUris.size() > 1) {
                                            if (mUploadMessage != null) {
                                                mUploadMessage.onReceiveValue(null);
                                                mUploadMessage = null;
                                            }
                                            pendingSharedFileUris = pdfUris;
                                            pendingSharedFileUri = pdfUris.get(0);
                                            showCustomBanner("PDF split into " + pdfUris.size()
                                                    + " parts (15 pages max each)! Tap 📎 to attach");
                                        } else {
                                            if (mUploadMessage != null) {
                                                mUploadMessage.onReceiveValue(new Uri[] { fileUri });
                                                mUploadMessage = null;
                                            }
                                        }
                                    }

                                    @Override
                                    public void onError(String errorMessage) {
                                        progress.dismiss();
                                        if (mUploadMessage != null) {
                                            mUploadMessage.onReceiveValue(new Uri[] { fileUri });
                                            mUploadMessage = null;
                                        }
                                    }
                                });
                        return;
                    }
                    if (DocConverter.isSupportedDoc(this, fileUri, null)
                            || DocConverter.isPlainTextDoc(this, fileUri, null)) {
                        mUploadMessage.onReceiveValue(null);
                        mUploadMessage = null;
                        String filename = DocConverter.getFileName(this, fileUri);
                        DocConverter.ProgressDialogController progress = DocConverter.showProgressDialog(this,
                                "Processing " + filename + "...", null);
                        DocConverter.getInstance(this).processDocument(fileUri, null,
                                new DocConverter.DocumentProcessingCallback() {
                                    @Override
                                    public void onStatusUpdate(String status) {
                                        progress.setMessage(status);
                                    }

                                    @Override
                                    public void onTextReady(String text) {
                                        progress.dismiss();
                                        loadDuckChatPrompt(text);
                                    }

                                    @Override
                                    public void onPdfReady(java.util.List<Uri> pdfUris, String originalName) {
                                        progress.dismiss();
                                        pendingSharedFileUris = pdfUris;
                                        pendingSharedFileUri = (pdfUris != null && !pdfUris.isEmpty()) ? pdfUris.get(0)
                                                : null;
                                        if (pdfUris != null && pdfUris.size() > 1) {
                                            showCustomBanner("Document split into " + pdfUris.size()
                                                    + " parts (15 pages max each)! Tap 📎 to attach");
                                        } else {
                                            showCustomBanner("Document converted to PDF! Tap 📎 to attach it");
                                        }
                                        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs",
                                                MODE_PRIVATE);
                                        String docSuffix = prefs.getString("shared_doc_suffix", "");
                                        if (docSuffix != null && !docSuffix.trim().isEmpty()) {
                                            loadDuckChatPrompt(docSuffix);
                                        }
                                    }

                                    @Override
                                    public void onError(String errorMessage) {
                                        progress.dismiss();
                                        Toast.makeText(MainActivity.this, "Conversion failed: " + errorMessage,
                                                Toast.LENGTH_LONG).show();
                                    }
                                });
                        return;
                    }
                }
            }

            mUploadMessage.onReceiveValue(result);
            mUploadMessage = null;
        } else if (requestCode == CAMERA_REQUEST_CODE) {
            if (null == mUploadMessage)
                return;
            Uri[] result = null;
            if (resultCode == RESULT_OK && cameraImageUri != null) {
                result = new Uri[] { cameraImageUri };
            }
            mUploadMessage.onReceiveValue(result);
            mUploadMessage = null;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (chatWebView.canGoBack()) {
                    chatWebView.goBack();
                } else {
                    finish();
                }
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        // clearCacheData();
        if (chatWebView != null) {
            chatWebView.destroy();
        }
        super.onDestroy();
    }
}
