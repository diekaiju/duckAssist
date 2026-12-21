package org.duckassist.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

/**
 * Headless ACTION_PROCESS_TEXT handler (shown in Android's text-selection menu
 * alongside "Ask duck.ai" when enabled in Settings) that generates a @duck.com alias,
 * copies it to the clipboard, and replaces selected editable text if supported.
 */
public class DuckEmailProcessActivity extends Activity {

    private static final String TAG = "DuckEmailProcess";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences prefs = getSharedPreferences("duck_assist_prefs", MODE_PRIVATE);
        String token = prefs.getString("ddg_email_token", "").trim();
        if (token.isEmpty()) {
            Toast.makeText(this, "Set your DuckDuckGo Email API token in duckAssist Settings first.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        final boolean isReadOnly = getIntent() != null
                && getIntent().getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);

        Toast.makeText(this, "Generating @duck.com alias...", Toast.LENGTH_SHORT).show();

        Executors.newSingleThreadExecutor().execute(() -> {
            HttpsURLConnection conn = null;
            try {
                URL url = new URL("https://quack.duckduckgo.com/api/email/addresses");
                int localProxyPort = LocalProxyBridge.getInstance().getLocalPort();
                if (localProxyPort > 0) {
                    Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", localProxyPort));
                    conn = (HttpsURLConnection) url.openConnection(proxy);
                } else {
                    conn = (HttpsURLConnection) url.openConnection();
                }
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(0);
                conn.setRequestProperty("Authorization", "Bearer " + token);
                conn.setRequestProperty("Accept", "application/json");

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                    }
                }
                if (code < 200 || code >= 300) {
                    String errMsg = (code == 401 || code == 403)
                            ? "Invalid or expired DuckDuckGo Email token (HTTP " + code + ")"
                            : "Alias request failed (HTTP " + code + ")";
                    runOnUiThread(() -> {
                        Toast.makeText(DuckEmailProcessActivity.this, errMsg, Toast.LENGTH_LONG).show();
                        finish();
                    });
                    return;
                }

                JSONObject json = new JSONObject(sb.toString());
                String addr = json.optString("address", "").trim();
                if (addr.isEmpty()) {
                    runOnUiThread(() -> {
                        Toast.makeText(DuckEmailProcessActivity.this, "Empty response from DuckDuckGo.", Toast.LENGTH_SHORT).show();
                        finish();
                    });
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
                    Toast.makeText(DuckEmailProcessActivity.this, "Copied " + finalAlias + " to clipboard", Toast.LENGTH_SHORT).show();
                    if (!isReadOnly) {
                        Intent res = new Intent();
                        res.putExtra(Intent.EXTRA_PROCESS_TEXT, finalAlias);
                        setResult(RESULT_OK, res);
                    }
                    finish();
                });
            } catch (Throwable t) {
                Log.e(TAG, "Error generating alias", t);
                String msg = "Error: " + (t.getMessage() != null ? t.getMessage() : "Network failure");
                runOnUiThread(() -> {
                    Toast.makeText(DuckEmailProcessActivity.this, msg, Toast.LENGTH_LONG).show();
                    finish();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }
}
