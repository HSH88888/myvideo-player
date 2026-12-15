package com.hsh.myvideo;

/**
 * 동영상 플레이어 **아래 제어 바**의 자리 계산 (v1.0.10 → v1.0.33) — `VideoPlayer` 가 쓰는 순수 자바 부분.
 *
 * v1.0.32 까지는 단추 12개를 폭에 따라 4칸씩 3줄 / 6칸씩 2줄로 흘려 놓았다. 그러면
 * `[◀ 이전]` · `[다음 ▶]` 이 서로 다른 줄에 떨어지고 현재 위치(`16 / 1965`)는 위 제목 줄에만 있어
 * 손이 어디를 눌러야 할지 매번 찾아야 했다. v1.0.33 은 **사진 뷰어(PhotoBars)처럼 두 줄을 뜻으로 나눈다**:
 *
 *   1줄  [-10초]  [◀ 이전]  [▶ 재생 / ⏸ 일시정지]  [16 / 1965]  [다음 ▶]  [+10초]
 *   2줄  [배속 1.0x] [비율 맞춤] [화면 회전] [잠금] [소리 6/15] [밝기 50%] [종료]
 *
 *  · 1줄은 **좌우 대칭** — 뒤로(-10초) · 이전 · 재생 · 위치 · 다음 · 앞으로(+10초).
 *    가운데 `16 / 1965` 는 누르는 단추가 아니라 **읽기만 하는 칸**이다(테두리 없이 노란 글자).
 *  · 2줄은 모양·잠금·환경 단추 일곱 개. `[잠금]` 은 1줄에서 2줄로 내려왔다.
 *  · `[회전 0°]` → **`[화면 회전]`** — 각도는 누를 때 짧은 안내(`화면 회전 90°`)로 알려 준다.
 *  · `[소리]`·`[밝기]` 단추는 **바탕에 지금 값만큼 찬 게이지**가 그려진다(자리만 여기서 잰다).
 *
 * 폭은 **글자 길이에 비례**해 나눈다({@link #row1Weights}·{@link #row2Weights}) — 접은 화면(374dp)에서
 * 여섯·일곱 칸을 똑같이 나누면 `⏸ 일시정지`·`16 / 1965` 같은 긴 글자만 잘리기 때문이다.
 * 그래도 모자라면 `VideoPlayer` 가 글자를 10sp 까지 줄여 맞춘다.
 *
 * `[배속]`·`[화면 비율]` 은 누를 때마다 다음 값으로 **순환**한다 — 선택 바(칩)는 두지 않는다
 * (2026-12-15 사용자 확정: 칩을 고르는 것보다 다시 누르는 편이 낫다).
 *
 * 자리 계산은 안드로이드에 기대지 않는다 — JVM 단위 시험(`PlayerBarsTest`)이
 * 높이·겹침·바깥으로 나감·글자 폭을 그대로 검사한다.
 */
class PlayerBars {

    /** 단추 한 줄 높이 (dp) — 44~48dp 사이의 손가락 크기. */
    static final float KEY_DP = 46f;
    /** 단추 사이·줄 사이 (dp). */
    static final float GAP_DP = 4f;
    /** 바 좌우·위아래 여백 (dp) — v1.0.33 에 5 → 4dp (좁은 화면에서 글자 자리를 조금 더). */
    static final float PAD_DP = 4f;
    /** 위 바(제목·닫기) 높이 (dp). */
    static final float TOP_DP = 34f;

    // v1.1.0 — 실제로 쓰는 값은 **두뇌(brain)** 가 화면 크기·영상 비율로 정해 준다.
    // 값이 없으면 위 기본값 그대로라, 라이브러리를 못 읽어도 화면은 예전과 똑같다.
    private static float keyDp = KEY_DP;
    private static float gapDp = GAP_DP;
    private static float padDp = PAD_DP;
    private static float topDp = TOP_DP;

    /** 두뇌가 정한 여백·단추 크기를 적용한다(이상한 값은 기본값으로 되돌린다). */
    static void applyMetrics(float key, float gap, float pad, float top) {
        keyDp = sane(key, KEY_DP, 36f, 56f);
        gapDp = sane(gap, GAP_DP, 2f, 10f);
        padDp = sane(pad, PAD_DP, 2f, 10f);
        topDp = sane(top, TOP_DP, 24f, 44f);
    }

