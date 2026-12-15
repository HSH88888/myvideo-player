package com.hsh.myvideo;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * MDIR 자체 동영상 플레이어 (v1.0.10) — MyBrowser 의 전체화면 재생 화면을 도스 감성으로 옮겼다.
 *
 *   ┌────────────────────────────────────────────────┐
 *   │ ▶ 001.mp4                                 ✕   │  ← 위 바 (제목·닫기) — 3초 뒤 자동 숨김
 *   │                                                │
 *   │                  (동영상)                      │  ← 검은 바탕 · 화면 끝까지 (시스템 바도 숨김)
 *   │                                                │
 *   │  0:12 / 3:45                                   │
 *   │  ━━━━━●━━━━━━━━━━━━━━━━━━━━━━━━━━━━━          │
 *   │  [-10초] [◀ 이전] [⏸ 일시정지] [16 / 1965] [다음 ▶] [+10초] │  ← 1줄 (좌우 대칭, 46dp)
 *   │  [배속 1.0x] [비율 맞춤] [화면 회전] [잠금] [소리 6/15] [밝기 50%] [종료] │  ← 2줄
 *   └────────────────────────────────────────────────┘
 *
 *  · v1.0.33 — 아래 바를 **사진 뷰어(PhotoBars)처럼 두 줄**로 나눴다(PlayerBars).
 *    1줄은 뒤로·이전·재생·**위치(16 / 1965)**·다음·앞으로로 좌우 대칭, 2줄은 배속·비율·화면 회전·
 *    잠금·소리·밝기·종료. `[회전 0°]` 은 **`[화면 회전]`** 이 되고 각도는 눌렀을 때 짧은 안내로 알린다.
 *  · v1.0.33 — **좌우 넘김 제스처는 없앴다**(좌우 탭=이전/다음, 좌우로 밀어 넘기기 — 둘 다 제거).
 *    대신 **화면 왼쪽 절반을 위아래로 끌면 소리**, **오른쪽 절반은 밝기**가 움직인다
 *    ({@link PlayerGesture}). 끄는 동안 화면 가운데에 수치와 막대가 떠 있고, 손을 떼면 잠시 뒤 사라진다.
 *    잠금 상태에서는 이 끌기도 듣지 않는다.
 *  · `[배속]`·`[화면 비율]` 을 누르면 **영상 가운데에 도스풍 팝업**이 떠서 한 번에 고른다
 *    (2026-12-15 확정 — 1줄 위 칩 바는 없앴다. 팝업은 아래 제어 바를 가리지 않고, 바깥 탭으로 닫힌다).
 *  · `[화면 비율]` 카드는 사각형 그림과 함께 `원본 비율 / 화면 채우기 / 폭 맞춤 / 높이 맞춤 / 위치 조정`.
 *    핀치 확대·두 손가락 이동은 어느 비율에서든 되고, 새 비율을 고르기 전까지 유지된다.
 *  · v1.0.33 — `[소리]`·`[밝기]` 단추 **바탕에 지금 값만큼 찬 게이지**가 그려지고,
 *    단추를 좌우로 끌거나 왼쪽/오른쪽을 탭해 바로 올리고 내릴 수 있다.
 *  · 화면 **가운데를 한 번 탭** = 위·아래 바가 나오고, 다시 탭하면 즉시 사라진다
 *    (바가 나온 뒤 3초 자동 숨김도 그대로 — 조작하면 다시 3초)
 *  · v1.0.11 — 화면이 돌아가도(회전·반접힘) 재생을 끊지 않는다: 겹침 판이 창에 붙은 채 남아
 *    TextureView 의 Surface 가 살아 있고, 자리는 {@link VideoFit} 이 **매번 다시** 잰다.
 *  · [-10초]/[+10초] · 시크바(끌어서 이동) · 배속 0.5~2.0x · 비율 4가지 · 90° 화면 회전
 *  · [잠금] 잠그면 잠금 해제 단추만 남는다 · 코덱 미지원 등 재생 오류 → 화면에 [다른 앱으로 열기] 안내
 *
 * MediaPlayer + TextureView 만 쓴다(외부 라이브러리 없음). 회전은 TextureView 를 돌려서 하므로
 * 영상 출력에는 손대지 않는다 — 배속·비율·회전이 서로 간섭하지 않는다.
 */
class VideoPlayer {

    interface Listener {
        /** 다른 편으로 넘어갔다 — 뒤 패널 커서를 옮긴다. */
        void onPage(int index, Clip clip);

        /** 닫혔다. */
        void onClose(int index, Clip clip);

        /** 재생 오류 — 다른 앱으로 열기를 골랐다. */
        void onOpenWithOther(Clip clip);
    }

    /** 바가 저절로 숨기까지 (ms). */
    static final int AUTO_HIDE_MS = 3000;

    private final Activity activity;
    private final ViewGroup host;
    private final Clip[] clips;
    private final Listener listener;
    private int index;

    private FrameLayout layer;
    private TextureView texture;
    private Controls controls;
    private MediaPlayer player;
    /** v1.1.0 — 순수 Rust 엔진 재생(기기 MediaPlayer 가 못 여는 형식·코덱). */
    private RustVideoEngine engine;
    /** 이번 편을 Rust 엔진으로 열어야 하는가 — MediaPlayer 가 실패해 넘어왔을 때. */
    private boolean rustForced;
    /** 두뇌가 진단한 코덱 부족 — 있으면 [추가 코덱] 안내를 띄운다. */
    private String gapLabel = "";
    private String gapMessage = "";
    private boolean gapAsked;
    /** 두뇌가 내려준 단추 상태(15개 · (보임<<1|누를 수 있음)) — 없으면 기존 규칙. */
    private int[] btnState;
    /** 두뇌가 내려준 배치 줄 — "fit=…;key=46;…". */
    private String layoutLine = "";
    /** 마지막으로 배치를 물어본 화면 크기·영상 크기(같으면 다시 묻지 않는다). */
    private int layW, layH, layVW, layVH;

    /** 배속·비율·회전·시간 계산 — 순수 자바(PlayerState)에 맡긴다. */
    private final PlayerState state = new PlayerState();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean hasSurface;
    private boolean prepared;
    private boolean closed;
    /** v1.0.11 — Surface 가 잠깐 사라졌다 돌아올 때 이어 볼 자리·재생 여부. */
    private long resumeAt;
    private boolean resumePlay;
    private boolean bars = true;
    private boolean locked;
    private int videoW;
    private int videoH;
    /** 위치 조정 — 영상이 지금 영역보다 가로·세로로 얼마나 넘치는가(px). 핀치·끌기 한계로 쓴다. */
    private float overflowX;
    private float overflowY;
    private String error;
    private long duration;

