package com.hsh.myvideo;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;

import java.io.File;

/**
 * 파일 하나를 안드로이드 설치기·다른 앱에 넘기는 최소 도우미.
 *
 *  · {@link #installIntent(String)}  내려받은 `.apk` 를 **우리 content:// 주소**로 설치기에 넘긴다
 *    (`UpdateProvider` 가 읽기 전용으로 내준다 — Android 7+ 에서 `file://` 는 막혀 있다).
 *  · {@link #unknownSourcesAllowed(Context)}  `출처를 알 수 없는 앱 설치` 가 켜져 있는가
 *  · {@link #openUnknownSourcesSettings(Activity)}  그 설정 화면을 이 앱 항목으로 연다
 *
 * MDIR v1.0.33 의 `FileOpen`·`OpenRule` 에서 동영상 앱에 필요한 부분만 줄였다.
 */
final class Files {

    /** {@link UpdateProvider} 의 authority — AndroidManifest 의 android:authorities 와 같아야 한다. */
    static final String AUTHORITY = "com.hsh.myvideo.files";
    /** content:// 경로의 첫 조각. */
    static final String URI_ROOT = "p";
    static final String MIME_APK = "application/vnd.android.package-archive";

    private Files() {
    }

    /** 파일 이름 (`/a/b/myvideo-player-1.0.0.apk` → `myvideo-player-1.0.0.apk`). */
    static String nameOf(String path) {
        if (path == null) return "";
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    /** 절대 경로 → 우리 content:// 주소 (조각마다 퍼센트 인코딩). */
    static Uri uriFor(String absPath) {
        StringBuilder sb = new StringBuilder("content://").append(AUTHORITY).append("/").append(URI_ROOT);
        String p = absPath == null ? "/" : absPath;
        for (String seg : p.split("/")) {
            if (seg.isEmpty()) continue;
            sb.append('/').append(Uri.encode(seg));
        }
        return Uri.parse(sb.toString());
    }

    /** content:// 의 인코딩된 경로 → 절대 경로. 우리 형식이 아니면 null. */
    static String pathOf(String uriPath) {
        if (uriPath == null) return null;
        String p = uriPath.startsWith("/") ? uriPath.substring(1) : uriPath;
        if (p.equals(URI_ROOT)) return "/";
        if (!p.startsWith(URI_ROOT + "/")) return null;
        String rest = p.substring(URI_ROOT.length() + 1);
        StringBuilder sb = new StringBuilder();
        for (String raw : rest.split("/", -1)) {
            if (raw.isEmpty()) return null;
            String seg = Uri.decode(raw);
            if (seg == null || seg.isEmpty()) return null;
            if (seg.equals(".") || seg.equals("..")) return null;
            if (seg.indexOf('/') >= 0 || seg.indexOf('\0') >= 0) return null;
            sb.append('/').append(seg);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 이 앱의 개인 폴더(캐시) 안인가 — 다른 곳의 파일은 넘기지 않는다. */
    static boolean underAppCache(Context c, String path) {
        if (c == null || path == null || !path.startsWith("/")) return false;
        try {
            String cache = c.getCacheDir().getAbsolutePath();
            return path.equals(cache) || path.startsWith(cache + "/");
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 출처를 알 수 없는 앱 설치가 허용돼 있는가. */
    static boolean unknownSourcesAllowed(Context c) {
        try {
            return c.getPackageManager().canRequestPackageInstalls();
        } catch (RuntimeException e) {
            return true;            // 물어볼 수 없는 옛 기기 — 설치기가 직접 판단한다
        }
    }

    /** 이 앱의 '출처를 알 수 없는 앱 설치' 설정 화면을 연다. 열었으면 true. */
    static boolean openUnknownSourcesSettings(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            i.setData(Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            return true;
        } catch (ActivityNotFoundException e) {
            try {
                a.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** `.apk` 를 패키지 설치기로 넘기는 인텐트 — 우리 provider 가 읽기 전용으로 내준다. */
    static Intent installIntent(String path) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uriFor(path), MIME_APK);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    /** 그 패키지를 받을 수 있는 설치기가 있는가 (없으면 안내만). */
    static boolean hasInstaller(Context c, Intent i) {
        try {
            PackageManager pm = c.getPackageManager();
            return pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).size() > 0;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** `.apk` 파일인가. */
    static boolean isApk(String pathOrName) {
        return "apk".equals(MediaNames.extOf(pathOrName));
    }

    /** 파일이 실존하는 일반 파일인가. */
    static boolean isFile(String path) {
        try {
            File f = new File(path);
            return f.isFile();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
