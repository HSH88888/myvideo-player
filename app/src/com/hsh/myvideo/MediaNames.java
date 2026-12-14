package com.hsh.myvideo;

/**
 * 동영상 이름 규칙 — 확장자·MIME.
 *
 * 앱이 여는 확장자는 MDIR v1.0.33 의 `MediaRule`·`MediaScan` 과 같다:
 * `mp4 mkv webm mov avi 3gp m4v`. 그 밖의 파일은 목록에 넣지 않고, 다른 앱이 그런 파일을
 * 넘겨 주면 "재생할 수 없는 형식" 안내를 띄운 뒤 [다른 앱으로 열기] 를 권한다.
 *
 * 안드로이드에 기대지 않는 순수 자바(JVM 시험 `VideoCatalogTest`).
 */
final class MediaNames {

    /** 앱이 동영상으로 여는 확장자. */
    static final String[] VIDEO_EXTS = {
            "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v",
    };

    private MediaNames() {
    }

    /** 경로·이름의 확장자(점 없이, 소문자). 없거나 `.bashrc` 처럼 점으로 시작하면 "". */
    static String extOf(String pathOrName) {
        if (pathOrName == null) return "";
        String base = pathOrName;
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        int dot = base.lastIndexOf('.');
        if (dot <= 0 || dot + 1 >= base.length()) return "";
        return base.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
    }

    /** 이 이름이 동영상인가. */
    static boolean isVideo(String pathOrName) {
        String e = extOf(pathOrName);
        if (e.isEmpty()) return false;
        for (String x : VIDEO_EXTS) {
            if (x.equals(e)) return true;
        }
        return false;
    }

    /** 확장자 → MIME. 모르면 `video/*` (목록의 동영상은 모두 재생 대상이다). */
    static String mimeOf(String pathOrName) {
        switch (extOf(pathOrName)) {
            case "mp4":
            case "m4v":
                return "video/mp4";
            case "mkv":
                return "video/x-matroska";
            case "webm":
                return "video/webm";
            case "mov":
                return "video/quicktime";
            case "avi":
                return "video/x-msvideo";
            case "3gp":
                return "video/3gpp";
            default:
                return "video/*";
        }
    }
}
