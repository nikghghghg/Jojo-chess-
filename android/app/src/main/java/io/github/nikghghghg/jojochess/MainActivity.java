package io.github.nikghghghg.jojochess;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewAssetLoader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The whole game ships inside the app (assets/index.html) and is served from a local https address.
// Auto-update: on every start the app first tries to download the newest game from the site and keeps
// that copy; with no internet it uses the last saved copy, or the one packed in the APK.
// It also checks GitHub for a newer APK (needed only when the app itself changes) and offers to download it.
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String SITE = "https://nikghghghg.github.io/Jojo-chess-/";
    private static final String RELEASE_API = "https://api.github.com/repos/nikghghghg/Jojo-chess-/releases/tags/app";
    private static final String APK_URL = "https://github.com/nikghghghg/Jojo-chess-/releases/download/app/JoJo-Chess.apk";
    private static final int PICK = 1;
    private WebView web;
    private ValueCallback<Uri[]> pick;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        web.setBackgroundColor(0xFF1A1A22);
        setContentView(web);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setUserAgentString(s.getUserAgentString() + " JoJoChessApp/1");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost()) && "/assets/index.html".equals(u.getPath())) {
                    WebResourceResponse fresh = gameFile();
                    if (fresh != null) return fresh;
                }
                return loader.shouldInterceptRequest(u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openOutside(u);
                return true;
            }
        });
        // Lets the game's "Edit" photo button open the phone's gallery.
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (pick != null) pick.onReceiveValue(null);
                pick = cb;
                try {
                    startActivityForResult(params.createIntent(), PICK);
                } catch (Exception e) {
                    pick = null;
                    cb.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> openOutside(Uri.parse(url)));

        if (saved != null) web.restoreState(saved);
        else web.loadUrl("https://" + HOST + "/assets/index.html");

        new Thread(this::checkNewApk).start();
    }

    // Newest game from the site if it can be fetched quickly, else the last saved copy; null means use the packed one.
    private WebResourceResponse gameFile() {
        File saved = new File(getFilesDir(), "index.html");
        File tag = new File(getFilesDir(), "index.etag");
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(SITE + "index.html").openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            c.setRequestProperty("Cache-Control", "no-cache");
            // Download only when the game changed since the last start (saves mobile data).
            if (saved.length() > 100000 && tag.exists())
                c.setRequestProperty("If-None-Match", new String(readAll(new FileInputStream(tag)), StandardCharsets.UTF_8));
            int code = c.getResponseCode();
            if (code == 304 && saved.length() > 100000) return html(new FileInputStream(saved));
            if (code == 200) {
                byte[] b = readAll(c.getInputStream());
                if (b.length > 100000) {
                    File tmp = new File(getFilesDir(), "index.html.tmp");
                    try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b); }
                    tmp.renameTo(saved);
                    String et = c.getHeaderField("ETag");
                    if (et != null) try (FileOutputStream o = new FileOutputStream(tag)) { o.write(et.getBytes(StandardCharsets.UTF_8)); }
                    else tag.delete();
                    return html(new ByteArrayInputStream(b));
                }
            }
        } catch (Exception e) { }
        try {
            if (saved.length() > 100000) return html(new FileInputStream(saved));
        } catch (Exception e) { }
        return null;
    }

    private static WebResourceResponse html(InputStream in) {
        return new WebResourceResponse("text/html", "utf-8", in);
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close();
        return o.toByteArray();
    }

    // The release title ends with "build N"; a higher N than this app's version means a newer APK.
    private void checkNewApk() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(RELEASE_API).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            if (c.getResponseCode() != 200) return;
            String body = new String(readAll(c.getInputStream()), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("\"name\"\\s*:\\s*\"[^\"]*build (\\d+)\"").matcher(body);
            if (!m.find()) return;
            int latest = Integer.parseInt(m.group(1));
            int mine = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            if (latest > mine) runOnUiThread(() -> {
                if (isFinishing()) return;
                new AlertDialog.Builder(this)
                        .setTitle("New version of JoJo Chess")
                        .setMessage("A new version of the app is ready. Download and install it?")
                        .setPositiveButton("Download", (d, w) -> openOutside(Uri.parse(APK_URL)))
                        .setNegativeButton("Later", null)
                        .show();
            });
        } catch (Exception e) { }
    }

    private void openOutside(Uri u) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && pick != null) {
            pick.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            pick = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }
    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() { super.onResume(); web.onResume(); }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
