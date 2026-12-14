package com.hsh.myvideo;

import java.util.Locale;

/**
 * 동영상 플레이어의 순수 계산 (v1.0.9) — `VideoPlayerView` 가 쓰는 자바 부분.
 * 안드로이드 의존이 없어 JVM 단위 시험(`tools/unittest/PlayerStateTest`)으로 그대로 검사한다.
 *
 *  · 배속      0.5x → 0.75x → 1.0x → 1.25x → 1.5x → 2.0x → 0.5x (누를 때마다 다음)
 *  · 화면 비율 원본 비율(contain) · 화면 채우기(cover) · 폭 맞춤 · 높이 맞춤 — 누를 때마다 다음 값
 *  · 확대·이동 두 손가락 핀치로 더 키우고 두 손가락(또는 확대 상태의 한 손가락)으로 민다.
 *    민 위치·배율은 **다른 비율을 새로 고르기 전까지** 그대로 유지된다(`userScale`·`panX`·`panY`).
 *  · 회전      0° → 90° → 180° → 270°  ({@link Rotation} 과 같은 규칙)
 *  · -10초/+10초 · 시크바 위치 · 시간 글자(0:07 / 1:02:03) · 같은 폴더 이전/다음
 *  · 밝기(창 밝기) · 소리(미디어 볼륨) 한 칸씩
 *
 * 비율 계산은 **화면에 놓일 사각형**을 돌려준다 — 회전이 90°·270° 면 사진처럼 가로·세로가
 * 뒤바뀐 것으로 보고, 플레이어가 그 사각형에 화면(Surface)을 맞춘 뒤 90° 돌려 그린다.
 */
class PlayerState {

    /** 배속 — 버튼에 그리는 글자와 같은 순서. */
    static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    static final String[] SPEED_LABELS = {"0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x"};
    /** 처음 배속 = 1.0x. */
    static final int SPEED_DEFAULT = 2;

    /**
     * 화면 비율 — 2026-12-15 사용자 확정 (실기기 피드백).
     *
     *   · {@link #RATIO_ORIGINAL}  원본 비율 — 영상 비율 그대로 화면 안에 맞춤(여백 생김)
     *   · {@link #RATIO_FILL}      화면 채우기 — 화면을 가득 채우고 넘치는 쪽은 잘림
     *   · {@link #RATIO_WIDTH}     폭 맞춤 — 가로 폭을 화면 폭에 맞춤(세로가 넘치면 잘림)
     *   · {@link #RATIO_HEIGHT}    높이 맞춤 — 세로 높이를 화면 높이에 맞춤(가로가 넘치면 잘림)
     *
     * 칩 선택 바는 두지 않는다(2026-12-15 확정) — `[화면 비율]` 을 누를 때마다 위 네 가지가 순환한다.
     * 대신 어느 비율에서든 **두 손가락 핀치로 더 키우고, 두 손가락(또는 확대 상태의 한 손가락)으로
     * 밀어 위치를 옮길 수 있다** — 그 값은 다른 비율을 새로 고르기 전까지 유지된다.
     */
    static final int RATIO_ORIGINAL = 0;
    static final int RATIO_FILL = 1;
    static final int RATIO_WIDTH = 2;
    static final int RATIO_HEIGHT = 3;
    static final String[] RATIO_LABELS = {"원본 비율", "화면 채우기", "폭 맞춤", "높이 맞춤"};
    /** 화면 비율 팝업의 다섯째 카드 = `위치 조정` (비율 번호가 아니라 토글). */
    static final int CHIP_FREE = 4;
    static final String FREE_LABEL = "위치 조정";
    /** 더 키울 수 있는 배율 범위 — 1.0 = 지금 비율 그대로. */
    static final float ZOOM_MIN = 1f;
    static final float ZOOM_MAX = 4f;

    /** [-10초] [+10초] 한 번에 옮기는 시간. */
    static final long SEEK_STEP_MS = 10000L;
    /** 밝기 한 칸 (창 밝기 0.05~1.0). */
    static final float BRIGHT_STEP = 0.1f;
    /** 밝기 최소 — 완전히 어둡게 두지 않는다. */
    static final float BRIGHT_MIN = 0.05f;

