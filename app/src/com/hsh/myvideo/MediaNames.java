package com.hsh.myvideo;

/**
 * 동영상 이름 규칙 — 확장자·MIME.
 *
 * v1.1.0 부터 **전 포맷**을 연다(22개):
 * `mp4 mkv webm mov avi 3gp m4v ts m2ts mts flv f4v wmv asf ogv mpg mpeg vob rm rmvb divx xvid`.
 *
 * 확장자는 어디까지나 **목록에 넣을지**를 정하는 기준이다. 실제 형식은 재생기가 파일 머리
 * (매직바이트)로 다시 확인한다(`RustEngineNative.detectFormat`) — `.mp4` 로 저장된 MKV,
 * 확장자 없는 파일도 그릴 수 있다.
 *
 * 안드로이드에 기대지 않는 순수 자바(JVM 시험 `ClipTest`).
 */
final class MediaNames {

    /** 앱이 동영상으로 여는 확장자 (v1.1.0 — 22개). Rust `video::VIDEO_EXTS` 와 같다. */
    static final String[] VIDEO_EXTS = {
            "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "m2ts", "mts", "flv", "f4v",
            "wmv", "asf", "ogv", "mpg", "mpeg", "vob", "rm", "rmvb", "divx", "xvid",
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
            case "divx":
            case "xvid":
                return "video/x-msvideo";
            case "3gp":
                return "video/3gpp";
            case "ts":
            case "m2ts":
            case "mts":
                return "video/mp2t";
            case "flv":
            case "f4v":
                return "video/x-flv";
            case "wmv":
            case "asf":
                return "video/x-ms-wmv";
            case "ogv":
                return "video/ogg";
            case "mpg":
            case "mpeg":
            case "vob":
                return "video/mpeg";
            case "rm":
            case "rmvb":
                return "application/vnd.rn-realmedia-vbr";
            default:
                return "video/*";
        }
    }
}
