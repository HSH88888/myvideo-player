package com.hsh.myvideo;

/**
 * 순수 Rust 재생 엔진(`libmyvideo.so`, `rust/myvideo-core`)과 이어지는 다리.
 *
 * 이 클래스에는 **안드로이드 클래스가 하나도 없다** — 그래서 호스트 JVM 시험(`tools/jnitest`)에서도
 * 그대로 돌려 Java↔Rust 경계를 확인할 수 있다. 기기에서 `MediaCodec`/`AudioTrack` 을 붙이는 일은
 * {@link RustVideoEngine} 이 맡는다.
 *
 * Rust 가 하는 일 (v1.1.0):
 *   · 매직바이트로 컨테이너 판별 (MP4·MKV·AVI·FLV·TS·OGG …)
 *   · 디먹싱 (샘플 표·EBML 클러스터·RIFF 청크·FLV 태그·TS PES·OGG 페이지)
 *   · 코덱 설정(avcC·hvcC → Annex-B CSD), 시각(PTS)·키프레임
 *   · 오디오 소프트웨어 디코딩 → 16비트 PCM (symphonia, 순수 Rust)
 *
 * 라이브러리를 못 읽는 자리(호스트 시험 등)에서는 모든 래퍼가 안전한 기본값(null/0/false)을
 * 돌려준다 — 앱이 멈추지 않고 "이 형식은 열 수 없습니다" 안내로 끝난다.
 */
public final class RustEngineNative {

    private static final boolean OK = load();

    private RustEngineNative() {
    }

    private static boolean load() {
        try {
            System.loadLibrary("myvideo");
            return true;
        } catch (Throwable t) {         // UnsatisfiedLinkError 포함
            return false;
        }
    }

    // ────────────────────────────────────── 원시 함수

    private static native String nativeEngineVersion();

    private static native String nativeDetectFormat(byte[] head, String name);

    private static native long nativeOpenPath(String path, String name);

    private static native long nativeOpenFd(int fd, String name);

    private static native void nativeClose(long h);

    private static native String nativeContainer(long h);

    private static native long nativeDuration(long h);

    private static native int[] nativeVideoSize(long h);

    private static native String nativeVideoMime(long h);

    private static native String nativeVideoLabel(long h);

    private static native String nativeAudioLabel(long h);

    private static native boolean nativeVideoSupported(long h);

    private static native int[] nativeAudioInfo(long h);

    private static native byte[] nativeVideoCsd(long h);

    private static native byte[] nativeReadVideo(long h, long[] meta);

    private static native int nativeReadAudio(long h, byte[] out, long[] meta);

    private static native boolean nativeSeek(long h, long ms);

    private static native String nativeLabels(long h);

    private static native int nativeContainerId(String name);

    private static native boolean nativeLibraryReady();

    // ── 두뇌 (brain)

    private static native int nativeBrainPreflight(String ext);

    private static native String nativeBrainPlan(long h, boolean mediaError);

    private static native String nativeBrainPlanFor(String name);

    private static native String nativeBrainGap(String name);

    private static native String nativeBrainLayout(long h, int wPx, int hPx, float density);

    private static native int[] nativeBrainButtons(boolean prepared, boolean playing,
                                                   boolean hasPrev, boolean hasNext,
                                                   boolean hasVideo, boolean locked,
                                                   boolean error, boolean gap,
                                                   long durationMs, long positionMs);

    private static native int[] nativeBrainQuery(String text, String[] names, long[] sizes,
                                                 long[] times, long[] durs, String[] exts);

    private static native String nativeBrainQueryNote(String text, String[] names, long[] sizes,
                                                      long[] times, long[] durs, String[] exts);

    private static native String nativeBrainVersion();

    // ────────────────────────────────────── 안전한 래퍼

    /** Rust 라이브러리를 읽었나. */
    static boolean ready() {
        return OK;
    }

