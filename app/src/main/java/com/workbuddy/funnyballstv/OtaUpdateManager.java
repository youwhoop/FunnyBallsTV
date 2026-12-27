package com.workbuddy.funnyballstv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dependency-free OTA updater: check GitHub Releases (or a direct APK URL), download, install. */
public class OtaUpdateManager {
    private static final String TAG = "FunnyBallsOTA";
    private static final String PREF_NAME = "funnyballs_tv";
    public static final String PREF_OTA_URL = "ota_url";
    public static final String PREF_LAST_CHECK = "ota_last_check";
    public static final String PREF_LATEST_VERSION = "ota_latest_version";
    public static final String PREF_LATEST_APK = "ota_latest_apk";
    public static final String ACTION_SET_OTA_URL = "com.workbuddy.funnyballstv.SET_OTA_URL";
    public static final String DEFAULT_OTA_URL =
            "https://api.github.com/repos/youwhoop/FunnyBallsTV/releases/latest";
    public static final String MIRROR_PREFIX = "https://gh-proxy.com/";

    private static final int TIMEOUT_MS = 15000;
    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public interface CheckCallback {
        void onUpdateFound(String version, String apkUrl);
        void onUpToDate();
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDone(File apk);
        void onError(String message);
    }

    public static class UpdateInfo {
        public final String version;
        public final String apkUrl;
        public UpdateInfo(String version, String apkUrl) {
            this.version = version;
            this.apkUrl = apkUrl;
        }
    }

    public OtaUpdateManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public String getOtaUrl() {
        String saved = prefs().getString(PREF_OTA_URL, "");
        return saved.isEmpty() ? DEFAULT_OTA_URL : saved;
    }

    public void setOtaUrl(String url) {
        prefs().edit().putString(PREF_OTA_URL, url == null ? "" : url.trim()).apply();
    }

    public String cachedLatestVersion() {
        return prefs().getString(PREF_LATEST_VERSION, "");
    }

    public String cachedLatestApk() {
        return prefs().getString(PREF_LATEST_APK, "");
    }

    public long lastCheckTime() {
        return prefs().getLong(PREF_LAST_CHECK, 0L);
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public File getApkFile() {
        File dir = new File(context.getCacheDir(), "ota");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "update.apk");
    }

    /** Check for a new version against the configured OTA URL. */
    public void check(final CheckCallback callback) {
        final String url = getOtaUrl();
        if (url.isEmpty()) {
            callback.onError("尚未配置 OTA 更新地址");
            return;
        }
        executor.execute(new Runnable() {
            @Override public void run() {
                try {
                    String body = isApkUrl(url) ? "" : fetchWithMirror(url);
                    UpdateInfo info = isApkUrl(url) ? parseDirectApk(url) : parseGithubRelease(body);
                    prefs().edit().putLong(PREF_LAST_CHECK, System.currentTimeMillis()).apply();
                    if (info == null) {
                        callback.onError("未找到可安装的 APK 发布包");
                        return;
                    }
                    String current = currentVersion();
                    if (compareVersion(info.version, current) > 0) {
                        prefs().edit()
                                .putString(PREF_LATEST_VERSION, info.version)
                                .putString(PREF_LATEST_APK, info.apkUrl)
                                .apply();
                        callback.onUpdateFound(info.version, info.apkUrl);
                    } else {
                        prefs().edit().putString(PREF_LATEST_VERSION, "").apply();
                        callback.onUpToDate();
                    }
                } catch (final Exception e) {
                    Log.w(TAG, "check failed", e);
                    callback.onError("检查失败：" + e.getMessage());
                }
            }
        });
    }

    private String fetchWithMirror(String url) throws Exception {
        try {
            return httpGet(url);
        } catch (Exception e) {
            if (url.startsWith("https://github.com/") || url.startsWith("https://api.github.com/")) {
                return httpGet(MIRROR_PREFIX + url);
            }
            throw e;
        }
    }

    /** Download the APK with progress callbacks; automatically falls back to a mirror. */
    public void download(final String url, final DownloadCallback callback) {
        executor.execute(new Runnable() {
            @Override public void run() {
                List<String> candidates = new ArrayList<>();
                candidates.add(url);
                if (url.startsWith("https://github.com/")) candidates.add(MIRROR_PREFIX + url);
                Exception lastError = null;
                for (String candidate : candidates) {
                    try {
                        downloadOnce(candidate, callback);
                        return;
                    } catch (Exception e) {
                        lastError = e;
                        Log.w(TAG, "download from " + candidate + " failed", e);
                    }
                }
                callback.onError("下载失败：" + (lastError != null ? lastError.getMessage() : "未知错误"));
            }
        });
    }