    private static float sane(float v, float def, float lo, float hi) {
        if (Float.isNaN(v) || v < lo || v > hi) return def;
        return v;
    }

    static float keyDp() {
        return keyDp;
    }

    static float gapDp() {
        return gapDp;
    }

    static float padDp() {
        return padDp;
    }

    static float topDp() {
        return topDp;
    }
    /** 시간 글자 한 줄 (dp). */
    static final float TIME_DP = 13f;
    /** 시크바 손가락 자리 높이 (dp) — 그려지는 막대는 이 안 가운데에 얇게. */
    static final float SEEK_DP = 16f;
    /** 칩·단추 글자 폭에 더해 주는 여백(em) — 테두리 안쪽 여백과 숨통. */
    static final float KEEP_EM = 0.65f;
    /**
     * 칸 하나의 최소 폭 비율(em) — `잠금`·`종료` 같은 두 글자 단추도 이만큼은 넓게 잡아
     * 접은 화면에서도 글자가 뭉개지지 않게 한다(v1.0.33). 넓은 화면에서는 글자 비례가 더 커
     * 이 바닥값에 걸리지 않는다.
     */
    static final float MIN_EM = 3.9f;

    // ── 1줄 (좌우 대칭) — 뒤로 · 이전 · 재생 · 위치 · 다음 · 앞으로
    static final int BACK10 = 0;
    static final int PREV = 1;
    static final int PLAY = 2;
    /** v1.0.33 — `16 / 1965` 를 보여 주는 **읽기 전용** 칸(누르는 단추 아님). */
    static final int POS = 3;
    static final int NEXT = 4;
    static final int FWD10 = 5;
    static final int ROW1_COUNT = 6;

    // ── 2줄 — 모양 · 잠금 · 환경
    static final int SPEED = 6;
    static final int RATIO = 7;
    /** v1.0.33 — `[회전 0°]` → `[화면 회전]`. */
    static final int ROT = 8;
    static final int LOCK = 9;
    static final int VOL = 10;
    static final int BRIGHT = 11;
    /** v1.0.29 — 맨 끝 **[종료]** (사진 뷰어처럼 눈에 띄는 큰 단추). */
    static final int CLOSE = 12;
    /** 단추 12개 + 위치 칸 1개 = 자리 13개. */
    static final int COUNT = 13;
    static final int ROW2_COUNT = 7;

    /** 1줄 기본 글자 — 자리만 잴 때(시험·미리보기) 쓴다. */
    static final String[] ROW1_LABELS = {
            "-10초", "\u25C0 이전", "\u25B6 재생", "16 / 1965", "다음 \u25B6", "+10초"};

    /** 2줄 기본 글자 — 자리만 잴 때(시험·미리보기) 쓴다. */
    static final String[] ROW2_LABELS = {
            "배속 1.0x", "화면 비율", "화면 회전", "잠금", "소리 6/15", "밝기 50%", "종료"};

    private PlayerBars() {
    }

    /** 위 바 높이 (px). */
    static float topHeight(float dp) {
        return topDp * dp;
    }

    /**
     * 아래 바 전체 높이 (px) — 시간·시크바·단추 2줄.
     * v1.0.33 부터 줄 수는 폭과 상관없이 **언제나 두 줄**이다(뜻으로 나눴으므로).
     */
    static float bottomHeight(float width, float dp) {
        return (padDp * 2f + TIME_DP + SEEK_DP + gapDp) * dp
                + keyDp * dp + gapDp * dp + keyDp * dp;
    }

    /** 시크바 손가락 자리 `{x, y, w, h}` — 아래 바 맨 위(시간 줄 아래). */
    static float[] seek(float left, float barTop, float width, float dp) {
        float pad = padDp * dp;
        float y = barTop + (padDp + TIME_DP) * dp;
        return new float[]{left + pad, y, Math.max(0f, width - pad * 2f), SEEK_DP * dp};
    }

    /** 1줄이 시작하는 y — 시크바 자리 아래. */
    static float keysTop(float barTop, float dp) {
        return barTop + (padDp + TIME_DP + SEEK_DP + gapDp) * dp;
    }