    static String engineVersion() {
        if (!OK) return "";
        try {
            String s = nativeEngineVersion();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 머리 바이트(최소 512)로 컨테이너 이름 — `MP4`·`MKV`·`AVI`·`FLV`·`TS`·`OGG`… 모르면 "". */
    static String detectFormat(byte[] head, String name) {
        if (!OK) return "";
        try {
            String s = nativeDetectFormat(head, name == null ? "" : name);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static long openPath(String path, String name) {
        if (!OK || path == null || path.isEmpty()) return 0;
        try {
            return nativeOpenPath(path, name == null ? "" : name);
        } catch (Throwable t) {
            return 0;
        }
    }

    static long openFd(int fd, String name) {
        if (!OK || fd < 0) return 0;
        try {
            return nativeOpenFd(fd, name == null ? "" : name);
        } catch (Throwable t) {
            return 0;
        }
    }

    static void close(long h) {
        if (!OK || h == 0) return;
        try {
            nativeClose(h);
        } catch (Throwable ignored) {
        }
    }

    static String container(long h) {
        if (!OK) return "";
        try {
            String s = nativeContainer(h);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static long duration(long h) {
        if (!OK) return 0;
        try {
            return nativeDuration(h);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** `{width, height}` — 영상 트랙이 없으면 null. */
    static int[] videoSize(long h) {
        if (!OK) return null;
        try {
            return nativeVideoSize(h);
        } catch (Throwable t) {
            return null;
        }
    }

    static String videoMime(long h) {
        if (!OK) return "";
        try {
            String s = nativeVideoMime(h);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static String videoLabel(long h) {
        if (!OK) return "";
        try {
            String s = nativeVideoLabel(h);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static String audioLabel(long h) {
        if (!OK) return "";
        try {
            String s = nativeAudioLabel(h);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean videoSupported(long h) {
        if (!OK) return false;
        try {
            return nativeVideoSupported(h);
        } catch (Throwable t) {
            return false;
        }
    }

    /** `{sampleRate, channels}` — 소리 트랙이 없거나 못 풀면 null. */
    static int[] audioInfo(long h) {
        if (!OK) return null;
        try {
            return nativeAudioInfo(h);
        } catch (Throwable t) {
            return null;
        }
    }

    static byte[] videoCsd(long h) {
        if (!OK) return null;
        try {
            return nativeVideoCsd(h);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 다음 영상 패킷 — `meta[0] = pts`, `meta[1] = 키프레임(1/0)`. 끝이면 null. */
    static byte[] readVideo(long h, long[] meta) {
        if (!OK) return null;
        try {
            return nativeReadVideo(h, meta);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 소리 PCM(16비트 LE) — 채운 바이트 수. `-1` 은 소리 끝, `0` 은 "아직 없다".
     *  `meta[0] = 지금 시각`. */
    static int readAudio(long h, byte[] out, long[] meta) {
        if (!OK || out == null) return 0;
        try {
            return nativeReadAudio(h, out, meta);
        } catch (Throwable t) {
            return 0;
        }
    }

    static boolean seek(long h, long ms) {
        if (!OK) return false;
        try {
            return nativeSeek(h, ms);
        } catch (Throwable t) {
            return false;
        }
    }

    /** `H.264 + AAC` 같은 짧은 설명. */
    static String labels(long h) {
        if (!OK) return "";
        try {
            String s = nativeLabels(h);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 확장자로 컨테이너 번호 — 모르면 -1 (Rust `Container` 순서). */
    static int containerId(String name) {
        if (!OK) return -1;
        try {
            return nativeContainerId(name == null ? "" : name);
        } catch (Throwable t) {
            return -1;
        }
    }

    // ────────────────────────────────────── 두뇌 (brain)

    /** "k=v;k=v" → 값. 없으면 "". */
    static String kv(String line, String key) {
        if (line == null || line.isEmpty() || key == null) return "";
        String[] parts = line.split(";");
        for (String p : parts) {
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).equals(key)) return p.substring(eq + 1);
        }
        return "";
    }

    static int kvi(String line, String key, int def) {
        try {
            return Integer.parseInt(kv(line, key));
        } catch (RuntimeException e) {
            return def;
        }
    }

    static float kvf(String line, String key, float def) {
        try {
            return Float.parseFloat(kv(line, key));
        } catch (RuntimeException e) {
            return def;
        }
    }

    /** 확장자만으로 갈 길 — 0 MediaPlayer · 1 Rust · 2 열 수 없음. */
    static int preflight(String ext) {
        if (!OK) return -1;
        try {
            return nativeBrainPreflight(ext == null ? "" : ext);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 재생 계획 — "route=1;buffer=700;audio=1;clock=1;speed=1.00;reason=…;gap=…;gapVideo=0;gapMsg=…". */
    static String plan(long h, boolean mediaError) {
        if (!OK || h == 0) return "";
        try {
            String s = nativeBrainPlan(h, mediaError);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 세션 없이(이름만으로) 세운 계획. */
    static String planFor(String name) {
        if (!OK) return "";
        try {
            String s = nativeBrainPlanFor(name == null ? "" : name);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 세션 없이 코덱 부족 진단 — "codec=AC-3;video=0;label=…;detail=…;msg=…". */
    static String gapFor(String name) {
        if (!OK) return "";
        try {
            String s = nativeBrainGap(name == null ? "" : name);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 배치 조율값 — "fit=1;top=34;key=46;gap=4;pad=4;popup=330;cols=1;row=64;info=3;wide=0". */
    static String layout(long h, int wPx, int hPx, float density) {
        if (!OK) return "";
        try {
            String s = nativeBrainLayout(h, wPx, hPx, density);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 단추 15개의 (보임<<1 | 누를 수 있음). 라이브러리가 없으면 null. */
    static int[] buttons(boolean prepared, boolean playing, boolean hasPrev, boolean hasNext,
                         boolean hasVideo, boolean locked, boolean error, boolean gap,
                         long durationMs, long positionMs) {
        if (!OK) return null;
        try {
            return nativeBrainButtons(prepared, playing, hasPrev, hasNext, hasVideo, locked,
                    error, gap, durationMs, positionMs);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 목록 질의 — 남길 번호. 없으면 null. */
    static int[] query(String text, String[] names, long[] sizes, long[] times,
                       long[] durs, String[] exts) {
        if (!OK || names == null) return null;
        try {
            return nativeBrainQuery(text == null ? "" : text, names, sizes, times, durs, exts);
        } catch (Throwable t) {
            return null;
        }
    }

    static String queryNote(String text, String[] names, long[] sizes, long[] times,
                            long[] durs, String[] exts) {
        if (!OK || names == null) return "";
        try {
            String s = nativeBrainQueryNote(text == null ? "" : text, names, sizes, times, durs, exts);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static String brainVersion() {
        if (!OK) return "";
        try {
            String s = nativeBrainVersion();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    static boolean libraryReady() {
        if (!OK) return false;
        try {
            return nativeLibraryReady();
        } catch (Throwable t) {
            return false;
        }
    }
}