    private void downloadOnce(String url, DownloadCallback callback) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "FunnyBallsTV-OTA");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            long total = conn.getContentLengthLong();
            File finalFile = getApkFile();
            File partFile = new File(finalFile.getParentFile(), "update.apk.part");
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(partFile);
            byte[] buf = new byte[16384];
            long read = 0;
            int n;
            int lastPercent = -1;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                read += n;
                if (total > 0) {
                    int pct = (int) (read * 100 / total);
                    if (pct != lastPercent) {
                        lastPercent = pct;
                        callback.onProgress(pct);
                    }
                }
            }
            out.flush();
            out.close();
            in.close();
            if (read < 10240) throw new IllegalStateException("下载文件过小，可能不是有效 APK");
            if (finalFile.exists()) finalFile.delete();
            if (!partFile.renameTo(finalFile)) throw new IllegalStateException("无法保存 APK 文件");
            callback.onDone(finalFile);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || context.getPackageManager().canRequestPackageInstalls();
    }

    public void openInstallPermissionSettings(Activity activity) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                Uri uri = Uri.parse("package:" + context.getPackageName());
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri));
            } catch (ActivityNotFoundException ignored) {
                // Some TV boxes hide this setting; grant via ADB instead.
            }
        }
    }

    /**
     * Install via shell when available, with a clean uninstall-then-install fallback.
     * Same signing certificate means normal upgrade succeeds in place (compatible with
     * the tvbox-patch OTA updater); only if that fails do we remove and reinstall so
     * unrelated install errors do not block the update.
     */
    public boolean installWithFallback(File apk, boolean cleanFirst) {
        if (apk == null || !apk.exists()) return false;
        String pkg = context.getPackageName();
        String path = apk.getAbsolutePath();
        String overwrite = "pm install -r \"" + path + "\"";
        String clean = "pm uninstall -k " + pkg + " && pm install -r \"" + path + "\"";
        String cmd = cleanFirst ? clean : "(" + overwrite + ") || (" + clean + ")";
        if (runShell(cmd)) return true;
        // Try direct shell without su (some TV boxes run adb shell as root).
        if (runShellRaw(cmd)) return true;
        return false;
    }

    private boolean runShell(String command) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            int rc = p.waitFor();
            p.destroy();
            return rc == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean runShellRaw(String command) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", command});
            int rc = p.waitFor();
            p.destroy();
            return rc == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Trigger the system package installer for the downloaded APK. */
    public void install(File apk) {
        Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 24) {
            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(context.getPackageName() + ".otaapk")
                    .path("update.apk")
                    .build();
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            intent.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
        }
        context.startActivity(intent);
    }

    private String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "FunnyBallsTV-OTA");
        conn.setRequestProperty("Accept", "application/vnd.github+json, application/json");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalStateException("HTTP " + code);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append('\n');
            reader.close();
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static boolean isApkUrl(String url) {
        String clean = url.split("\\?", 2)[0].toLowerCase();
        return clean.endsWith(".apk");
    }

    private static UpdateInfo parseDirectApk(String url) {
        String name = url.split("\\?", 2)[0];
        name = name.substring(name.lastIndexOf('/') + 1);
        Matcher m = Pattern.compile("v?(\\d+\\.\\d+(?:\\.\\d+)?)", Pattern.CASE_INSENSITIVE).matcher(name);
        String version = m.find() ? m.group(1) : "999.0.0";
        return new UpdateInfo(version, url);
    }

    private static UpdateInfo parseGithubRelease(String json) {
        Matcher tag = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        if (!tag.find()) return null;
        String version = tag.group(1).replace("\\/", "/").replaceFirst("^[vV]", "");
        Matcher asset = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"")
                .matcher(json);
        if (!asset.find()) return null;
        String apkUrl = asset.group(1).replace("\\/", "/");
        return new UpdateInfo(version, apkUrl);
    }

    private String currentVersion() {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    /** Compare dotted numeric versions such as 1.2.0 vs 1.10.1. */
    public static int compareVersion(String a, String b) {
        if (a == null) a = "0";
        if (b == null) b = "0";
        String[] pa = a.replaceFirst("^[vV]", "").split("\\.");
        String[] pb = b.replaceFirst("^[vV]", "").split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = parsePart(i < pa.length ? pa[i] : "0");
            int vb = parsePart(i < pb.length ? pb[i] : "0");
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parsePart(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }
}
