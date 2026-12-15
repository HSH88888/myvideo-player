package com.hsh.myvideo;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.Surface;

import java.nio.ByteBuffer;

/**
 * 순수 Rust 엔진으로 재생한다 (v1.1.0).
 *
 * ```
 *  파일 서술자 ──► Rust 디먹서 ──┬─► 영상 패킷 ──► MediaCodec(하드웨어) ──► Surface
 *                               └─► 소리 패킷 ──► Rust 디코더(symphonia) ──► PCM ──► AudioTrack
 * ```
 *
 * 안드로이드가 맡는 것은 **화면으로 내보내는 일**(`MediaCodec` → `Surface`)과 **소리로 내보내는 일**
 * (`AudioTrack`) 뿐이다. 컨테이너 해석·패킷·시각·코덱 설정값·오디오 디코딩은 모두 Rust 가 한다.
 *
 * 시계는 `System.nanoTime()` 기반(배속 반영)이고, 영상은 시각이 된 프레임만 디코더에 넣어 바로 그리며
 * 소리는 시계보다 250ms 앞까지만 미리 채운다. 시크하면 디코더·`AudioTrack` 을 비우고 Rust 를
 * 키프레임으로 옮긴 뒤, 목표보다 앞선 프레임은 그리지 않고 버린다.
 */
final class RustVideoEngine {

    interface Listener {
        /** 열렸다 — 폭·높이·길이·코덱 이름. */
        void onReady(int width, int height, long durationMs, String label);

        /** 못 열었다 — 화면에 안내를 띄우고 [다른 앱으로 열기] 로 넘긴다. */
        void onError(String message);

        /**
         * 코덱이 모자란다 — 두뇌(`brain`)의 진단. 화면은 "추가 코덱을 받을까요?" 를 묻는다.
         *
         * @param label   코덱 이름 (`AC-3 (돌비 디지털)`)
         * @param message 사용자에게 그대로 보여 줄 문장
         * @param fatal   참이면 아예 못 연다(영상 코덱) · 거짓이면 소리만 없다(영상은 나온다)
         */
        void onCodecGap(String label, String message, boolean fatal);

        /** 끝까지 재생했다. */
        void onCompleted();
    }

    private static final long IDLE_MS = 4;
    private static final long AUDIO_LEAD_MS = 250;

    /** MediaPlayer 가 잘 못 여는 확장자 — 처음부터 Rust 로 간다. */
    static boolean rustFirst(String ext) {
        if (ext == null) return false;
        switch (ext) {
            case "avi":
            case "flv":
            case "f4v":
            case "ts":
            case "m2ts":
            case "mts":
            case "wmv":
            case "asf":
            case "ogv":
            case "vob":
            case "mpg":
            case "mpeg":
            case "rm":
            case "rmvb":
            case "divx":
            case "xvid":
                return true;
            default:
                return false;
        }
    }

    /** 쓸 수 있는 엔진인가 (라이브러리를 읽었고, 이 확장자가 동영상인가). */
    static boolean usable(String ext) {
        return RustEngineNative.ready() && MediaNames.isVideo("a." + (ext == null ? "" : ext));
    }

    private final Surface surface;
    private final boolean ownSurface;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private long handle;
    private int width;
    private int height;
    private long duration;
    private int audioRate;
    private int audioChannels;
    private String label = "";
    /** 두뇌가 정한 미리 읽기 양(ms). */
    private int bufferMs = 400;

    private MediaCodec codec;
    private AudioTrack track;

    private Thread worker;
    private volatile boolean released;
    private volatile boolean playing;
    private volatile float speed = 1f;

    /** 시계 — `basePosMs` 에서 `baseNanos` 이후 흐른 시간 × 배속. */
    private long basePosMs;
    private long baseNanos;
    private volatile boolean anchored;

