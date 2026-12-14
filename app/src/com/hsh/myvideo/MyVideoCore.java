package com.hsh.myvideo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 순수 Rust 엔진(`libmyvideo.so`, `rust/myvideo-core`)과 이어지는 다리.
 *
 * 동영상 앱에서 Java 만으로 두면 곳곳에 흩어지는 계산 — **시간·크기 글자, 최신순 정렬,
 * 이름 찾기, 목록 이동(이전/다음)·범위 붙잡기** — 을 Rust 가 맡는다. 안드로이드 쪽은
 * `MediaPlayer`·`MediaStore`·화면뿐이고, 이 클래스가 그 경계다.
 *
 * Rust 를 못 쓰는 자리(라이브러리를 못 읽었거나 호스트 JVM 시험)에서는 **같은 규칙의 순수 자바**
 * 구현으로 조용히 넘어간다 — 앱이 멈추거나 값이 달라지지 않게 두 쪽 규칙을 맞춰 두었다.
 * `cargo test`(Rust)와 `tools/unittest`(JVM)가 같은 값을 확인한다.
 */
public final class MyVideoCore {

    /** Rust 라이브러리를 읽었는가. 한 번만 정한다. */
    private static final boolean NATIVE = load();

    /** 이 앱이 쓰는 엔진 버전 (Rust `version()`). */
    static final String CORE = "myvideo-core 1.0.0";

    private MyVideoCore() {
    }

    private static boolean load() {
        try {
            System.loadLibrary("myvideo");
            return true;
        } catch (Throwable t) {         // UnsatisfiedLinkError 포함 — 없으면 자바로 간다
            return false;
        }
    }

    /** Rust 엔진을 쓰고 있는가 (상태줄·시험용). */
    static boolean nativeReady() {
        return NATIVE;
    }

    /** 엔진 이름 — `myvideo-core 1.0.0 (Rust)` 또는 `(Java)`. */
    static String engineLabel() {
        return NATIVE ? CORE + " (Rust)" : CORE + " (Java)";
    }

    public static native String nativeVersion();

    private static native String nativeTime(long ms);

    private static native String nativeSize(long bytes);

    private static native String nativeCount(int index, int count);

    private static native String nativePercent(float f);

    private static native int[] nativeSortRecent(long[] mtime, String[] names, String[] paths);

    private static native int[] nativeFilter(String[] names, String query);

    private static native int nativeStep(int index, int count, int delta);

    private static native int nativeClamp(int index, int count);

    // ────────────────────────────────────── 글자

    /** `0:07` · `1:02:03`. */
    static String time(long ms) {
        if (NATIVE) {
            try {
                String s = nativeTime(ms);
                if (s != null && !s.isEmpty()) return s;
            } catch (Throwable ignored) {
            }
        }
        return VideoFmt.time(ms);
    }

    /** `812B` · `128K` · `1.4G`. */
    static String size(long bytes) {
        if (NATIVE) {
            try {
                String s = nativeSize(bytes);
                if (s != null && !s.isEmpty()) return s;
            } catch (Throwable ignored) {
            }
        }
        return VideoFmt.size(bytes);
    }

    /** `3 / 12`. */
    static String count(int index, int count) {
        if (NATIVE) {
            try {
                String s = nativeCount(index, count);
                if (s != null && !s.isEmpty()) return s;
            } catch (Throwable ignored) {
            }
        }
        return VideoFmt.count(index, count);
    }

    /** `50%`. */
    static String percent(float f) {
        if (NATIVE) {
            try {
                String s = nativePercent(f);
                if (s != null && !s.isEmpty()) return s;
            } catch (Throwable ignored) {
            }
        }
        return VideoFmt.percent(f);
    }

    // ────────────────────────────────────── 목록

