package com.workbuddy.funnyballstv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Android TV shell that runs the original Flash game via an embedded Ruffle player. */
public class MainActivity extends Activity {
    private static final String TAG = "FunnyBallsTV";
    private static final String ASSET_BASE = "https://appassets.androidplatform.net/";

    private WebView webView;
    private OtaUpdateManager ota;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout menuPanel;
    private TextView[] menuItems;
    private TextView statusText;
    private int menuIndex = 0;
    private boolean menuOpen = false;
    private static final String[] MENU_LABELS = {
            "继续游戏", "检查 OTA 更新", "覆盖安装更新包", "先删后装（彻底重装）", "重启游戏"
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        ota = new OtaUpdateManager(this);

        webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        webView.setBackgroundColor(Color.rgb(11, 16, 36));
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                    android.webkit.WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith(ASSET_BASE)) {
                    String path = url.substring(ASSET_BASE.length()).split("\\?", 2)[0];
                    try {
                        InputStream in = getAssets().open(path);
                        return new WebResourceResponse(mimeOf(path), null, in);
                    } catch (Exception e) {
                        Log.w(TAG, "asset missing: " + path);
                        return new WebResourceResponse("text/plain", "UTF-8", null);
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }
        });

        buildMenuOverlay();
        webView.loadUrl(ASSET_BASE + "shell.html");

        // Inject a trusted touch event to unlock WebAudio autoplay on TV boxes.
        webView.postDelayed(new Runnable() {
            @Override public void run() { unlockPlayback(); }
        }, 1800);
        webView.postDelayed(new Runnable() {
            @Override public void run() { unlockPlayback(); }
        }, 4500);
    }

    private void unlockPlayback() {
        try {
            long now = System.currentTimeMillis();
            float x = webView.getWidth() / 2f, y = webView.getHeight() / 2f;
            webView.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0));
            webView.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, x, y, 0));
            webView.evaluateJavascript("window.tvUnlock && window.tvUnlock()", null);
        } catch (Exception ignored) {
        }
    }

    private static String mimeOf(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".wasm")) return "application/wasm";
        if (path.endsWith(".swf")) return "application/x-shockwave-flash";
        return "application/octet-stream";
    }

    private void buildMenuOverlay() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#E80B1024"));
        root.setGravity(Gravity.CENTER);
        root.setVisibility(View.GONE);
        root.setClickable(true);
        menuPanel = root;

        TextView title = new TextView(this);
        title.setText("搞怪碰碰球");
        title.setTextColor(Color.parseColor("#FFE066"));
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, 24);
        root.addView(title);

        statusText = new TextView(this);
        statusText.setTextColor(Color.parseColor("#A5B4FC"));
        statusText.setTextSize(17);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, 0, 0, 22);
        root.addView(statusText);

        menuItems = new TextView[MENU_LABELS.length];
        for (int i = 0; i < MENU_LABELS.length; i++) {
            TextView item = new TextView(this);
            item.setText(MENU_LABELS[i]);
            item.setTextSize(22);
            item.setGravity(Gravity.CENTER);
            item.setPadding(28, 16, 28, 16);
            item.setMinWidth(420);
            root.addView(item);
            menuItems[i] = item;
        }
        TextView hint = new TextView(this);
        hint.setText("方向键选择 · OK 确认 · 返回 关闭菜单");
        hint.setTextColor(Color.parseColor("#8892B0"));
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, 28, 0, 0);
        root.addView(hint);

        setContentView(new FrameLayoutCompat(this, webView, root));
        refreshMenu();
    }

    private static class FrameLayoutCompat extends ViewGroup {
        final View content, overlay;
        FrameLayoutCompat(Activity a, View content, View overlay) {
            super(a);
            this.content = content;
            this.overlay = overlay;
            addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            content.layout(0, 0, r - l, b - t);
            overlay.layout(0, 0, r - l, b - t);
        }
    }

    private void refreshMenu() {
        for (int i = 0; i < menuItems.length; i++) {
            boolean active = i == menuIndex;
            menuItems[i].setTextColor(active ? Color.parseColor("#111836") : Color.parseColor("#E6ECFF"));
            menuItems[i].setBackgroundColor(active ? Color.parseColor("#FFD166") : Color.parseColor("#1B2447"));
        }
    }

    private void setMenuOpen(boolean open) {
        menuOpen = open;
        menuPanel.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) refreshMenu();
    }

    private void setStatus(final String text) {
        handler.post(new Runnable() {
            @Override public void run() { statusText.setText(text); }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (menuOpen) {
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                    setMenuOpen(false);
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    menuIndex = (menuIndex + menuItems.length - 1) % menuItems.length;
                    refreshMenu();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    menuIndex = (menuIndex + 1) % menuItems.length;
                    refreshMenu();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    runMenuAction(menuIndex);
                    return true;
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BACK) {
                setMenuOpen(true);
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) return js("window.tvMove(0,-1)");
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) return js("window.tvMove(0,1)");
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) return js("window.tvMove(-1,0)");
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) return js("window.tvMove(1,0)");
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_NUMPAD_ENTER) return js("window.tvClick()");
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean js(String script) {
        webView.evaluateJavascript(script, null);
        return true;
    }

    private void runMenuAction(int action) {
        setMenuOpen(false);
        switch (action) {
            case 0:
                break;
            case 1:
                checkOta();
                break;
            case 2:
                doInstall(false);
                break;
            case 3:
                doInstall(true);
                break;
            case 4:
                js("window.tvRestart && window.tvRestart()");
                break;
        }
    }

    private void checkOta() {
        setStatus("正在检查 OTA 更新...");
        setMenuOpen(true);
        ota.check(new OtaUpdateManager.CheckCallback() {
            @Override public void onUpdateFound(final String version, final String apkUrl) {
                handler.post(new Runnable() {
                    @Override public void run() {
                        setStatus("发现新版本 " + version + "，正在下载...");
                        ota.download(apkUrl, new OtaUpdateManager.DownloadCallback() {
                            @Override public void onProgress(int percent) {
                                setStatus("下载新版本 " + version + "：" + percent + "%");
                            }
                            @Override public void onDone(File apk) {
                                setStatus("下载完成，准备安装...");
                                installOtaApk(apk, false);
                            }
                            @Override public void onError(String message) {
                                setStatus(message);
                                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                });
            }
            @Override public void onUpToDate() {
                setStatus("当前已是最新版本");
                Toast.makeText(MainActivity.this, "当前已是最新版本", Toast.LENGTH_SHORT).show();
            }
            @Override public void onError(String message) {
                setStatus(message);
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void doInstall(boolean cleanFirst) {
        File apk = ota.getApkFile();
        if (!apk.exists() || apk.length() < 10240) {
            Toast.makeText(this, "没有本地更新包，请先检查 OTA 更新", Toast.LENGTH_LONG).show();
            return;
        }
        installOtaApk(apk, cleanFirst);
    }

    private void installOtaApk(File apk, boolean cleanFirst) {
        boolean ok = ota.installWithFallback(apk, cleanFirst);
        if (ok) {
            setStatus("已启动安装，请稍候...");
            Toast.makeText(this, "已启动安装", Toast.LENGTH_SHORT).show();
        } else {
            String msg = "无法静默安装，请打开系统安装界面确认";
            setStatus(msg);
            ota.install(apk);
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