    private final Runnable hideTick = new Runnable() {
        @Override
        public void run() {
            if (!bars || locked || error != null) return;
            if (controls != null && controls.pickerOpen()) return;   // 팝업을 보는 동안은 그대로
            bars = false;
            if (controls != null) controls.invalidate();
        }
    };

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (closed) return;
            if (player != null && prepared) {
                try {
                    if (duration <= 0) duration = player.getDuration();
                } catch (RuntimeException ignored) {
                }
            }
            if (engine != null && prepared) {
                long d = engine.duration();
                if (d > 0) duration = d;
            }
            if (controls != null && controls.needsFrame()) controls.invalidate();
            ui.postDelayed(this, 500);
        }
    };

    private VideoPlayer(Activity a, ViewGroup host, Clip[] clips, int index, Listener l) {
        this.activity = a;
        this.host = host;
        this.clips = clips == null || clips.length == 0 ? new Clip[0] : clips;
        this.listener = l;
        this.index = MyVideoCore.clamp(index, this.clips.length);
    }

    /** 전체화면 플레이어를 연다 — host(보통 화면 맨 위 FrameLayout)에 겹친다. */
    static VideoPlayer open(Activity a, ViewGroup host, Clip[] clips, int index, Listener l) {
        VideoPlayer v = new VideoPlayer(a, host, clips, index, l);
        v.build();
        return v;
    }

    /** 1dp 의 px 값 — 자리 계산은 PlayerBars 가 밀도만 받아 한다. */
    private float density() {
        return activity.getResources().getDisplayMetrics().density;
    }

    // ────────────────────────────────────── 만들기

    private void build() {
        layer = new FrameLayout(activity);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);

        texture = new TextureView(activity);
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                hasSurface = true;
                startCurrent();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                layoutVideo();      // v1.0.11 — 화면 크기가 바뀌면 자리를 다시 잰다
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                rememberPosition();     // v1.0.11 — 돌아오면 보던 자리에서 이어 본다
                hasSurface = false;
                releasePlayer();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
        layer.addView(texture, new FrameLayout.LayoutParams(1, 1, Gravity.TOP | Gravity.START));

        controls = new Controls(activity);
        layer.addView(controls, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        layer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                layoutVideo();
            }
        });

        host.addView(layer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layer.bringToFront();
        layer.requestFocus();
        hideSystemBars(true);
        keepScreenOn(true);
        ui.post(progressTick);
        showBars();
    }

    /** 시스템 바(상태줄·내비게이션) 숨기기/되살리기. */
    private void hideSystemBars(boolean hide) {
        Window w = activity.getWindow();
        if (w == null) return;
        WindowInsetsController ic = w.getInsetsController();
        if (ic == null) return;
        if (hide) {
            ic.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            ic.hide(WindowInsets.Type.systemBars());
        } else {
            ic.show(WindowInsets.Type.systemBars());
        }
    }

    private void keepScreenOn(boolean on) {
        try {
            if (on) layer.setKeepScreenOn(true);
        } catch (RuntimeException ignored) {
        }
    }

    // ────────────────────────────────────── 재생

    private Clip clipNow() {
        if (clips.length == 0) return null;
        return clips[MyVideoCore.clamp(index, clips.length)];
    }

    private String titleOf(Clip clip) {
        return clip == null ? "" : clip.name;
    }

    /**
     * Surface 를 잃기 직전의 자리·재생 여부를 기억한다 (v1.0.11).
     * 정상적인 회전에서는 Surface 가 살아 있어 이 값을 쓸 일이 없지만, 기기가 화면을 다시 만들거나
     * 앱이 잠깐 배경으로 갔다 오면 처음(0초)부터 다시 틀지 않고 보던 자리로 돌아온다.
     */
    private void rememberPosition() {
        if (!prepared) return;
        resumeAt = position();
        resumePlay = playing();
    }

    /** 지금 편을 처음부터 준비한다. */
    private void startCurrent() {
        if (!hasSurface || closed) return;
        long resume = resumeAt;
        boolean wasPlaying = resumePlay;
        resumeAt = 0;
        resumePlay = false;
        releasePlayer();
        error = null;
        duration = 0;
        videoW = 0;
        videoH = 0;
        prepared = false;
        gapLabel = "";
        if (!rustForced) gapMessage = "";
        Clip clip = clipNow();
        if (clip == null || clip.uri.isEmpty()) {
            error = "재생할 동영상이 없습니다";
            if (controls != null) controls.invalidate();
            return;
        }
        try {
            // 파일 경로로 넘어온 경우에만 실존을 확인한다 — content:// 는 MediaStore 가 보증한다.
            if (!clip.uri.startsWith("content:") && !new File(clip.uri).isFile()) {
                error = "파일이 없습니다";
                if (controls != null) controls.invalidate();
                return;
            }
            // v1.1.0 — **두뇌(brain)** 가 정한 경로로 간다: 기기 MediaPlayer 가 여는 형식이면 그쪽,
            // 아니면 순수 Rust 엔진(+MediaCodec·AudioTrack). MediaPlayer 가 실패한 편도 Rust 로.
            int route = RustEngineNative.preflight(clip.ext());
            boolean rustFirst = route == 1
                    || (route < 0 && RustVideoEngine.rustFirst(clip.ext()));
            if (RustEngineNative.ready() && (rustForced || rustFirst)) {
                startRust(clip, resume, wasPlaying);
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            if (clip.uri.startsWith("/")) {
                mp.setDataSource(clip.uri);
            } else {
                mp.setDataSource(activity, Uri.parse(clip.uri));
            }
            SurfaceTexture st = texture.getSurfaceTexture();
            if (st != null) mp.setSurface(new Surface(st));
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    prepared = true;
                    duration = mp.getDuration();
                    if (clip != null) clip.setDuration(duration);     // 목록의 재생시간도 채운다
                    videoW = mp.getVideoWidth();
                    videoH = mp.getVideoHeight();
                    applySpeed();
                    if (resume > 0 && duration > 0) {      // v1.0.11 — 보던 자리로
                        try {
                            mp.seekTo((int) Math.min(Integer.MAX_VALUE, resume));
                        } catch (RuntimeException ignored) {
                        }
                    }
                    if (resume <= 0 || wasPlaying) {       // 멈춰 두었던 영상은 멈춘 채로
                        try {
                            mp.start();
                        } catch (RuntimeException ignored) {
                        }
                    }
                    layoutVideo();
                    if (controls != null) controls.invalidate();
                    showBars();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    showBars();
                    if (controls != null) controls.invalidate();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    prepared = false;
                    // v1.1.0 — 기기 MediaPlayer 가 못 여는 코덱이면 순수 Rust 엔진으로 한 번 더
                    final Clip now = clip;
                    if (RustEngineNative.ready() && !rustForced
                            && RustVideoEngine.usable(now == null ? "" : now.ext())) {
                        rustForced = true;
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!closed) startCurrent();
                            }
                        });
                        return true;
                    }
                    error = "이 동영상을 재생할 수 없습니다 (코덱 미지원) — 코드 " + what + "/" + extra;
                    // 두뇌에게 물어 코덱 부족이면 "추가 코덱" 안내를 띄운다
                    askCodecPackFromBrain(now == null ? "" : now.name);
                    if (controls != null) controls.invalidate();
                    return true;
                }
            });
            player = mp;
            mp.prepareAsync();
            if (controls != null) controls.invalidate();
        } catch (IOException e) {
            error = "파일을 읽지 못했습니다: " + e.getMessage();
        } catch (RuntimeException e) {
            error = "재생기를 열지 못했습니다: " + e.getMessage();
        }
        if (error != null && controls != null) controls.invalidate();
    }

    /**
     * v1.1.0 — 순수 Rust 엔진으로 이 편을 연다.
     *
     * 영상은 Rust 가 꺼낸 패킷을 `MediaCodec`(Surface) 이 그리고, 소리는 Rust 가 직접 푼 PCM 을
     * `AudioTrack` 이 낸다. 나머지 UI(배속·비율·회전·잠금·소리·밝기)는 MediaPlayer 모드와 똑같이 돈다.
     */
    private void startRust(Clip clip, long resume, boolean wasPlaying) {
        SurfaceTexture st = texture == null ? null : texture.getSurfaceTexture();
        if (st == null) return;
        final Clip now = clip;
        RustVideoEngine e = RustVideoEngine.open(activity, clip.uri, clip.name, new Surface(st), true,
                resume, wasPlaying, new RustVideoEngine.Listener() {
                    @Override
                    public void onReady(int w, int h, long dur, String label) {
                        prepared = true;
                        videoW = w;
                        videoH = h;
                        if (dur > 0) {
                            duration = dur;
                            if (now != null) now.setDuration(dur);   // 목록의 재생시간도 채운다
                        }
                        applySpeed();
                        layoutVideo();
                        if (controls != null) controls.invalidate();
                        showBars();
                    }

                    @Override
                    public void onError(String message) {
                        prepared = false;
                        error = message;
                        if (controls != null) controls.invalidate();
                    }

                    @Override
                    public void onCodecGap(String label, String message, boolean fatal) {
                        gapLabel = label;
                        gapMessage = message;
                        if (fatal) {
                            prepared = false;
                            error = message;
                        }
                        if (controls != null) controls.invalidate();
                        askCodecPack();
                    }

                    @Override
                    public void onCompleted() {
                        showBars();
                        if (controls != null) controls.invalidate();
                    }
                });
        engine = e;
        if (e == null) {
            prepared = false;
            if (error == null) error = "이 동영상을 재생할 수 없습니다";
            if (controls != null) controls.invalidate();
        }
    }

    /**
     * v1.1.0 — 코덱이 모자랄 때 **"추가 코덱을 받을까요?"** 를 묻는 도스풍 창.
     *
     * [받기] → GitHub 의 추가 코덱 안내를 연다(지금은 안내 + [다른 앱으로 열기] 로 잇는다).
     * [아니오] → 화면에 [다른 앱으로 열기] 안내만 남긴다.
     */
    private void askCodecPack() {
        if (gapAsked || closed || gapMessage.isEmpty()) return;
        gapAsked = true;
        final String label = gapLabel == null || gapLabel.isEmpty() ? "" : "(" + gapLabel + ")";
        String[] buttons = {"받기", "아니오"};
        FrameLayout root = layer != null ? layer
                : (host instanceof FrameLayout ? (FrameLayout) host : null);
        if (root == null) return;
        DosDialog.show(activity, root, "추가 코덱", new String[]{
                gapMessage,
                label,
                "[받기] — 추가 코덱 안내를 엽니다",
                "[아니오] — [다른 앱으로 열기] 로 볼 수 있어요",
        }, "", buttons, new DosDialog.OnResult() {
            @Override
            public void onChoose(int index, String input) {
                if (index == 0) {
                    openCodecPage();
                    showMessage("추가 코덱 안내를 열었습니다 — 지금은 [다른 앱으로 열기]로 볼 수 있어요");
                } else {
                    showMessage("[다른 앱으로 열기] 로 볼 수 있어요");
                }
                if (controls != null) controls.invalidate();
            }
        });
    }

    /** 세션 없이(이름만으로) 두뇌에게 코덱 부족을 물어본다 — MediaPlayer 가 실패했을 때. */
    private void askCodecPackFromBrain(String name) {
        if (gapAsked || closed) return;
        String gap = RustEngineNative.gapFor(name);
        String msg = RustEngineNative.kv(gap, "msg");
        if (msg.isEmpty()) return;
        gapLabel = RustEngineNative.kv(gap, "label");
        gapMessage = msg;
        askCodecPack();
    }

    /** 추가 코덱 안내 — GitHub 문서(앱 안에서 열지 않고 브라우저로). */
    private void openCodecPage() {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/HSH88888/myvideo-player/blob/main/docs/codec-pack.md"));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (RuntimeException ignored) {
        }
    }

    /** 화면 아래 짧은 안내(1.4초) — 바의 안내 띠와 같은 자리. */
    private void showMessage(String text) {
        if (controls != null) controls.setMsg(text);
    }

    /** 두뇌에게 지금 상태의 단추 구성을 물어 둔다(그리기·터치 전에). */
    private void refreshButtons() {
        btnState = RustEngineNative.buttons(prepared, playing(),
                MyVideoCore.step(index, clips.length, -1) >= 0,
                MyVideoCore.step(index, clips.length, 1) >= 0,
                videoW > 0, locked, error != null,
                !gapMessage.isEmpty(), duration, position());
    }

    /** 단추 i 를 누를 수 있나 — 두뇌가 없으면 넘겨받은 기존 규칙. */
    private boolean can(int i, boolean fallback) {
        if (btnState == null || i < 0 || i >= btnState.length) return fallback;
        return (btnState[i] & 1) != 0;
    }

    /** 단추 i 가 보이는가. */
    private boolean shown(int i, boolean fallback) {
        if (btnState == null || i < 0 || i >= btnState.length) return fallback;
        return (btnState[i] & 2) != 0;
    }

    /**
     * 두뇌가 계산한 배치값을 바에 적용한다 — 화면 크기·비율이 바뀔 때마다 다시 받는다.
     * 값이 없으면(라이브러리 없음) `PlayerBars` 의 기본값 그대로.
     */
    private void applyBrainLayout() {
        if (layer == null) return;
        int w = layer.getWidth();
        int h = layer.getHeight();
        if (w <= 0 || h <= 0) return;
        if (w == layW && h == layH && videoW == layVW && videoH == layVH) return;
        layW = w;
        layH = h;
        layVW = videoW;
        layVH = videoH;
        String line = engine != null
                ? engine.layoutFor(w, h, density())
                : RustEngineNative.layout(0, w, h, density());
        if (line.isEmpty()) return;
        layoutLine = line;
        PlayerBars.applyMetrics(
                RustEngineNative.kvf(line, "key", PlayerBars.KEY_DP),
                RustEngineNative.kvf(line, "gap", PlayerBars.GAP_DP),
                RustEngineNative.kvf(line, "pad", PlayerBars.PAD_DP),
                RustEngineNative.kvf(line, "top", PlayerBars.TOP_DP));
    }

    private void releasePlayer() {
        if (engine != null) {
            engine.release();
            engine = null;
        }
        if (player != null) {
            try {
                if (player.isPlaying()) player.stop();
            } catch (RuntimeException ignored) {
            }
            try {
                player.reset();
                player.release();
            } catch (RuntimeException ignored) {
            }
            player = null;
        }
        prepared = false;
    }

    private boolean playing() {
        if (engine != null) return prepared && engine.isPlaying();
        try {
            return player != null && prepared && player.isPlaying();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private long position() {
        if (engine != null) return prepared ? Math.max(0, engine.position()) : 0;
        try {
            if (player != null && prepared) return Math.max(0, player.getCurrentPosition());
        } catch (RuntimeException ignored) {
        }
        return 0;
    }

    private void togglePlay() {
        if (engine != null) {
            if (!prepared) return;
            engine.setPlaying(!engine.isPlaying());
            showBars();
            controls.invalidate();
            return;
        }
        if (player == null || !prepared) return;
        try {
            if (player.isPlaying()) {
                player.pause();
            } else {
                if (duration > 0 && position() >= duration - 200) player.seekTo(0);
                player.start();
                applySpeed();
            }
        } catch (RuntimeException ignored) {
        }
        showBars();
        controls.invalidate();
    }

    private void seekBy(long delta) {
        if (!prepared) return;
        long to = PlayerState.seek(position(), delta, duration);
        if (engine != null) {
            engine.seekTo(to);
            showBars();
            controls.invalidate();
            return;
        }
        if (player == null) return;
        try {
            player.seekTo((int) Math.min(Integer.MAX_VALUE, to));
        } catch (RuntimeException ignored) {
        }
        showBars();
        controls.invalidate();
    }

    private void seekToFraction(float f) {
        if (!prepared || duration <= 0) return;
        long to = PlayerState.at(f, duration);
        if (engine != null) {
            engine.seekTo(to);
            controls.invalidate();
            return;
        }
        if (player == null) return;
        try {
            player.seekTo((int) Math.min(Integer.MAX_VALUE, to));
        } catch (RuntimeException ignored) {
        }
        controls.invalidate();
    }

    /** 배속 — MediaPlayer.setPlaybackParams (API 23+). 안 되면 조용히 넘어간다. */
    private void applySpeed() {
        if (engine != null) {
            if (prepared) engine.setSpeed(state.speed());
            return;
        }
        if (player == null || !prepared) return;
        try {
            player.setPlaybackParams(player.getPlaybackParams().setSpeed(state.speed()));
        } catch (RuntimeException ignored) {
        }
    }

    private void next(int d) {
        int to = MyVideoCore.step(index, clips.length, d);
        if (to < 0) {
            if (controls != null) controls.invalidate();
            return;
        }
        index = to;
        rustForced = false;     // 다음 편은 다시 MediaPlayer 부터 (v1.1.0)
        gapLabel = "";
        gapMessage = "";
        gapAsked = false;
        state.reset();          // 다음 편은 1.0x · 맞춤 · 0° 로
        resumeAt = 0;           // 다음 편은 처음부터 (v1.0.11)
        resumePlay = true;
        startCurrent();
        if (listener != null) listener.onPage(index, clipNow());
    }

    private void volumeStep(int dir) {
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                    AudioManager.FLAG_SHOW_UI);
        } catch (RuntimeException ignored) {
        }
        showBars();
    }

    /**
     * v1.0.33 — 소리를 **비율(0~1)로 바로** 맞춘다(단추 게이지 끌기·화면 왼쪽 절반 끌기).
     * 시스템 볼륨 UI 대신 우리 오버레이·단추 게이지가 수치를 보여 준다.
     */
    private void volumeSet(float f) {
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int v = PlayerState.volumeAt(f, max);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
        } catch (RuntimeException ignored) {
        }
    }

    /** 소리 비율(0~1) — 게이지·오버레이·끌기 시작값. */
    private float volumeFractionNow() {
        int[] v = volumeNow();
        return PlayerState.volumeFraction(v[0], v[1]);
    }

    private int[] volumeNow() {
        AudioManager am = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return new int[]{0, 0};
        try {
            return new int[]{am.getStreamVolume(AudioManager.STREAM_MUSIC),
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)};
        } catch (RuntimeException e) {
            return new int[]{0, 0};
        }
    }

    /** 창 밝기 — 이 화면에서만. 닫으면 원래대로 돌린다. */
    private void brightStep(int dir) {
        Window w = activity.getWindow();
        if (w == null) return;
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = PlayerState.brightStep(lp.screenBrightness, dir);
        try {
            w.setAttributes(lp);
        } catch (RuntimeException ignored) {
        }
        showBars();
    }

    /** v1.0.33 — 밝기를 **비율(0~1)로 바로** 맞춘다(단추 게이지 끌기·화면 오른쪽 절반 끌기). */
    private void brightSet(float f) {
        Window w = activity.getWindow();
        if (w == null) return;
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = PlayerState.brightAt(f);
        try {
            w.setAttributes(lp);
        } catch (RuntimeException ignored) {
        }
    }

    private void resetBrightness() {
        Window w = activity.getWindow();
        if (w == null) return;
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.screenBrightness = -1f;      // 시스템 설정을 따름
        try {
            w.setAttributes(lp);
        } catch (RuntimeException ignored) {
        }
    }

    private void setLocked(boolean on) {
        locked = on;
        bars = true;
        if (controls != null) controls.invalidate();
        if (!on) showBars();
    }

    private void showBars() {
        bars = true;
        ui.removeCallbacks(hideTick);
        if (playing() && !locked) ui.postDelayed(hideTick, AUTO_HIDE_MS);
        if (controls != null) controls.invalidate();
    }

    private void toggleBars() {
        bars = !bars;
        if (bars) {
            showBars();
        } else {
            ui.removeCallbacks(hideTick);
        }
        if (controls != null) controls.invalidate();
    }

    // ────────────────────────────────────── 영상 자리 (비율·회전)

    /**
     * 비율·회전에 맞춰 TextureView 의 자리와 각도를 **매번 처음부터** 잡는다 (v1.0.11 — VideoFit).
     * 회전·반접힘으로 화면 크기가 바뀌면 layout 이 바뀌며 이 함수가 다시 불리고, 바 높이도
     * 새 폭으로 다시 재므로 단추 3줄↔2줄이 바뀌어도 영상이 바 밑으로 들어가지 않는다.
     */
    private void layoutVideo() {
        if (layer == null || texture == null) return;
        int w = layer.getWidth();
        int h = layer.getHeight();
        if (w <= 0 || h <= 0) return;       // 아직 자리가 안 잡혔으면 다음 layout 에서 다시
        applyBrainLayout();                 // v1.1.0 — 두뇌가 정한 여백·단추 크기

        // 바가 차지하는 만큼은 비워 둔다 — v1.0.10 바 높이는 PlayerBars 가 폭에 따라 잰다
        // (단추 46dp · 접은 화면 3줄 / 펼친 화면 2줄).
        float topPad = PlayerBars.topHeight(density());
        float botPad = controls != null ? controls.bottomHeight(w)
                : PlayerBars.bottomHeight(w, density());
        float[] r = VideoFit.place(w, h, topPad, botPad,
                state.ratio(), videoW, videoH, state.rotation(),
                state.userScale(), state.panX(), state.panY());
        // 지금 영상이 영역보다 얼마나 넘치는가 — 핀치·끌기의 한계(px)
        boolean side = Rotation.sideways(state.rotation());
        float dispW = side ? r[VideoFit.H] : r[VideoFit.W];
        float dispH = side ? r[VideoFit.W] : r[VideoFit.H];
        overflowX = Math.max(0f, (dispW - w) / 2f);
        overflowY = Math.max(0f, (dispH - (h - topPad - botPad)) / 2f);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) texture.getLayoutParams();
        int nw = Math.max(1, Math.round(r[VideoFit.W]));
        int nh = Math.max(1, Math.round(r[VideoFit.H]));
        if (lp.width != nw || lp.height != nh) {
            lp.width = nw;
            lp.height = nh;
            lp.gravity = Gravity.TOP | Gravity.START;
            texture.setLayoutParams(lp);
        }
        texture.setRotation(state.rotation());      // 회전은 가운데를 축으로 — 재는 값은 이미 뒤집힌 크기
        texture.setX(r[VideoFit.X]);
        texture.setY(r[VideoFit.Y]);
        if (controls != null) controls.invalidate();
    }

    /** 두 손가락으로 민 거리(px) — 넘치는 만큼만 움직인다(영상이 화면 밖으로 떨어지지 않게). */
    private void panPixels(float dx, float dy) {
        if (overflowX > 0f) state.panBy(dx / overflowX, 0f);
        if (overflowY > 0f) state.panBy(0f, dy / overflowY);
        layoutVideo();
        if (controls != null) controls.invalidate();
    }

    /** 핀치 배율 — 1.0~4.0 으로 가두고 바로 다시 잰다. */
    private void zoomBy(float factor) {
        state.scaleBy(factor);
        layoutVideo();
        if (controls != null) controls.invalidate();
    }

    /**
     * 화면이 돌아갔다(회전·반접힘) — 겹침은 그대로 두고 자리만 다시 잡는다 (v1.0.11).
     * 전체화면으로 숨긴 시스템 바를 다시 숨기고, 화면 꺼짐 방지도 다시 건다.
     */
    void onConfigChanged() {
        if (closed) return;
        hideSystemBars(true);
        if (layer != null) layer.setKeepScreenOn(true);
        layoutVideo();
        if (controls != null) controls.invalidate();
    }

    // ────────────────────────────────────── 닫기

    void close() {
        if (closed) return;
        closed = true;
        ui.removeCallbacksAndMessages(null);
        releasePlayer();
        resetBrightness();
        hideSystemBars(false);
        if (layer != null && layer.getParent() instanceof ViewGroup) {
            ((ViewGroup) layer.getParent()).removeView(layer);
        }
        layer = null;
    }

    /** 뒤로 가기 — 잠겨 있으면 먼저 풀고, 아니면 닫는다. */
    boolean back() {
        if (locked) {
            setLocked(false);
            return true;
        }
        if (listener != null) listener.onClose(index, clipNow());
        return true;
    }

    boolean isShowing() {
        return !closed && layer != null && layer.getParent() != null;
    }

    int currentIndex() {
        return index;
    }

    /** 지금 보고 있는 동영상 — 목록 UI 가 재생시간을 채우는 데 쓴다. */
    Clip currentClip() {
        return clipNow();
    }

    // ────────────────────────────────────── 제어 바 (직접 그린다)

    /**
     * 위·아래 바를 직접 그린다 — 단추 자리는 `PlayerBars`(순수 자바)가 잰다 (v1.0.33).
     * 위 바: 제목·[✕] (높이 34dp) / 아래 바: 시간 · 시크바 · 단추 **2줄**(각 46dp).
     *
     *   1줄  [-10초] [◀ 이전] [▶ 재생] [16 / 1965] [다음 ▶] [+10초]
     *   2줄  [배속 1.0x] [비율 맞춤] [화면 회전] [잠금] [소리 6/15] [밝기 50%] [종료]
     */
    private class Controls extends View {

        private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final RectF topBar = new RectF();
        private final RectF bottomBar = new RectF();
        private final RectF closeR = new RectF();
        private final RectF seekR = new RectF();
        private final RectF errR = new RectF();
        private final RectF msgR = new RectF();
        private final RectF gesR = new RectF();
        /** 자리 13개 — 0~5 가 1줄(가운데 {@link PlayerBars#POS} 는 읽기 전용), 6~12 가 2줄. */
        private final RectF[] keyR = new RectF[PlayerBars.COUNT];
        /** 지금 열린 가운데 팝업 — {@link PlayerBars#SPEED} / {@link PlayerBars#RATIO} / -1(없음). */
        private int picker = -1;
        /** 팝업 판·카드 자리 (최대 6칸 — 배속 6개). */
        private final RectF popup = new RectF();
        private final RectF[] cardR = new RectF[6];
        private int cardN;
        /** 두 손가락 핀치 — 확대·축소. */
        private final ScaleGestureDetector pinch;
        /** 두 손가락 초점의 지난 자리 — 그 차이만큼 영상을 민다. */
        private float focusX;
        private float focusY;
        /** 이번 손가락이 영상 밀기인가(두 손가락 · 확대 상태의 가로 끌기). */
        private boolean panning;
        /** 가로 끌기로 민 누적 거리(px) — 마지막 MOVE 와의 차이만 적용한다. */
        private float panDx;
        private float panDy;

        private boolean seekDrag;
        private boolean moved;
        private float downX;
        private float downY;
        /** 이번 손가락이 끄는 게이지 단추 — {@link PlayerBars#VOL}·{@link PlayerBars#BRIGHT}, 아니면 -1. */
        private int gaugeDrag = -1;
        /** 화면 좌/우 절반 위아래 끌기 — 지금 그리고 있는 종류. */
        private int gesKind = PlayerGesture.NONE;
        /** 이번 손가락이 끌기인가 (탭과 구분). */
        private boolean gesTouching;
        private float gesStart;
        /** 끌기 오버레이를 언제까지 보여 줄까 (uptimeMillis). */
        private long gesUntil;
        /** 짧은 안내(`배속 1.25x`)를 언제까지 보여 줄까. */
        private long msgUntil;
        private String msg;
        /** 끌기 판정 터치 슬롭 (px). */
        private final int slop;

        Controls(Context c) {
            super(c);
            setClickable(true);
            pText.setTypeface(Dos.mono());
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(Math.max(1f, Dos.dp(c, 1f)));
            pFill.setStyle(Paint.Style.FILL);
            for (int i = 0; i < keyR.length; i++) keyR[i] = new RectF();
            for (int i = 0; i < cardR.length; i++) cardR[i] = new RectF();
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    zoomBy(d.getScaleFactor());     // 1.0 ~ 4.0
                    return true;
                }
            });
        }

        /** 가운데 팝업이 떠 있나 — 자동 숨김을 잠시 멈추는 데 쓴다. */
        boolean pickerOpen() {
            return picker >= 0;
        }

        /** 아래 바 전체 높이 (px) — 영상 자리를 비울 때 쓴다. */
        float bottomHeight(float w) {
            return PlayerBars.bottomHeight(w, density());
        }

        /** 다시 그릴 이유가 남아 있나 — 바나 오버레이가 떠 있을 때만 0.5초마다 다시 그린다. */
        boolean needsFrame() {
            long now = SystemClock.uptimeMillis();
            if (bars) return true;
            if (msg != null && now < msgUntil) return true;
            return gesKind != PlayerGesture.NONE && now < gesUntil;
        }

        // ── 그리기

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            int h = getHeight();
            float d = density();

            if (locked) {
                // 잠금 — 잠금 해제 단추만 남긴다 (끌기·단추 전부 듣지 않는다)
                layoutBars(w, h);
                layoutLockOnly(w, h);
                drawKey(c, keyR[PlayerBars.LOCK], "잠금 해제", true, 14f);
                return;
            }

            layoutBars(w, h);
            if (bars) {
                drawTopBar(c, d);
                drawBottomBar(c, d);
            }
            if (error != null) drawError(c, d);
            if (picker >= 0) {
                layoutPicker(w, h);
                drawPicker(c, w, h, d);
            }
            drawMsg(c, w, d);
            drawGesture(c, w, h, d);
        }

        /** 위 바 — 제목 + [✕]. v1.0.33 부터 위치(`16 / 1965`)는 1줄 가운데로 내려왔다. */
        private void drawTopBar(Canvas c, float d) {
            pFill.setColor(0xB0000000);
            c.drawRect(topBar, pFill);
            pLine.setColor(Dos.CYAN);
            c.drawLine(topBar.left, topBar.bottom, topBar.right, topBar.bottom, pLine);
            pText.setTextAlign(Paint.Align.LEFT);
            pText.setTextSize(Dos.sp(getContext(), 12.5f));
            pText.setColor(Dos.WHITE);
            String title = "▶ " + titleOf(clipNow());
            c.drawText(fit(title, closeR.left - 14f * d, 12.5f),
                    topBar.left + 6f * d, topBar.centerY() + pText.getTextSize() * 0.36f, pText);
            drawKey(c, closeR, "✕", true, 14f);
        }

        /** 아래 바 — 시간·시크바·1줄·2줄 (그리고 떠 있으면 선택 바). */
        private void drawBottomBar(Canvas c, float d) {
            pFill.setColor(0xB0000000);
            c.drawRect(bottomBar, pFill);
            pLine.setColor(Dos.CYAN);
            c.drawLine(bottomBar.left, bottomBar.top, bottomBar.right, bottomBar.top, pLine);

            long pos = position();
            // 시간 — 시크바 위 왼쪽
            pText.setTextAlign(Paint.Align.LEFT);
            pText.setTextSize(Dos.sp(getContext(), 11f));
            pText.setColor(Dos.PALE);
            c.drawText(MyVideoCore.time(pos) + " / " + MyVideoCore.time(duration), bottomBar.left + 6f * d,
                    seekR.top - 2f * d, pText);

            // 시크바 — 손가락 자리(seekR) 가운데에 두꺼운 막대
            float cy = seekR.centerY();
            float th = 5f * d;
            pFill.setColor(Dos.DIM);
            c.drawRect(seekR.left, cy - th / 2f, seekR.right, cy + th / 2f, pFill);
            float f = PlayerState.fraction(pos, duration);
            if (f > 0f) {
                pFill.setColor(Dos.YELLOW);
                c.drawRect(seekR.left, cy - th / 2f, seekR.left + seekR.width() * f, cy + th / 2f, pFill);
            }
            pFill.setColor(Dos.WHITE);
            float kx = seekR.left + Math.max(4f * d, Math.min(seekR.width() - 4f * d, seekR.width() * f));
            c.drawCircle(kx, cy, Math.max(5f * d, Dos.dp(getContext(), 5)), pFill);

            // ── 1줄 (좌우 대칭) — 뒤로 · 이전 · 재생 · 위치 · 다음 · 앞으로
            boolean canPrev = MyVideoCore.step(index, clips.length, -1) >= 0;
            boolean canNext = MyVideoCore.step(index, clips.length, 1) >= 0;
            drawKey(c, keyR[PlayerBars.BACK10], "-10초", can(PlayerBars.BACK10, prepared), 12.5f);
            drawKey(c, keyR[PlayerBars.PREV], "◀ 이전", can(PlayerBars.PREV, canPrev), 12.5f);
            drawKey(c, keyR[PlayerBars.PLAY], playing() ? "⏸ 일시정지" : "▶ 재생",
                    can(PlayerBars.PLAY, prepared), 12.5f);
            drawPos(c, keyR[PlayerBars.POS], MyVideoCore.count(index, clips.length), d);
            drawKey(c, keyR[PlayerBars.NEXT], "다음 ▶", can(PlayerBars.NEXT, canNext), 12.5f);
            drawKey(c, keyR[PlayerBars.FWD10], "+10초", can(PlayerBars.FWD10, prepared), 12.5f);

            // ── 2줄 — 모양 · 잠금 · 환경 · 종료
            int[] vol = volumeNow();
            float bf = PlayerState.brightFraction(brightness());
            drawKey(c, keyR[PlayerBars.SPEED], "배속 " + state.speedLabel(),
                    can(PlayerBars.SPEED, prepared), 12.5f);
            drawKey(c, keyR[PlayerBars.RATIO], PlayerState.ratioButtonLabel(), true, 12.5f);
            drawKey(c, keyR[PlayerBars.ROT], "화면 회전", true, 12.5f);
            drawKey(c, keyR[PlayerBars.LOCK], "잠금", true, 12.5f);
            drawGauge(c, keyR[PlayerBars.VOL], PlayerState.volumeLabel(vol[0], vol[1]),
                    PlayerState.volumeFraction(vol[0], vol[1]), d);
            drawGauge(c, keyR[PlayerBars.BRIGHT], "밝기 " + PlayerState.percent(bf), bf, d);
            drawKey(c, keyR[PlayerBars.CLOSE], "종료", true, 13f);

        }

        private float brightness() {
            try {
                return activity.getWindow().getAttributes().screenBrightness;
            } catch (RuntimeException e) {
                return 0.5f;
            }
        }

        /** 1줄 자리를 잴 때 쓰는 글자 — 재생/일시정지 중 **긴 쪽**으로 재서 칸이 흔들리지 않게. */
        private String[] row1Labels() {
            return new String[]{"-10초", "◀ 이전", "⏸ 일시정지",
                    MyVideoCore.count(index, clips.length), "다음 ▶", "+10초"};
        }

        /**
         * 2줄 자리를 잴 때 쓰는 글자 — `[소리]`·`[밝기]` 는 **가장 긴 수치**(`소리 15/15`·`밝기 100%`)로
         * 재서 게이지를 끌어도 칸 폭이 흔들리지 않는다.
         */
        private String[] row2Labels() {
            return new String[]{"배속 " + state.speedLabel(), PlayerState.ratioButtonLabel(),
                    "화면 회전", "잠금", "소리 15/15", "밝기 100%", "종료"};
        }

        /** 위·아래 바와 단추·칩 자리 — 두 줄은 고정, 폭만 글자 길이에 비례해 나눈다(PlayerBars). */
        private void layoutBars(int w, int h) {
            refreshButtons();               // v1.1.0 — 두뇌가 단추 구성을 내려준다
            float d = density();
            float top = PlayerBars.topHeight(d);
            topBar.set(0f, 0f, w, top);
            closeR.set(w - top, 0f, w, top);

            float bh = PlayerBars.bottomHeight(w, d);
            bottomBar.set(0f, h - bh, w, h);
            float[] sk = PlayerBars.seek(0f, bottomBar.top, w, d);
            seekR.set(sk[0], sk[1], sk[0] + sk[2], sk[1] + sk[3]);

            float keysTop = PlayerBars.keysTop(bottomBar.top, d);
            float[][] ks = PlayerBars.keys(0f, w, keysTop, d, row1Labels(), row2Labels());
            for (int i = 0; i < PlayerBars.COUNT; i++) {
                keyR[i].set(ks[i][0], ks[i][1], ks[i][0] + ks[i][2], ks[i][1] + ks[i][3]);
            }

            errR.set(w * 0.08f, h * 0.28f, w * 0.92f, h * 0.42f);
        }

        // ── 가운데 팝업 (2026-12-15 확정 — 1줄 위 칩 바 대신)

        /**
         * 팝업 판과 카드 자리 (px).
         *
         *   ┌──────────────────────────────┐
         *   │ 배속                         │  ← 제목 띠
         *   │ [0.5x] [0.75x] [1.0x]        │  ← 3열 × 2줄
         *   │ [1.25x] [1.5x] [2.0x]        │
         *   └──────────────────────────────┘
         *
         *   ┌──────────────────────────────┐
         *   │ 화면 비율                     │
         *   │ [▭ 원본][▭ 채우기][▭ 폭]     │  ← 사각형 그림 + 이름
         *   │ [▭ 높이][↔ 위치 조정]        │
         *   └──────────────────────────────┘
         */
        private void layoutPicker(int w, int h) {
            float d = density();
            boolean speed = picker == PlayerBars.SPEED;
            float panelW = Math.min(w - 16f * d, 330f * d);
            int cols = 3;
            float pad = 10f * d;
            float gap = 6f * d;
            int n = speed ? PlayerState.SPEED_LABELS.length : 5;
            cardN = n;
            int rows = (n + cols - 1) / cols;
            // 아래 제어 바를 가리지 않게 — 화면이 짧으면(가로 화면) 카드를 줄여 맞춘다
            float avail = Math.max(60f * d, (bottomBar.top - topBar.bottom) - 8f * d);
            float cardH = (avail - pad * 2f - 24f * d - 6f * d - (rows - 1) * gap) / rows;
            float maxCard = speed ? 42f * d : 86f * d;
            if (cardH > maxCard) cardH = maxCard;
            if (cardH < 30f * d) cardH = 30f * d;
            float panelH = pad * 2f + 24f * d + 6f * d + rows * cardH + (rows - 1) * gap;
            float cx = w / 2f;
            float areaTop = topBar.bottom;
            float areaBot = bottomBar.top;
            float cy = areaTop + Math.max(0f, (areaBot - areaTop) / 2f);
            float top = cy - panelH / 2f;
            if (top < areaTop + 4f * d) top = areaTop + 4f * d;
            if (top + panelH > areaBot - 4f * d) top = Math.max(areaTop + 4f * d, areaBot - 4f * d - panelH);
            popup.set(cx - panelW / 2f, top, cx + panelW / 2f, top + panelH);

            float left = popup.left + pad;
            float gridW = panelW - pad * 2f;
            float eachW = (gridW - gap * (cols - 1)) / cols;
            float y0 = popup.top + pad + 24f * d + 6f * d;
            for (int i = 0; i < n && i < cardR.length; i++) {
                int r = i / cols;
                int c = i % cols;
                float x = left + c * (eachW + gap);
                float y = y0 + r * (cardH + gap);
                cardR[i].set(x, y, x + eachW, y + cardH);
            }
        }

        /** 가운데 팝업 — 불투명 검정 판 + 시안 테두리. 아래 제어 바는 가리지 않는다. */
        private void drawPicker(Canvas c, int w, int h, float d) {
            if (popup.width() <= 0f) return;
            pFill.setColor(0xFF05080C);          // 완전 불투명 — 뒤 영상이 비치지 않는다
            c.drawRect(popup, pFill);
            pLine.setColor(Dos.CYAN);
            c.drawRect(popup, pLine);

            // 제목 띠
            RectF title = new RectF(popup.left + 1f, popup.top + 1f, popup.right - 1f, popup.top + 25f * d);
            pFill.setColor(Dos.CURSOR_BG);
            c.drawRect(title, pFill);
            pText.setTextAlign(Paint.Align.LEFT);
            pText.setTextSize(Dos.sp(getContext(), 12f));
            pText.setColor(Dos.BLACK);
            c.drawText(picker == PlayerBars.SPEED ? " 배속" : " 화면 비율",
                    title.left + 4f * d, title.centerY() + pText.getTextSize() * 0.36f, pText);

            if (picker == PlayerBars.SPEED) {
                for (int i = 0; i < cardN; i++) {
                    boolean on = i == state.speedIndex();
                    RectF r = cardR[i];
                    pFill.setColor(on ? Dos.YELLOW : 0xFF07242C);
                    c.drawRect(r, pFill);
                    pLine.setColor(on ? Dos.YELLOW : Dos.CYAN);
                    c.drawRect(r, pLine);
                    drawLabel(c, r, PlayerState.speedLabelAt(i), on ? Dos.BLACK : Dos.WHITE, 12.5f);
                }
                return;
            }

            // 화면 비율 — 카드마다 사각형 그림 + 이름
            for (int i = 0; i < cardN; i++) {
                RectF r = cardR[i];
                boolean freeCard = i == PlayerState.CHIP_FREE;
                boolean on = freeCard ? state.free() : (i == state.ratio() && !state.free());
                pFill.setColor(on ? Dos.YELLOW : 0xFF07242C);
                c.drawRect(r, pFill);
                pLine.setColor(on ? Dos.YELLOW : Dos.CYAN);
                c.drawRect(r, pLine);

                RectF shape = new RectF(r.left + 6f * d, r.top + 5f * d, r.right - 6f * d, r.top + 50f * d);
                drawRatioShape(c, shape, i, on, d);
                String label = freeCard ? PlayerState.freeLabel() : PlayerState.ratioLabelAt(i);
                pText.setTextAlign(Paint.Align.CENTER);
                pText.setTextSize(Dos.sp(getContext(), 10.5f));
                pText.setColor(on ? Dos.BLACK : Dos.WHITE);
                c.drawText(fit(label, r.width() - 6f * d, 10.5f),
                        r.centerX(), r.bottom - 8f * d, pText);
                pText.setTextAlign(Paint.Align.LEFT);
            }
        }

        /**
         * 화면 비율 카드의 사각형 그림 — 바깥 상자(화면) 안에 영상이 어떻게 놓이는지.
         *  0 원본  : 비율 지킨 안쪽 사각형(여백)
         *  1 채우기: 화면을 꽉 채우고 넘치는 쪽에 잘림 표시
         *  2 폭    : 가로를 꽉, 위아래가 넘침
         *  3 높이  : 세로를 꽉, 좌우가 넘침
         *  4 위치 조정: 지금 모양 + 사방 화살표(손가락으로 옮기고 키운다)
         */
        private void drawRatioShape(Canvas c, RectF box, int kind, boolean on, float d) {
            int ink = on ? Dos.BLACK : Dos.YELLOW;
            int edge = on ? 0xFF004A55 : Dos.CYAN;
            // 바깥 — 화면
            pLine.setColor(edge);
            c.drawRect(box, pLine);

            float bw = box.width();
            float bh = box.height();
            float aspect = 16f / 9f;
            float iw;
            float ih;
            if (kind == 1) {                     // 화면 채우기 — 꽉 채움
                iw = bw;
                ih = bh;
            } else if (kind == 2) {              // 폭 맞춤 — 가로 꽉, 세로 넘침
                iw = bw;
                ih = Math.min(bh * 1.9f, bw / aspect * 1.45f);
            } else if (kind == 3) {              // 높이 맞춤 — 세로 꽉, 가로 넘침
                ih = bh;
                iw = Math.min(bw * 1.9f, bh * aspect * 1.45f);
            } else {                             // 원본·위치 조정 — 안에 맞춤
                iw = Math.min(bw, bh * aspect);
                ih = iw / aspect;
            }
            float il = box.centerX() - iw / 2f;
            float it = box.centerY() - ih / 2f;
            RectF inner = new RectF(il, it, il + iw, it + ih);
            int save = c.save();
            c.clipRect(box);                     // 상자 밖으로 넘친 부분은 잘라 보여 준다
            pFill.setColor(on ? 0x66000000 : 0xAA00A6BE);
            c.drawRect(inner, pFill);
            pLine.setColor(ink);
            c.drawRect(inner, pLine);
            c.restoreToCount(save);

            if (kind >= 1 && kind <= 3) {
                // 넘치는 쪽 — 상자 밖으로 나간 변에 짧은 사선 눈금
                pLine.setColor(ink);
                if (kind == 1 || kind == 2) {
                    if (ih > bh) {
                        c.drawLine(box.left, box.top, box.left + 5f * d, box.top - 3f * d, pLine);
                        c.drawLine(box.right, box.bottom, box.right - 5f * d, box.bottom + 3f * d, pLine);
                    }
                }
                if (kind == 1 || kind == 3) {
                    if (iw > bw) {
                        c.drawLine(box.left, box.centerY(), box.left - 3f * d, box.centerY() - 4f * d, pLine);
                        c.drawLine(box.right, box.centerY(), box.right + 3f * d, box.centerY() + 4f * d, pLine);
                    }
                }
            }
            if (kind == 4) {
                // 위치 조정 — 사방 화살표
                pText.setTextAlign(Paint.Align.CENTER);
                pText.setTextSize(Dos.sp(getContext(), 9f));
                pText.setColor(ink);
                float m = pText.getTextSize();
                c.drawText("↔", box.centerX(), box.top + m * 0.9f, pText);
                c.drawText("↕", box.centerX(), box.bottom - 1f * d, pText);
                pText.setTextAlign(Paint.Align.LEFT);
            }
        }

        /** 팝업에서 고른 값 적용 — 배속 또는 화면 비율(위치 조정 포함). */
        private void chooseCard(int i) {
            if (picker == PlayerBars.SPEED) {
                state.setSpeed(i);
                applySpeed();
                setMsg("배속 " + state.speedLabel());
            } else if (i == PlayerState.CHIP_FREE) {
                boolean on = state.toggleFree();
                setMsg(on ? "위치 조정 — 손가락으로 옮기고 키운 뒤 다시 누르면 고정"
                        : "위치·크기 고정 — 소리·밝기 제스처로 돌아왔습니다");
            } else {
                state.setRatio(i);
                layoutVideo();
                setMsg("화면 비율 " + state.ratioLabel());
            }
            picker = -1;
            showBars();
            invalidate();
        }

        private void layoutLockOnly(int w, int h) {
            float s = Math.max(Dos.dp(getContext(), 110), PlayerBars.KEY_DP * 2.4f * density());
            keyR[PlayerBars.LOCK].set(w - s - 10f * density(), h - s - 10f * density(),
                    w - 10f * density(), h - 10f * density());
        }

        /**
         * 단추 하나 — 켜진 단추는 청록 바탕 + 검은 글씨, 못 누르는 단추는 어두운 바탕.
         * 글자가 칸보다 넓으면 12.5sp → 9sp 까지 줄여 맞춘다(잘리거나 뭉개지지 않게).
         */
        private void drawKey(Canvas c, RectF r, String label, boolean enabled, float sizeSp) {
            if (r.width() <= 0f || r.height() <= 0f) return;
            pFill.setColor(enabled ? Dos.CURSOR_BG : 0x55006A6A);
            c.drawRect(r, pFill);
            pLine.setColor(enabled ? Dos.YELLOW : Dos.DIM);
            c.drawRect(r, pLine);
            drawLabel(c, r, label, enabled ? Dos.BLACK : 0xAA000000, sizeSp);
        }

        /**
         * v1.0.33 — `16 / 1965` 를 보여 주는 **읽기 전용** 칸. 단추처럼 보이지 않게 어두운 바탕에
         * 흐린 테두리, 글자는 노랑.
         */
        private void drawPos(Canvas c, RectF r, String label, float d) {
            if (r.width() <= 0f || r.height() <= 0f || label == null) return;
            pFill.setColor(0x44006A6A);
            c.drawRect(r, pFill);
            pLine.setColor(Dos.DIM);
            c.drawRect(r, pLine);
            drawLabel(c, r, label, Dos.YELLOW, 12.5f);
        }

        /**
         * v1.0.33 — `[소리]`·`[밝기]` 단추. **바탕의 채움 폭이 지금 값**이고, 왼쪽·오른쪽 끝의
         * `◀` `▶` 는 그쪽을 탭하면 한 칸씩 움직인다는 표시다.
         */
        private void drawGauge(Canvas c, RectF r, String label, float f, float d) {
            if (r.width() <= 0f || r.height() <= 0f) return;
            float fr = Math.max(0f, Math.min(1f, f));
            pFill.setColor(0x66006A6A);
            c.drawRect(r, pFill);
            if (fr > 0f) {
                pFill.setColor(Dos.CURSOR_BG);
                c.drawRect(r.left + 1f, r.top + 1f,
                        r.left + 1f + (r.width() - 2f) * fr, r.bottom - 1f, pFill);
            }
            pLine.setColor(Dos.YELLOW);
            c.drawRect(r, pLine);

            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(Dos.sp(getContext(), 8f));
            pText.setColor(0x99FFFFFF);
            float my = r.centerY() + pText.getTextSize() * 0.36f;
            c.drawText("◀", r.left + 5f * d, my, pText);
            c.drawText("▶", r.right - 5f * d, my, pText);
            pText.setTextAlign(Paint.Align.LEFT);

            drawLabel(c, r, label, Dos.WHITE, 12f);
        }

        /** 칸 가운데 글자 — 칸보다 넓으면 9sp 까지 줄이고, 그래도 넓으면 `…` 로 줄인다. */
        private void drawLabel(Canvas c, RectF r, String label, int color, float sizeSp) {
            if (label == null) return;
            float d = density();
            float room = Math.max(4f * d, r.width() - 6f * d);
            float size = sizeSp;
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setColor(color);
            pText.setTextSize(Dos.sp(getContext(), size));
            while (size > 9f && pText.measureText(label) > room) {
                size -= 0.5f;
                pText.setTextSize(Dos.sp(getContext(), size));
            }
            c.drawText(fit(label, room, size), r.centerX(),
                    r.centerY() + pText.getTextSize() * 0.36f, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        /** 글자가 칸보다 넓으면 `…` 로 줄인다 — 그릴 글자 크기를 넘겨 측정한다. */
        private String fit(String s, float maxW, float sizeSp) {
            if (s == null) return "";
            if (maxW <= 0) return "";
            pText.setTextSize(Dos.sp(getContext(), sizeSp));
            if (pText.measureText(s) <= maxW) return s;
            int n = s.length();
            while (n > 1) {
                String t = s.substring(0, n) + "…";
                if (pText.measureText(t) <= maxW) return t;
                n--;
            }
            return "…";
        }

        /** 재생 오류 — [다른 앱으로 열기]. */
        private void drawError(Canvas c, float d) {
            pFill.setColor(0xE0000000);
            c.drawRect(errR, pFill);
            pLine.setColor(Dos.YELLOW);
            c.drawRect(errR, pLine);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(Dos.sp(getContext(), 11f));
            pText.setColor(Dos.YELLOW);
            c.drawText(fit(error, errR.width() - 16f * d, 11f),
                    errR.centerX(), errR.centerY() - 7f * d, pText);
            pText.setColor(Dos.WHITE);
            c.drawText("[다른 앱으로 열기] 를 누르세요", errR.centerX(),
                    errR.centerY() + 15f * d, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        /** v1.0.33 — `배속 1.25x`·`화면 회전 90°` 같은 짧은 안내 (1.4초). */
        private void drawMsg(Canvas c, int w, float d) {
            if (msg == null) return;
            long now = SystemClock.uptimeMillis();
            if (now >= msgUntil) {
                msg = null;
                return;
            }
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(Dos.sp(getContext(), 11.5f));
            float tw = pText.measureText(msg);
            float bw = tw + 20f * d;
            float bh = 24f * d;
            float left = (w - bw) / 2f;
            float top = bottomBar.top - bh - 8f * d;
            msgR.set(left, top, left + bw, top + bh);
            pFill.setColor(0xE0000000);
            c.drawRect(msgR, pFill);
            pLine.setColor(Dos.CYAN);
            c.drawRect(msgR, pLine);
            pText.setColor(Dos.YELLOW);
            c.drawText(msg, msgR.centerX(), msgR.centerY() + pText.getTextSize() * 0.36f, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        /**
         * v1.0.33 — 화면을 위아래로 끄는 동안 가운데 뜨는 오버레이.
         * 왼쪽 절반은 `소리 6/15`, 오른쪽 절반은 `밝기 50%` — 수치와 막대가 손가락을 따라 움직이고,
         * 손을 떼면 0.9초 뒤 사라진다.
         */
        private void drawGesture(Canvas c, int w, int h, float d) {
            if (gesKind == PlayerGesture.NONE) return;
            if (SystemClock.uptimeMillis() >= gesUntil) return;
            String title;
            float f;
            if (gesKind == PlayerGesture.VOLUME) {
                int[] v = volumeNow();
                f = PlayerState.volumeFraction(v[0], v[1]);
                title = PlayerState.volumeLabel(v[0], v[1]);
            } else {
                f = PlayerState.brightFraction(brightness());
                title = "밝기 " + PlayerState.percent(f);
            }
            float bw = Math.min(260f * d, w * 0.8f);
            float bh = 58f * d;
            float left = (w - bw) / 2f;
            float top = h * 0.44f - bh / 2f;
            gesR.set(left, top, left + bw, top + bh);
            pFill.setColor(0xD8000000);
            c.drawRect(gesR, pFill);
            pLine.setColor(Dos.CYAN);
            c.drawRect(gesR, pLine);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(Dos.sp(getContext(), 13f));
            pText.setColor(Dos.WHITE);
            c.drawText(title, gesR.centerX(), gesR.top + 21f * d, pText);
            float barL = gesR.left + 14f * d;
            float barR = gesR.right - 14f * d;
            float barY = gesR.bottom - 17f * d;
            pFill.setColor(Dos.DIM);
            c.drawRect(barL, barY, barR, barY + 8f * d, pFill);
            if (f > 0f) {
                pFill.setColor(Dos.YELLOW);
                c.drawRect(barL, barY, barL + (barR - barL) * f, barY + 8f * d, pFill);
            }
            pText.setTextAlign(Paint.Align.LEFT);
        }

        /** 시크바를 만질 수 있는 상태인가 (바가 떠 있고 오류가 없을 때). */
        private boolean layoutSeekingPossible() {
            return prepared && duration > 0 && error == null;
        }

        // ── 손가락

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            // ── 두 손가락 — 핀치 확대/축소 + 초점 이동(위치 조정). 잠금이면 듣지 않는다.
            if (!locked && ev.getPointerCount() >= 2) {
                pinch.onTouchEvent(ev);
                if (ev.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
                    focusX = pinch.getFocusX();
                    focusY = pinch.getFocusY();
                    seekDrag = false;
                    gaugeDrag = -1;
                    gesTouching = false;
                    panning = true;
                } else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float fx = pinch.getFocusX();
                    float fy = pinch.getFocusY();
                    panPixels(fx - focusX, fy - focusY);
                    focusX = fx;
                    focusY = fy;
                    showBars();
                }
                return true;
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    downX = ev.getX();
                    downY = ev.getY();
                    moved = false;
                    seekDrag = false;
                    gaugeDrag = -1;
                    gesTouching = false;
                    panning = false;
                    panDx = 0f;
                    panDy = 0f;
                    gesKind = PlayerGesture.NONE;
                    gesUntil = 0L;
                    if (locked) return true;
                    layoutBars(getWidth(), getHeight());
                    if (bars && error == null) {
                        if (keyR[PlayerBars.VOL].contains(downX, downY)) {
                            gaugeDrag = PlayerBars.VOL;
                        } else if (keyR[PlayerBars.BRIGHT].contains(downX, downY)) {
                            gaugeDrag = PlayerBars.BRIGHT;
                        }
                    }
                    return true;
                }

                case MotionEvent.ACTION_MOVE: {
                    if (locked) return true;
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (!moved && (Math.abs(dx) > slop * 0.5f || Math.abs(dy) > slop * 0.5f)) moved = true;

                    // 1) 시크바 끌기
                    if (!seekDrag && gaugeDrag < 0 && !gesTouching && moved && bars
                            && layoutSeekingPossible() && seekR.contains(downX, downY)) {
                        seekDrag = true;
                    }
                    if (seekDrag) {
                        float f = (ev.getX() - seekR.left) / Math.max(1f, seekR.width());
                        seekToFraction(Math.max(0f, Math.min(1f, f)));
                        invalidate();
                        return true;
                    }

                    // 2) [소리]·[밝기] 단추를 좌우로 끌어 바로 맞추기
                    if (gaugeDrag >= 0 && moved) {
                        RectF r = keyR[gaugeDrag];
                        float f = (ev.getX() - r.left) / Math.max(1f, r.width());
                        if (gaugeDrag == PlayerBars.VOL) volumeSet(f);
                        else brightSet(f);
                        showBars();
                        invalidate();
                        return true;
                    }

                    // 3) 가로로 끌기 — 영상이 좌우로 넘칠 때 위치를 민다(소리·밝기와 겹치지 않는다)
                    if (error == null && !seekDrag && gaugeDrag < 0 && !gesTouching) {
                        boolean onVideo = !bars
                                || (!topBar.contains(downX, downY)
                                && !bottomBar.contains(downX, downY));
                        if (onVideo && PlayerGesture.isHorizontalDrag(dx, dy, slop)) {
                            panning = true;
                            panPixels(dx - panDx, dy - panDy);
                            panDx = dx;
                            panDy = dy;
                            showBars();
                            return true;
                        }
                    }
                    if (panning) {
                        panDx = dx;
                        panDy = dy;
                        return true;
                    }

                    // 4) [위치 조정] 이 켜져 있으면 한 손가락 끌기(위아래 포함)가 영상 이동
                    if (error == null && state.free() && !gesTouching) {
                        boolean onVideo = !bars
                                || (!topBar.contains(downX, downY)
                                && !bottomBar.contains(downX, downY));
                        if (onVideo && PlayerGesture.isDrag(dx, dy, slop)) {
                            panning = true;
                            panPixels(dx - panDx, dy - panDy);
                            panDx = dx;
                            panDy = dy;
                            showBars();
                            return true;
                        }
                    }

                    // 5) 화면 좌/우 절반 위아래 끌기 — 소리(왼쪽) · 밝기(오른쪽)
                    if (error == null) {
                        if (!gesTouching) {
                            boolean onVideo = !bars
                                    || (!topBar.contains(downX, downY)
                                    && !bottomBar.contains(downX, downY));
                            if (onVideo && PlayerGesture.isDrag(dx, dy, slop)) {
                                gesTouching = true;
                                gesKind = PlayerGesture.kind(downX, getWidth());
                                gesStart = gesKind == PlayerGesture.VOLUME
                                        ? volumeFractionNow()
                                        : PlayerState.brightFraction(brightness());
                                showBars();
                            }
                        }
                        if (gesTouching) {
                            float f = PlayerGesture.slide(gesStart, downY - ev.getY(), getHeight());
                            if (gesKind == PlayerGesture.VOLUME) volumeSet(f);
                            else brightSet(f);
                            gesUntil = SystemClock.uptimeMillis() + 900L;
                            invalidate();
                            return true;
                        }
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP: {
                    if (seekDrag) {
                        seekDrag = false;
                        showBars();
                        return true;
                    }
                    if (gaugeDrag >= 0 && moved) {
                        gaugeDrag = -1;
                        showBars();
                        return true;
                    }
                    gaugeDrag = -1;
                    if (panning) {
                        panning = false;
                        showBars();
                        invalidate();
                        return true;
                    }
                    if (gesTouching) {
                        gesTouching = false;
                        gesUntil = SystemClock.uptimeMillis() + 900L;
                        showBars();
                        invalidate();
                        return true;
                    }
                    if (moved) {
                        // v1.0.33 — 좌우로 밀어도 이전/다음으로 넘기지 않는다
                        return true;
                    }
                    tap(ev.getX(), ev.getY());
                    return true;
                }

                case MotionEvent.ACTION_CANCEL:
                    moved = false;
                    seekDrag = false;
                    gaugeDrag = -1;
                    panning = false;
                    gesTouching = false;
                    gesUntil = SystemClock.uptimeMillis() + 900L;
                    return true;

                default:
                    return super.onTouchEvent(ev);
            }
        }

        /**
         * 한 번 탭 (v1.0.33) — 단추를 먼저 보고, 단추가 아닌 곳이면 **가운데 탭 = 위·아래 바 켜고 끄기**.
         * 좌우 탭·좌우 밀기로 이전/다음을 넘기던 동작은 없앴다(하단 `[◀ 이전]`·`[다음 ▶]` 가 그 몫을 한다).
         */
        private void tap(float x, float y) {
            if (locked) {
                if (keyR[PlayerBars.LOCK].contains(x, y)) setLocked(false);
                return;
            }
            if (error != null && errR.contains(x, y)) {
                if (!gapMessage.isEmpty() && !gapAsked) {
                    askCodecPack();
                    return;
                }
                if (listener != null) listener.onOpenWithOther(clipNow());
                return;
            }
            if (!bars) {
                showBars();
                return;
            }
            layoutBars(getWidth(), getHeight());

            // 가운데 팝업이 떠 있으면 카드·바깥 탭만 본다
            if (picker >= 0) {
                layoutPicker(getWidth(), getHeight());
                for (int i = 0; i < cardN && i < cardR.length; i++) {
                    if (cardR[i].contains(x, y)) {
                        chooseCard(i);
                        return;
                    }
                }
                if (!popup.contains(x, y)) {     // 바깥을 누르면 닫는다
                    picker = -1;
                    invalidate();
                }
                return;
            }

            if (closeR.contains(x, y)) {
                if (listener != null) listener.onClose(index, clipNow());
                return;
            }
            if (keyR[PlayerBars.PREV].contains(x, y)) {
                next(-1);
                return;
            }
            if (keyR[PlayerBars.NEXT].contains(x, y)) {
                next(1);
                return;
            }
            if (keyR[PlayerBars.PLAY].contains(x, y)) {
                if (can(PlayerBars.PLAY, prepared)) togglePlay();
                return;
            }
            if (keyR[PlayerBars.BACK10].contains(x, y)) {
                if (can(PlayerBars.BACK10, prepared)) seekBy(-PlayerState.SEEK_STEP_MS);
                return;
            }
            if (keyR[PlayerBars.FWD10].contains(x, y)) {
                if (can(PlayerBars.FWD10, prepared)) seekBy(PlayerState.SEEK_STEP_MS);
                return;
            }
            if (keyR[PlayerBars.SPEED].contains(x, y)) {
                if (!can(PlayerBars.SPEED, prepared)) return;
                // 가운데 팝업에서 한 번에 고른다 (2026-12-15 최종 확정)
                picker = picker == PlayerBars.SPEED ? -1 : PlayerBars.SPEED;
                showBars();
                invalidate();
                return;
            }
            if (keyR[PlayerBars.RATIO].contains(x, y)) {
                // 원본·채우기·폭·높이 + [위치 조정] 카드
                picker = picker == PlayerBars.RATIO ? -1 : PlayerBars.RATIO;
                showBars();
                invalidate();
                return;
            }
            if (keyR[PlayerBars.ROT].contains(x, y)) {
                int deg = state.nextRotation();
                layoutVideo();
                setMsg("화면 회전 " + deg + "°");      // v1.0.33 — 이름은 [화면 회전], 각도는 이 안내로
                showBars();
                return;
            }
            if (keyR[PlayerBars.LOCK].contains(x, y)) {
                setLocked(true);
                return;
            }
            if (keyR[PlayerBars.VOL].contains(x, y)) {
                volumeStep(tapStep(keyR[PlayerBars.VOL], x));
                invalidate();
                return;
            }
            if (keyR[PlayerBars.BRIGHT].contains(x, y)) {
                brightStep(tapStep(keyR[PlayerBars.BRIGHT], x));
                invalidate();
                return;
            }
            if (keyR[PlayerBars.CLOSE].contains(x, y)) {
                if (listener != null) listener.onClose(index, clipNow());
                return;
            }
            // 시크바를 그냥 콕 눌렀을 때 — 그 자리로 이동
            if (layoutSeekingPossible() && seekR.contains(x, y)) {
                seekToFraction((x - seekR.left) / Math.max(1f, seekR.width()));
                showBars();
                return;
            }
            // 위·아래 바의 빈 자리 — 아무 일도 하지 않는다
            if (y < topBar.bottom || y > bottomBar.top) return;
            // 영상 화면 한 번 탭 = 바 접기
            toggleBars();
        }

        /** 게이지 단추를 탭했을 때 방향 — 왼쪽 1/3 은 내리기, 나머지는 올리기. */
        private int tapStep(RectF r, float x) {
            float f = (x - r.left) / Math.max(1f, r.width());
            return f < 0.35f ? -1 : 1;
        }

        void setMsg(String s) {
            msg = s;
            msgUntil = SystemClock.uptimeMillis() + 1400L;
            if (layer != null) layer.setContentDescription(s);
            invalidate();
        }
    }
}
