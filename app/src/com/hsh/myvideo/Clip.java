package com.hsh.myvideo;

/**
 * 동영상 한 편 — 목록에 보여 주고 재생기에 넘기는 데 필요한 것만 담는다.
 *
 *  · {@link #uri}  재생에 쓰는 주소. MediaStore 에서 얻은 `content://media/external/video/media/123` 이거나,
 *    다른 앱이 파일 경로로 넘겨 준 `/storage/…/a.mp4` 다. `VideoPlayer` 가 이 값으로 `MediaPlayer` 를 연다.
 *  · {@link #path} 목록 정렬·폴더 묶기·이름에 쓰는 실제 파일 경로(모르면 "").
 *  · {@link #mtime} 은 유닉스 초(MediaStore `DATE_MODIFIED`), {@link #durationMs} 는 밀리초.
 *
 * 안드로이드에 기대지 않는 순수 자바라 JVM 단위 시험(`VideoCatalogTest`)이 그대로 만든다.
 */
final class Clip {

    /** 재생 주소 — `content://…` 또는 `/storage/…`. 비어 있으면 재생할 수 없다. */
    final String uri;
    /** 실제 파일 경로 — 모르면 "". */
    final String path;
    /** 보여 줄 이름 (`IMG_0421.mp4`). */
    final String name;
    /** 바이트. 모르면 0. */
    final long size;
    /** 유닉스 초. 모르면 0. */
    final long mtime;
    /** 재생 길이(ms). 모르면 0 — 재생기가 알려 주면 채운다. */
    long durationMs;

    Clip(String uri, String path, String name, long size, long mtime, long durationMs) {
        this.uri = uri == null ? "" : uri;
        this.path = path == null ? "" : path;
        String p = this.path.isEmpty() ? this.uri : this.path;
        this.name = (name == null || name.isEmpty()) ? nameOf(p) : name;
        this.size = size < 0 ? 0 : size;
        this.mtime = mtime < 0 ? 0 : mtime;
        this.durationMs = durationMs < 0 ? 0 : durationMs;
    }

    /** 이 편을 폴더로 묶을 때 쓰는 부모 경로 — 경로를 모르면 "". */
    String folder() {
        String p = path.isEmpty() ? uri : path;
        if (p.startsWith("content://")) return "";
        int end = p.length();
        while (end > 0 && p.charAt(end - 1) == '/') end--;
        int slash = p.lastIndexOf('/', end - 1);
        if (slash <= 0) return "";
        return p.substring(0, slash);
    }

    /** 폴더 이름 (`/storage/…/DCIM/Camera` → `Camera`). */
    String folderName() {
        String f = folder();
        if (f.isEmpty()) return "";
        int slash = f.lastIndexOf('/');
        String n = slash < 0 ? f : f.substring(slash + 1);
        return n.isEmpty() ? f : n;
    }

    /** 확장자(점 없이 소문자). */
    String ext() {
        return MediaNames.extOf(name.isEmpty() ? uri : name);
    }

    /** 재생기가 알아낸 길이를 채운다 (목록의 재생시간 표시가 바로 바뀐다). */
    void setDuration(long ms) {
        if (ms > 0) durationMs = ms;
    }

    /** 경로의 마지막 이름 — `/a/b/c.mp4` → `c.mp4`. */
    static String nameOf(String pathOrUri) {
        if (pathOrUri == null) return "";
        String p = pathOrUri;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        int end = p.length();
        while (end > 0 && p.charAt(end - 1) == '/') end--;
        int slash = p.lastIndexOf('/', end - 1);
        return end <= 0 ? "" : p.substring(slash + 1, end);
    }

    @Override
    public String toString() {
        return name + " (" + uri + ")";
    }
}