    private int speedAt = SPEED_DEFAULT;
    private int ratio = RATIO_ORIGINAL;
    private int rot;
    /** `위치 조정` — 켜면 한 손가락 끌기까지 영상 이동이 된다(끄면 소리·밝기 제스처). */
    private boolean free;
    /** 손가락으로 더 키운 배율 (1.0 ~ 4.0). */
    private float userScale = 1f;
    /** 민 위치 — 넘치는 폭·높이에 대한 비율(-1 ~ 1). */
    private float panX;
    private float panY;

    // ───────────────────────────────── 배속

    /** 지금 배속. */
    float speed() {
        return SPEEDS[speedAt];
    }

    /** 지금 배속의 버튼 글자 (`1.0x`). */
    String speedLabel() {
        return SPEED_LABELS[speedAt];
    }

    /** [배속] 을 눌렀다 — 다음 배속으로 돌고 그 글자를 돌려준다. */
    String nextSpeed() {
        speedAt = (speedAt + 1) % SPEEDS.length;
        return speedLabel();
    }

    /** 배속을 처음(1.0x)으로. */
    void resetSpeed() {
        speedAt = SPEED_DEFAULT;
    }

    /**
     * v1.0.33 — 선택 바(칩)에서 배속을 **바로** 고른다. 범위 밖이면 가까운 값으로 맞춘다.
     * 돌려주는 값은 고른 칸 번호다.
     */
    int setSpeed(int i) {
        speedAt = Math.max(0, Math.min(SPEEDS.length - 1, i));
        return speedAt;
    }

    /** 그 칸의 배속 글자 (`0.75x`). */
    static String speedLabelAt(int i) {
        int k = Math.max(0, Math.min(SPEED_LABELS.length - 1, i));
        return SPEED_LABELS[k];
    }

    static float speedAtValue(int i) {
        int k = Math.max(0, Math.min(SPEEDS.length - 1, i));
        return SPEEDS[k];
    }

    int speedIndex() {
        return speedAt;
    }

    // ───────────────────────────────── 비율

    int ratio() {
        return ratio;
    }

    String ratioLabel() {
        return RATIO_LABELS[ratio];
    }

    /** [화면 비율] 단추에 늘 쓰는 이름 — 지금 값은 칩 목록이 보여 준다. */
    static String ratioButtonLabel() {
        return "화면 비율";
    }

    /** [화면 비율] 을 눌렀다 — 원본 → 화면 채우기 → 폭 맞춤 → 높이 맞춤 → 원본. */
    String nextRatio() {
        ratio = (ratio + 1) % RATIO_LABELS.length;
        free = false;
        resetView();                 // 새 비율 = 새 크기 — 손가락으로 옮긴 것은 처음으로
        return ratioLabel();
    }

    void resetRatio() {
        ratio = RATIO_ORIGINAL;
        free = false;
        resetView();
    }

    /**
     * 비율을 번호로 고른다(시험·미리보기용). 새 비율을 고르면 옮기고 키운 것은 처음으로 돌아간다
     * (비율 자체가 바뀌었으므로). 돌려주는 값은 고른 번호.
     */
    int setRatio(int i) {
        ratio = Math.max(0, Math.min(RATIO_LABELS.length - 1, i));
        free = false;
        resetView();
        return ratio;
    }

    /** 그 칸의 비율 글자 (`폭 맞춤`). */
    static String ratioLabelAt(int i) {
        int k = Math.max(0, Math.min(RATIO_LABELS.length - 1, i));
        return RATIO_LABELS[k];
    }

    /** 다섯째 카드(`위치 조정`)의 글자. */
    static String freeLabel() {
        return FREE_LABEL;
    }

    // ───────────────────────────────── 확대·이동 (핀치 줌 · 끌기)

    /** `위치 조정` 이 켜져 있나 — 켜면 한 손가락 끌기도 영상을 옮긴다. */
    boolean free() {
        return free;
    }

    /**
     * `위치 조정` 을 켜고 끈다 — **켤 때도 끌 때도 지금 배율·위치는 그대로 둔다.**
     * (다른 비율을 새로 고르기 전까지 유지된다.)
     */
    boolean toggleFree() {
        free = !free;
        return free;
    }

    void setFree(boolean on) {
        free = on;
    }