    /**
     * 최신순 정렬 — 돌려주는 값은 **원래 목록의 번호**를 새 순서대로 늘어놓은 배열이다.
     * 규칙: 수정 시각 내림차순 → 이름(소문자) 오름차순 → 이름 → 경로.
     */
    static int[] sortRecentOrder(long[] mtime, String[] names, String[] paths) {
        int n = mtime == null ? 0 : mtime.length;
        if (n > 0 && NATIVE) {
            try {
                int[] r = nativeSortRecent(mtime, names, paths);
                if (r != null && r.length == n) return r;
            } catch (Throwable ignored) {
            }
        }
        return sortRecentJava(mtime, names, paths);
    }

    /** 이름에 `query` 가 든 번호만, 원래 순서대로. */
    static int[] filterOrder(String[] names, String query) {
        int n = names == null ? 0 : names.length;
        if (n > 0 && NATIVE) {
            try {
                int[] r = nativeFilter(names, query);
                if (r != null) return r;
            } catch (Throwable ignored) {
            }
        }
        return filterJava(names, query);
    }

    /** 목록에서 delta 칸 — 목록 밖이면 -1. */
    static int step(int index, int count, int delta) {
        if (NATIVE) {
            try {
                return nativeStep(index, count, delta);
            } catch (Throwable ignored) {
            }
        }
        if (count <= 0 || index < 0) return -1;
        int i = index + delta;
        return (i < 0 || i >= count) ? -1 : i;
    }

    /** 0 ~ count-1 로 붙잡기 (빈 목록이면 0). */
    static int clamp(int index, int count) {
        if (NATIVE) {
            try {
                return nativeClamp(index, count);
            } catch (Throwable ignored) {
            }
        }
        if (count <= 0) return 0;
        if (index < 0) return 0;
        return index > count - 1 ? count - 1 : index;
    }

    // ────────────────────────────────────── 자바 폴백 (Rust 와 같은 규칙)

    static int[] sortRecentJava(long[] mtime, String[] names, String[] paths) {
        int n = mtime == null ? 0 : mtime.length;
        ArrayList<Integer> idx = new ArrayList<Integer>(n);
        for (int i = 0; i < n; i++) idx.add(i);
        Collections.sort(idx, new Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                long ma = mtime[a], mb = mtime[b];
                if (ma != mb) return ma > mb ? -1 : 1;
                String na = nameAt(names, a), nb = nameAt(names, b);
                int c = lower(na).compareTo(lower(nb));
                if (c != 0) return c;
                c = na.compareTo(nb);
                if (c != 0) return c;
                return pathAt(paths, a).compareTo(pathAt(paths, b));
            }
        });
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = idx.get(i);
        return out;
    }

    static int[] filterJava(String[] names, String query) {
        int n = names == null ? 0 : names.length;
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            int[] all = new int[n];
            for (int i = 0; i < n; i++) all[i] = i;
            return all;
        }
        String ql = lower(q);
        ArrayList<Integer> keep = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            if (lower(nameAt(names, i)).contains(ql)) keep.add(i);
        }
        int[] out = new int[keep.size()];
        for (int i = 0; i < out.length; i++) out[i] = keep.get(i);
        return out;
    }

    private static String nameAt(String[] a, int i) {
        return a != null && i >= 0 && i < a.length && a[i] != null ? a[i] : "";
    }

    private static String pathAt(String[] a, int i) {
        return a != null && i >= 0 && i < a.length && a[i] != null ? a[i] : "";
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    /** 화면 상태줄에 쓸 짧은 설명 (시험·안내). */
    static String describe() {
        return engineLabel();
    }

    /** 정렬 결과를 사람이 읽는 이름 목록으로 (시험에서 쓰기 쉽게). */
    static List<String> sortedNames(long[] mtime, String[] names, String[] paths) {
        int[] order = sortRecentOrder(mtime, names, paths);
        ArrayList<String> out = new ArrayList<String>();
        for (int k : order) out.add(nameAt(names, k));
        return out;
    }
}