    /** 미리 꺼내 둔 다음 영상 패킷. */
    private byte[] videoData;
    private long videoPts;
    private boolean videoKey;
    private boolean videoEof;
    private boolean audioEof;
    private long audioPts;
    /** 시크 뒤 이 시각보다 앞선 프레임은 그리지 않는다(디코더만 통과). */
    private volatile long skipUntil = 0;
    /** 시크 요청 — 디코더·소리를 건드리는 일은 **작업 스레드**가 한다(-1 이면 없음). */
    private volatile long seekRequest = -1;
    private boolean done;

    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
    private final long[] meta = new long[2];

    private RustVideoEngine(Surface surface, boolean ownSurface, Listener listener) {
        this.surface = surface;
        this.ownSurface = ownSurface;
        this.listener = listener;
    }

    // ────────────────────────────────────── 열기

    /**
     * 파일을 열어 재생을 시작한다 — 못 열면 null(그때는 `listener.onError` 가 이미 불렸다).
     *
     * @param uri     `/storage/…` 경로 또는 `content://…`
     * @param startMs 보던 자리
     */
    static RustVideoEngine open(Context ctx, String uri, String name, Surface surface,
                                boolean ownSurface, long startMs, boolean startPlaying,
                                Listener listener) {
        if (!RustEngineNative.ready()) {
            listener.onError("Rust 엔진을 읽지 못했습니다");
            return null;
        }
        long h = 0;
        if (uri != null && uri.startsWith("/")) {
            h = RustEngineNative.openPath(uri, name);
        } else if (ctx != null && uri != null) {
            ParcelFileDescriptor pfd = null;
            try {
                pfd = ctx.getContentResolver().openFileDescriptor(Uri.parse(uri), "r");
            } catch (Throwable t) {
                pfd = null;
            }
            if (pfd == null) {
                try {
                    android.content.res.AssetFileDescriptor afd =
                            ctx.getContentResolver().openAssetFileDescriptor(Uri.parse(uri), "r");
                    if (afd != null) pfd = afd.getParcelFileDescriptor();
                } catch (Throwable t) {
                    pfd = null;
                }
            }
            if (pfd == null) {
                listener.onError("파일을 열지 못했습니다");
                return null;
            }
            int fd = -1;
            try {
                fd = pfd.detachFd();     // 소유권을 Rust 로 넘긴다
            } catch (Throwable t) {
                fd = -1;
            }
            if (fd < 0) {
                try {
                    pfd.close();
                } catch (Throwable ignored) {
                }
                listener.onError("파일을 열지 못했습니다");
                return null;
            }
            h = RustEngineNative.openFd(fd, name);
            if (h == 0) {
                try {
                    ParcelFileDescriptor.adoptFd(fd).close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (h == 0) {
            listener.onError("이 동영상을 열지 못했습니다 (형식·코덱 미지원)");
            return null;
        }
        RustVideoEngine e = new RustVideoEngine(surface, ownSurface, listener);
        e.handle = h;
        if (!e.prepare()) {
            e.release();
            return null;
        }
        e.start(startMs, startPlaying);
        return e;
    }

    /** 트랙 정보 → `MediaCodec`·`AudioTrack` 준비. 실패하면 onError. */
    private boolean prepare() {
        duration = RustEngineNative.duration(handle);
        label = RustEngineNative.labels(handle);
        // 두뇌의 계획 — 경로·버퍼·코덱 진단
        String plan = RustEngineNative.plan(handle, false);
        bufferMs = RustEngineNative.kvi(plan, "buffer", 400);
        int route = RustEngineNative.kvi(plan, "route", 1);
        String gapMsg = RustEngineNative.kv(plan, "gapMsg");
        int[] vs = RustEngineNative.videoSize(handle);
        String mime = RustEngineNative.videoMime(handle);
        boolean hasVideo = vs != null && mime != null && !mime.isEmpty();
        if (route == 2 || (hasVideo && !RustEngineNative.videoSupported(handle))) {
            // 기기에도 우리 엔진에도 없는 코덱 — "추가 코덱" 안내로 넘긴다
            String l = RustEngineNative.kv(plan, "gap");
            if (l.isEmpty()) l = RustEngineNative.videoLabel(handle);
            if (gapMsg.isEmpty()) {
                gapMsg = "이 영상(" + l + " 형식)을 재생하려면 추가 코덱이 필요해요. 추가 코덱을 받을까요?";
            }
            listener.onCodecGap(l, gapMsg, true);
            return false;
        }
        if (!gapMsg.isEmpty()) {
            // 소리만 모자란 경우 — 영상은 그대로 열고, 안내만 띄운다
            String l = RustEngineNative.kv(plan, "gap");
            listener.onCodecGap(l.isEmpty() ? RustEngineNative.audioLabel(handle) : l, gapMsg, false);
        }
        if (hasVideo) {
            width = Math.max(16, vs[0]);
            height = Math.max(16, vs[1]);
            try {
                MediaFormat fmt = MediaFormat.createVideoFormat(mime, width, height);
                byte[] csd = RustEngineNative.videoCsd(handle);
                if (csd != null && csd.length > 0) {
                    fmt.setByteBuffer("csd-0", ByteBuffer.wrap(csd));
                }
                codec = MediaCodec.createDecoderByType(mime);
                codec.configure(fmt, surface, null, 0);
                codec.start();
            } catch (Throwable t) {
                codec = null;
                listener.onError("영상 디코더를 열지 못했습니다 (" + t.getClass().getSimpleName() + ")");
                return false;
            }
        }
        int[] ai = RustEngineNative.audioInfo(handle);
        if (ai != null && ai.length >= 2 && ai[0] > 0) {
            audioRate = ai[0];
            audioChannels = Math.max(1, ai[1]);
            try {
                int mask = channelMask(audioChannels);
                int min = AudioTrack.getMinBufferSize(audioRate, mask, AudioFormat.ENCODING_PCM_16BIT);
                // 두뇌가 정한 미리 읽기(ms) 만큼 버퍼를 잡는다 — 끊김과 시작 지연의 균형
                int byPlan = (int) ((long) audioRate * Math.max(1, audioChannels) * 2 * bufferMs / 1000L);
                int size = Math.max(Math.max(min > 0 ? min * 2 : 0, 48 * 1024), byPlan);
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(audioRate)
                                .setChannelMask(mask)
                                .build())
                        .setBufferSizeInBytes(size)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                track.play();
            } catch (Throwable t) {
                if (track != null) {
                    try {
                        track.release();
                    } catch (Throwable ignored) {
                    }
                    track = null;
                }
            }
        }
        if (codec == null && track == null) {
            listener.onError("이 동영상을 재생할 수 없습니다 (영상·소리 모두 열리지 않음)");
            return false;
        }
        final int w = width;
        final int hgt = height;
        final long dur = duration;
        final String lab = label;
        ui.post(new Runnable() {
            @Override
            public void run() {
                listener.onReady(w, hgt, dur, lab);
            }
        });
        return true;
    }

    private static int channelMask(int channels) {
        switch (channels) {
            case 1:
                return AudioFormat.CHANNEL_OUT_MONO;
            case 6:
                return AudioFormat.CHANNEL_OUT_5POINT1;
            case 8:
                return AudioFormat.CHANNEL_OUT_7POINT1_SURROUND;
            default:
                return AudioFormat.CHANNEL_OUT_STEREO;
        }
    }

    private void start(long startMs, boolean startPlaying) {
        if (startMs > 0) {
            seekTo(startMs);
        }
        anchor(Math.max(0, startMs));
        playing = startPlaying;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "myvideo-rust");
        worker.setPriority(Thread.NORM_PRIORITY + 1);
        worker.start();
    }

    // ────────────────────────────────────── 시계

    private void anchor(long posMs) {
        basePosMs = Math.max(0, posMs);
        baseNanos = System.nanoTime();
        anchored = true;
    }

    private long clock() {
        if (!anchored) return basePosMs;
        long elapsed = (System.nanoTime() - baseNanos) / 1000000L;
        long p = basePosMs + (long) (elapsed * (double) speed);
        if (p < 0) p = 0;
        if (duration > 0 && p > duration) p = duration;
        return p;
    }

    long position() {
        return clock();
    }

    long duration() {
        return duration;
    }

    boolean isPlaying() {
        return playing && !released;
    }

    String label() {
        return label;
    }

    /** 두뇌의 배치 조율값 — 화면 크기·밀도와 이 영상의 비율로. */
    String layoutFor(int w, int h, float density) {
        if (handle == 0) return "";
        return RustEngineNative.layout(handle, w, h, density);
    }

    /** 두뇌가 정한 미리 읽기 양(ms). */
    int bufferMs() {
        return bufferMs;
    }

    // ────────────────────────────────────── 조작

    void setPlaying(boolean on) {
        if (released || playing == on) return;
        if (!on) {
            basePosMs = clock();
            anchored = false;
            if (track != null) {
                try {
                    track.pause();
                } catch (Throwable ignored) {
                }
            }
            playing = false;
        } else {
            if (done) {                 // 끝난 뒤 다시 재생 → 처음부터
                seekTo(0);
                done = false;
            }
            anchor(basePosMs);
            if (track != null) {
                try {
                    track.play();
                } catch (Throwable ignored) {
                }
            }
            playing = true;
        }
    }

    void setSpeed(float s) {
        float old = speed;
        if (s <= 0f) return;
        long now = clock();
        speed = s;
        anchor(now);
        if (track != null && old != s) {
            try {
                track.setPlaybackParams(new PlaybackParams().setSpeed(s));
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 시크 — Rust 는 목표 이하 키프레임으로, 화면은 그 뒤 프레임부터.
     *
     * 시계는 곧바로 옮겨 시크바가 즉시 따라오게 하고, 디코더·`AudioTrack` 을 비우는 일은
     * 작업 스레드가 한다(다른 스레드에서 `MediaCodec` 을 건드리면 예외가 난다).
     */
    void seekTo(long ms) {
        long to = Math.max(0, ms);
        anchor(to);
        audioPts = to;
        skipUntil = to;
        done = false;
        seekRequest = to;
    }

    /** 작업 스레드에서 실제로 옮긴다. */
    private void doSeek(long to) {
        videoData = null;
        videoEof = false;
        audioEof = false;
        if (codec != null) {
            try {
                codec.flush();
            } catch (Throwable ignored) {
            }
        }
        if (track != null) {
            try {
                track.pause();
                track.flush();
                if (playing) track.play();
            } catch (Throwable ignored) {
            }
        }
        RustEngineNative.seek(handle, to);
        anchor(to);
    }

    void release() {
        released = true;
        playing = false;
        Thread t = worker;
        worker = null;
        boolean joined = true;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(800);
            } catch (InterruptedException ignored) {
            }
            joined = !t.isAlive();
        }
        if (codec != null) {
            try {
                codec.stop();
            } catch (Throwable ignored) {
            }
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
            codec = null;
        }
        if (track != null) {
            try {
                track.pause();
            } catch (Throwable ignored) {
            }
            try {
                track.flush();
            } catch (Throwable ignored) {
            }
            try {
                track.release();
            } catch (Throwable ignored) {
            }
            track = null;
        }
        // 작업 스레드가 아직 살아 있으면 손잡이를 닫지 않는다 — 그 스레드가 닫힌(또는 새로 열린)
        // 자리를 건드리는 것보다, 이 세션 하나를 남기는 편이 안전하다.
        if (handle != 0 && joined) {
            RustEngineNative.close(handle);
            handle = 0;
        }
        if (ownSurface && surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
    }

    // ────────────────────────────────────── 재생 고리 (작업 스레드)

    private void loop() {
        byte[] pcm = new byte[16 * 1024];
        while (!released) {
            try {
                if (!playing) {
                    Thread.sleep(IDLE_MS);
                    continue;
                }
                long req = seekRequest;
                if (req >= 0) {
                    seekRequest = -1;
                    doSeek(req);
                }
                long now = clock();
                pumpAudio(now, pcm);
                pumpVideo(now);
                if (videoEof && (track == null || audioEof)) {
                    if (duration <= 0 || clock() >= duration - 80) {
                        finish();
                        break;
                    }
                }
                Thread.sleep(IDLE_MS);
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                fail("재생 중 오류: " + t.getClass().getSimpleName());
                break;
            }
        }
    }

    private void pumpAudio(long now, byte[] pcm) {
        if (released || track == null || audioEof || handle == 0) return;
        int guard = 0;
        long lead = Math.max(AUDIO_LEAD_MS, bufferMs);
        while (audioPts < now + lead && guard < 8) {
            guard++;
            int n = RustEngineNative.readAudio(handle, pcm, meta);
            if (n < 0) {                 // -1 = 소리 끝
                audioEof = true;
                return;
            }
            if (n == 0) {                // 아직 없다(시크 직후 반쪽 패킷 등) — 다음 고리에서
                return;
            }
            audioPts = meta[0];
            try {
                track.write(pcm, 0, n);
            } catch (Throwable ignored) {
            }
        }
    }

    private void pumpVideo(long now) {
        if (released) return;
        if (codec == null) {
            videoEof = true;
            return;
        }
        int fed = 0;
        while (fed < 6 && !released) {
            if (videoData == null) {
                if (videoEof || handle == 0) break;
                byte[] d = RustEngineNative.readVideo(handle, meta);
                if (d == null) {
                    videoEof = true;
                    break;
                }
                videoData = d;
                videoPts = meta[0];
                videoKey = meta[1] != 0;
            }
            // 첫 프레임은 조금 일찍 넣어 시작이 굼뜨지 않게, 그 뒤로는 시각에 맞춰
            long lead = fed == 0 ? 60 : 12;
            if (videoPts > now + lead) break;
            if (!feed(videoData, videoPts, videoKey)) break;
            videoData = null;
            fed++;
        }
        drain();
    }

    private boolean feed(byte[] data, long ptsMs, boolean key) {
        if (codec == null || data == null || data.length == 0) return true;
        try {
            int idx = codec.dequeueInputBuffer(4000);
            if (idx < 0) return false;
            ByteBuffer buf = codec.getInputBuffer(idx);
            if (buf == null) return false;
            buf.clear();
            int n = Math.min(buf.remaining(), data.length);
            buf.put(data, 0, n);
            codec.queueInputBuffer(idx, 0, n, ptsMs * 1000L, 0);
            return true;
        } catch (Throwable t) {
            fail("영상 디코더 오류: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void drain() {
        if (codec == null) return;
        int guard = 0;
        while (guard < 32) {
            guard++;
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(bufferInfo, 0);
            } catch (Throwable t) {
                return;
            }
            if (idx >= 0) {
                boolean render = true;
                long ptsMs = bufferInfo.presentationTimeUs / 1000L;
                if (skipUntil > 0 && ptsMs + 40 < skipUntil) {
                    render = false;             // 시크 목표보다 앞선 프레임 — 디코더만 통과
                }
                if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    videoEof = true;
                }
                try {
                    codec.releaseOutputBuffer(idx, render);
                } catch (Throwable ignored) {
                }
                if (!render && ptsMs + 40 >= skipUntil) {
                    skipUntil = 0;
                }
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    MediaFormat f = codec.getOutputFormat();
                    int w = f.getInteger("width");
                    int hgt = f.getInteger("height");
                    if (w > 0 && hgt > 0 && (w != width || hgt != height)) {
                        width = w;
                        height = hgt;
                    }
                } catch (Throwable ignored) {
                }
            } else {
                break;
            }
        }
    }

    private void finish() {
        if (done) return;
        done = true;
        playing = false;
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (!released) listener.onCompleted();
            }
        });
    }

    private void fail(final String message) {
        if (released) return;
        playing = false;
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (!released) listener.onError(message);
            }
        });
    }

    /** 시험·안내용 — 지금 쓰는 소리 설정. */
    int audioSampleRate() {
        return audioRate;
    }

    int audioChannelCount() {
        return audioChannels;
    }
}