    /** 손가락으로 더 키운 배율 — 1.0 이면 비율 그대로. */
    float userScale() {
        return userScale;
    }

    /** 배율을 정한다 — 1.0 ~ 4.0 으로 가둔다. */
    void setUserScale(float s) {
        if (Float.isNaN(s) || s < ZOOM_MIN) s = ZOOM_MIN;
        if (s > ZOOM_MAX) s = ZOOM_MAX;
        userScale = s;
    }

    /** 핀치 — 지금 배율에 `factor` 를 곱한다. */
    void scaleBy(float factor) {
        if (Float.isNaN(factor) || factor <= 0f) return;
        setUserScale(userScale * factor);
    }

    /** 옮긴 위치 — 넘치는 폭·높이에 대한 비율(-1 ~ 1). */
    float panX() {
        return panX;
    }

    float panY() {
        return panY;
    }

    /** 한 손가락 끌기 — 넘치는 폭·높이의 비율만큼 민다(양 끝에서 멈춘다). */
    void panBy(float fx, float fy) {
        if (Float.isNaN(fx) || Float.isNaN(fy)) return;
        panX = clampUnit(panX + fx);
        panY = clampUnit(panY + fy);
    }

    /** 옮기고 키운 것을 처음으로 — 다른 비율을 고를 때, 다음 동영상으로 갈 때. */
    void resetView() {
        userScale = 1f;
        panX = 0f;
        panY = 0f;
    }

    private static float clampUnit(float v) {
        if (v < -1f) return -1f;
        if (v > 1f) return 1f;
        return v;
    }

    // ───────────────────────────────── 회전

    int rotation() {
        return rot;
    }

    String rotationLabel() {
        return Rotation.label(rot);
    }

    /** [회전] — 90° 씩. */
    int nextRotation() {
        rot = Rotation.next(rot);
        return rot;
    }

    void resetRotation() {
        rot = 0;
    }

    // ───────────────────────────────── 사각형 (화면에 놓일 자리)

    /**
     * 화면에 놓일 사각형 {x, y, w, h} — 가운데 정렬(넘치면 x·y 가 음수).
     * 회전이 90°·270° 면 영상의 가로·세로를 뒤바꾼 것으로 보고 잰다.
     * view 나 video 크기가 0 이면 화면 전체를 돌려준다.
     *
     *   원본 비율   min(폭비, 높이비) — 여백(레터박스)
     *   화면 채우기 max(폭비, 높이비) — 넘치는 쪽은 잘림
     *   폭 맞춤     가로를 화면 폭에 (세로가 넘칠 수 있다)
     *   높이 맞춤   세로를 화면 높이에 (가로가 넘칠 수 있다)
     */
    static float[] rect(int ratio, float viewW, float viewH, int videoW, int videoH, int deg) {
        if (viewW <= 0f || viewH <= 0f) return new float[]{0f, 0f, 0f, 0f};
        if (videoW <= 0 || videoH <= 0) {
            return new float[]{0f, 0f, viewW, viewH};
        }
        float vw = Rotation.sideways(deg) ? videoH : videoW;
        float vh = Rotation.sideways(deg) ? videoW : videoH;
        float w;
        float h;
        if (ratio == RATIO_WIDTH) {
            w = viewW;
            h = viewW * vh / vw;
        } else if (ratio == RATIO_HEIGHT) {
            h = viewH;
            w = viewH * vw / vh;
        } else {
            float k = ratio == RATIO_FILL
                    ? Math.max(viewW / vw, viewH / vh)     // 채움 — 넘치는 쪽은 잘린다
                    : Math.min(viewW / vw, viewH / vh);    // 원본 — 여백(레터박스)
            w = vw * k;
            h = vh * k;
        }
        return new float[]{(viewW - w) / 2f, (viewH - h) / 2f, w, h};
    }

    // ───────────────────────────────── 시간 · 이동

    /** 시크바로 옮긴 위치 — 0 ~ 길이 사이. 길이를 모르면 0 아래로 내려가지 않게만 한다. */
    static long seek(long pos, long deltaMs, long duration) {
        long want = pos + deltaMs;
        if (want < 0) want = 0;
        if (duration > 0 && want > duration) want = duration;
        return want;
    }

