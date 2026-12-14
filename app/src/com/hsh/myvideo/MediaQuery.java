package com.hsh.myvideo;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.util.ArrayList;

/**
 * 기기 안 동영상 목록 — `MediaStore.Video` 를 한 번에 읽는다(안드로이드 의존).
 *
 *  · `SIZE > 0` 만 — 재생할 수 없는 0바이트 항목을 거른다.
 *  · 정렬은 `DATE_MODIFIED DESC` 로 받아 오고, 실제 순서는 Rust/Java 엔진(`VideoCatalog`)이 잡는다.
 *  · 재생 주소는 `content://media/external/video/media/<id>` — 파일 경로(`_data`)는 정렬·폴더 묶기에만 쓴다
 *    (Android 10+ 범위 저장소에서도 이 주소로 재생된다).
 *
 * 다른 앱이 `ACTION_VIEW` 로 넘긴 동영상 하나는 {@link #one}, 그 폴더의 이웃은 {@link #siblings} 가 읽는다.
 */
final class MediaQuery {

    private MediaQuery() {
    }

    /** 기기 전체 동영상 — 최신순으로 정렬된 원본 목록(정렬은 부르는 쪽이 다시 잡는다). */
    static ArrayList<Clip> all(ContentResolver cr) {
        ArrayList<Clip> out = new ArrayList<Clip>();
        if (cr == null) return out;
        String[] proj = {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.RELATIVE_PATH,
        };
        Cursor c = null;
        try {
            c = cr.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
                    MediaStore.Video.Media.SIZE + " > 0", null,
                    MediaStore.Video.Media.DATE_MODIFIED + " DESC");
            if (c == null) return out;
            int idCol = c.getColumnIndex(MediaStore.Video.Media._ID);
            int nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
            int sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE);
            int timeCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED);
            int durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION);
            int dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA);
            int relCol = c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH);
            while (c.moveToNext() && out.size() < VideoCatalog.MAX_ITEMS) {
                long id = idCol >= 0 ? c.getLong(idCol) : -1;
                String name = nameCol >= 0 ? c.getString(nameCol) : null;
                long size = sizeCol >= 0 ? c.getLong(sizeCol) : 0;
                long mtime = timeCol >= 0 ? c.getLong(timeCol) : 0;
                long dur = durCol >= 0 ? c.getLong(durCol) : 0;
                String path = dataCol >= 0 ? c.getString(dataCol) : "";
                if (path == null) path = "";
                if (path.isEmpty() && relCol >= 0) {
                    // DATA 가 비는 기기(Android 13+ 일부) — RELATIVE_PATH 로 폴더를 살린다
                    String rel = c.getString(relCol);
                    if (rel != null && !rel.isEmpty()) {
                        path = "/storage/emulated/0/" + rel.replaceAll("/+$", "") + "/" + (name == null ? "" : name);
                    }
                }
                String uri = id >= 0
                        ? ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                        : (path.isEmpty() ? "" : path);
                if (uri.isEmpty()) continue;
                Clip clip = new Clip(uri, path, name, size, mtime, dur);
                // MediaStore.Video 에도 앱이 열지 않는 형식이 섞인다 — 여는 확장자만 남긴다.
                if (!MediaNames.isVideo(clip.name) && !MediaNames.isVideo(path)) continue;
                out.add(clip);
            }
        } catch (RuntimeException e) {
            return out;         // 권한이 없거나 MediaStore 가 응답하지 않으면 빈 목록
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (RuntimeException ignored) {
                }
            }
        }
        return out;
    }

    /**
     * 다른 앱이 넘긴 동영상 하나 — `content://`·`file://`·파일 경로 모두 받는다.
     * 이름·크기·길이를 MediaStore(또는 OpenableColumns)에서 읽고, 못 읽으면 주소로 만든다.
     */
    static Clip one(ContentResolver cr, Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        String path = "";
        String name = null;
        long size = 0;
        long mtime = 0;
        long dur = 0;
        if ("file".equals(scheme)) {
            path = uri.getPath() == null ? "" : uri.getPath();
            name = Clip.nameOf(path);
        } else if (scheme == null || scheme.isEmpty()) {
            path = uri.toString();
            name = Clip.nameOf(path);
        }
        if (cr != null && "content".equals(scheme)) {
            String[] proj = {
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.DATE_MODIFIED,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.DATA,
            };
            Cursor c = null;
            try {
                c = cr.query(uri, proj, null, null, null);
                if (c != null && c.moveToFirst()) {
                    int nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
                    int sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE);
                    int timeCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED);
                    int durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION);
                    int dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA);
                    if (nameCol >= 0) name = c.getString(nameCol);
                    if (sizeCol >= 0) size = c.getLong(sizeCol);
                    if (timeCol >= 0) mtime = c.getLong(timeCol);
                    if (durCol >= 0) dur = c.getLong(durCol);
                    if (dataCol >= 0) {
                        String d = c.getString(dataCol);
                        if (d != null) path = d;
                    }
                }
            } catch (RuntimeException ignored) {
            } finally {
                if (c != null) {
                    try {
                        c.close();
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            if (name == null) {
                // MediaStore 가 모르는 주소(다운로드·클라우드 앱이 넘긴 것) — 이름만 물어본다
                Cursor n = null;
                try {
                    n = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                            null, null, null);
                    if (n != null && n.moveToFirst()) {
                        int nc = n.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int sc = n.getColumnIndex(OpenableColumns.SIZE);
                        if (nc >= 0) name = n.getString(nc);
                        if (sc >= 0) size = n.getLong(sc);
                    }
                } catch (RuntimeException ignored) {
                } finally {
                    if (n != null) {
                        try {
                            n.close();
                        } catch (RuntimeException ignored) {
                        }
                    }
                }
            }
        }
        if (name == null || name.isEmpty()) name = Clip.nameOf(uri.toString());
        // file:// 은 재생기가 파일 경로로만 읽는다 — 순수 경로로 바꿔 둔다.
        String playUri = ("file".equals(scheme) || scheme == null || scheme.isEmpty()) && !path.isEmpty()
                ? path : uri.toString();
        return new Clip(playUri, path, name, size, mtime, dur);
    }

    /**
     * 같은 폴더의 동영상들 — 넘겨받은 동영상이 그 안에 있으면 그 목록으로 ◀ ▶ 를 넘길 수 있다.
     * 폴더를 모르면(경로가 없으면) 그 한 편만 담은 목록을 돌려준다.
     */
    static ArrayList<Clip> siblings(ContentResolver cr, Clip target) {
        ArrayList<Clip> out = new ArrayList<Clip>();
        if (target == null) return out;
        out.add(target);
        String folder = target.folder();
        if (folder.isEmpty() || cr == null) return out;
        ArrayList<Clip> all = all(cr);
        ArrayList<Clip> same = new ArrayList<Clip>();
        for (Clip c : all) {
            if (c.folder().equals(folder)) same.add(c);
        }
        if (same.isEmpty()) return out;
        ArrayList<Clip> sorted = VideoCatalog.sortRecent(same);
        if (VideoCatalog.indexOf(sorted, target) < 0) sorted.add(target);
        return sorted;
    }
}
