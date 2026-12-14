package com.hsh.myvideo;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;

import java.io.File;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 목록 썸네일 — 작은 그림을 만들어 캐시한다.
 *
 *  · `content://` → `ContentResolver.loadThumbnail` (Android 10+, 영상 프레임 한 장)
 *  · 파일 경로 → `ThumbnailUtils.createVideoThumbnail`
 *  · 만든 그림은 `LruCache` 에 남겨 스크롤을 되돌려도 다시 만들지 않는다.
 *  · 만드는 일은 실 두 개(백그라운드)에서만 — 화면은 멈추지 않고, 그림이 오면 그 줄만 다시 그린다.
 *
 * 실패하면 null 을 돌려주고, 목록은 도스식 `▶` 아이콘으로 대신한다(그림이 없다고 줄이 비지 않는다).
 */
final class Thumbs {

    /** 화면에 그릴 썸네일 크기 (px) — 목록 줄의 96×54dp 보다 조금 크게 만들어 선명하게. */
    private final int w;
    private final int h;

    private final LruCache<String, Bitmap> cache;
    /** 지금 만들고 있는 썸네일 — 스크롤로 같은 줄을 여러 번 그려도 한 번만 만든다. */
    private final Set<String> busy = java.util.Collections.synchronizedSet(new HashSet<String>());
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** 그림이 준비되면 부른다 (화면 다시 그리기). */
    interface OnReady {
        void onReady(String key);
    }

    Thumbs(int w, int h) {
        this.w = Math.max(1, w);
        this.h = Math.max(1, h);
        int maxKb = (int) Math.min(24 * 1024, Runtime.getRuntime().maxMemory() / 1024 / 8);
        cache = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap b) {
                return b == null ? 0 : b.getByteCount() / 1024;
            }
        };
    }

    /** 캐시에 있으면 바로, 없으면 null 을 주고 뒤에서 만든다. */
    Bitmap get(final Context c, final Clip clip, final OnReady ready) {
        if (clip == null) return null;
        final String key = clip.uri;
        Bitmap b = cache.get(key);
        if (b != null) return b;
        if (!busy.add(key)) return null;          // 이미 만들고 있다
        pool.execute(new Runnable() {
            public void run() {
                Bitmap made = null;
                try {
                    if (clip.uri.startsWith("content:")) {
                        made = c.getContentResolver().loadThumbnail(Uri.parse(clip.uri), new Size(w, h), null);
                    } else if (!clip.uri.isEmpty()) {
                        made = ThumbnailUtils.createVideoThumbnail(new File(clip.uri), new Size(w, h), null);
                    }
                } catch (Throwable ignored) {       // 없는 파일·코덱 미지원 — 아이콘으로 대신
                }
                busy.remove(key);
                if (made == null) return;
                final Bitmap got = made;
                cache.put(key, got);
                ui.post(new Runnable() {
                    public void run() {
                        if (ready != null) ready.onReady(key);
                    }
                });
            }
        });
        return null;
    }

    /** 캐시를 비운다 (새로고침). */
    void clear() {
        cache.evictAll();
    }

    /** 실을 닫는다 (화면이 사라질 때). */
    void shutdown() {
        try {
            pool.shutdownNow();
        } catch (RuntimeException ignored) {
        }
    }
}