    /** 시크바 위치(0~1) — 길이를 모르면 0. */
    static float fraction(long pos, long duration) {
        if (duration <= 0) return 0f;
        float f = (float) ((double) pos / (double) duration);
        if (f < 0f) return 0f;
        if (f > 1f) return 1f;
        return f;
    }

    /** 시크바 위치(0~1) → ms. */
    static long at(float fraction, long duration) {
        if (duration <= 0) return 0;
        float f = Math.max(0f, Math.min(1f, fraction));
        return (long) (f * duration);
    }

    /** `0:07` · `12:34` · `1:02:03`. */
    static String time(long ms) {
        if (ms < 0) ms = 0;
        long total = ms / 1000L;
        long h = total / 3600L;
        long m = (total % 3600L) / 60L;
        long s = total % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    /** `0:07 / 3:45`. */
    static String clock(long pos, long duration) {
        return time(pos) + " / " + time(duration);
    }

    /** 목록에서 delta 칸 — 목록 밖이면 -1. */
    static int step(int index, int count, int delta) {
        if (count <= 0) return -1;
        int i = index + delta;
        if (i < 0 || i >= count) return -1;
        return i;
    }

    /** `2 / 7`. */
    static String count(int index, int count) {
        if (count <= 0) return "0 / 0";
        int i = Math.max(0, Math.min(count - 1, index));
        return (i + 1) + " / " + count;
    }

    // ───────────────────────────────── 밝기 · 소리

    /** 창 밝기 한 칸 — 0.05 ~ 1.0. 처음(앱이 정하지 않은 -1)은 0.5 로 본다. */
    static float brightStep(float cur, int dir) {
        float base = cur < 0f ? 0.5f : cur;
        float next = base + dir * BRIGHT_STEP;
        if (next < BRIGHT_MIN) next = BRIGHT_MIN;
        if (next > 1f) next = 1f;
        return next;
    }

    /** 미디어 볼륨 한 칸 — 0 ~ max. */
    static int volumeStep(int cur, int dir, int max) {
        if (max <= 0) return 0;
        int next = cur + dir;
        if (next < 0) next = 0;
        if (next > max) next = max;
        return next;
    }

    /** `밝기 60%` · `소리 7/15`. */
    static String brightLabel(float v) {
        float b = v < 0f ? 0.5f : v;
        return "밝기 " + Math.round(b * 100f) + "%";
    }

    static String volumeLabel(int cur, int max) {
        if (max <= 0) return "소리 -";
        return "소리 " + cur + "/" + max;
    }

    // ───────────────────────────────── v1.0.33 — 게이지 · 끌어서 맞추기

    /** 소리 비율(0~1) — 단추 바탕 게이지·화면 가운데 오버레이가 쓴다. */
    static float volumeFraction(int cur, int max) {
        if (max <= 0) return 0f;
        float f = (float) cur / (float) max;
        return f < 0f ? 0f : (f > 1f ? 1f : f);
    }

    /** 밝기 비율(0~1) — 앱이 정하지 않은 -1 은 시스템 설정을 따르므로 0.5 로 본다. */
    static float brightFraction(float v) {
        float b = v < 0f ? 0.5f : v;
        return b < 0f ? 0f : (b > 1f ? 1f : b);
    }

    /** 비율(0~1) → 미디어 볼륨 칸 (가까운 정수). */
    static int volumeAt(float f, int max) {
        if (max <= 0) return 0;
        int v = Math.round(Math.max(0f, Math.min(1f, f)) * max);
        return Math.max(0, Math.min(max, v));
    }

    /** 비율(0~1) → 창 밝기 (0.05~1.0). */
    static float brightAt(float f) {
        float b = Math.max(0f, Math.min(1f, f));
        if (b < BRIGHT_MIN) b = BRIGHT_MIN;
        return b;
    }

    /** `50%` — 화면 가운데 오버레이의 밝기 수치. */
    static String percent(float f) {
        return Math.round(Math.max(0f, Math.min(1f, f)) * 100f) + "%";
    }

    /** 처음 상태로 — 다음 동영상을 열 때 쓴다 (배속·비율·회전·위치 조정). */
    void reset() {
        resetSpeed();
        resetRatio();
        resetRotation();
    }
}