    /** 2줄이 시작하는 y — 1줄 아래. */
    static float row2Top(float keysTop, float dp) {
        return keysTop + (keyDp + gapDp) * dp;
    }

    /** 단추 13칸 자리 — 기본 글자({@link #ROW1_LABELS}·{@link #ROW2_LABELS}) 기준. */
    static float[][] keys(float left, float width, float keysTop, float dp) {
        return keys(left, width, keysTop, dp, ROW1_LABELS, ROW2_LABELS);
    }

    /**
     * 단추 13칸 자리 — `{x, y, w, h}` 씩. 0~5 가 1줄, 6~12 가 2줄이다.
     *
     * `row1Labels`·`row2Labels` 는 지금 그릴 글자 여섯·일곱 개다(`⏸ 일시정지`·`소리 12/15` 처럼
     * 상태에 따라 길이가 바뀐다). 줄마다 **남는 폭을 글자 길이에 비례**해 나눠 준다.
     */
    static float[][] keys(float left, float width, float keysTop, float dp,
                          String[] row1Labels, String[] row2Labels) {
        float[][] out = new float[COUNT][4];
        place(left, width, keysTop, dp, row1Weights(row1Labels), out, 0);
        place(left, width, row2Top(keysTop, dp), dp, row2Weights(row2Labels), out, ROW1_COUNT);
        return out;
    }

    /** 한 줄을 글자 비례 폭으로 나눠 `out` 에 채운다. */
    private static void place(float left, float width, float y, float dp,
                              float[] weights, float[][] out, int at) {
        int n = weights.length;
        float pad = padDp * dp;
        float gap = gapDp * dp;
        float rowH = keyDp * dp;
        float avail = Math.max(0f, width - pad * 2f);
        float inner = Math.max(0f, avail - gap * (n - 1));
        float x = left + pad;
        for (int i = 0; i < n; i++) {
            float w = inner * weights[i];
            out[at + i] = new float[]{x, y, w, rowH};
            x += w + gap;
        }
    }

    /**
     * 1줄 폭 비율 — 글자 폭(em) + {@link #KEEP_EM} 에 비례한다(합 1.0).
     * `⏸ 일시정지`(5.1em)·`16 / 1965`(5.2em) 는 넓게, `-10초`(2.8em) 는 좁게.
     */
    static float[] row1Weights(String[] labels) {
        return weights(labels, ROW1_LABELS, ROW1_COUNT);
    }

    /** 2줄 폭 비율 — 1줄과 같은 규칙(글자 폭 + {@link #KEEP_EM}). */
    static float[] row2Weights(String[] labels) {
        return weights(labels, ROW2_LABELS, ROW2_COUNT);
    }

    private static float[] weights(String[] labels, String[] defaults, int n) {
        float[] need = new float[n];
        float sum = 0f;
        for (int i = 0; i < n; i++) {
            String s = (labels != null && i < labels.length && labels[i] != null)
                    ? labels[i] : defaults[i];
            need[i] = Math.max(MIN_EM, emWidth(s) + KEEP_EM);
            sum += need[i];
        }
        float[] out = new float[n];
        if (sum <= 0f) {
            for (int i = 0; i < n; i++) out[i] = 1f / n;
            return out;
        }
        for (int i = 0; i < n; i++) out[i] = need[i] / sum;
        return out;
    }

    /** 글자 폭을 모노스페이스 칸(em)으로 센 값 — 한글 1 · 숫자·영문 0.6 · 빈칸 0.5. */
    static float emWidth(String s) {
        if (s == null) return 0f;
        float w = 0f;
        for (int i = 0; i < s.length(); i++) w += charEm(s.charAt(i));
        return w;
    }

    /** 한 글자의 폭(em) — 한글·한자·전각은 1, 그 밖(숫자·영문·`°`·`·`·`◀`)은 0.6. */
    static float charEm(char ch) {
        if (ch == ' ') return 0.5f;
        boolean wide = (ch >= 0xAC00 && ch <= 0xD7A3)      // 한글 음절
                || (ch >= 0x3131 && ch <= 0x318E)           // 한글 자모
                || (ch >= 0x4E00 && ch <= 0x9FFF)           // 한자
                || (ch >= 0xFF01 && ch <= 0xFF60);          // 전각 기호
        return wide ? 1f : 0.6f;
    }
}
