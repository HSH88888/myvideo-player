package com.hsh.myvideo;

/**
 * PlayerBars 단위 시험 — 동영상 플레이어 아래 제어 바 (v1.0.10 → v1.0.33).
 *
 * 사용자 요청 두 갈래를 이 시험이 지킨다.
 *   1) v1.0.10 — "하단 버튼들이 너무 작아 손으로 누를 수 없다" → 단추 높이 44~48dp, 겹침 없음.
 *   2) v1.0.33 — "사진 뷰어(PhotoBars)처럼 1줄은 대칭 + 총 영상 번호/개수, 2줄은 나머지.
 *      좁은 화면(374dp)에서도 숫자와 글자가 겹치거나 잘리지 않게."
 *      → 1줄 여섯 칸의 **순서**(뒤로·이전·재생·위치·다음·앞으로)와 2줄 일곱 칸의 순서,
 *        위치 칸이 가장 넓고 `16 / 1965` 가 들어가는지, 배속·비율 선택 바(칩) 자리까지 본다.
 */
public class PlayerBarsTest {

    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            System.out.println("  FAIL " + name + "  " + detail);
        }
    }

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 0.01f;
    }

    static boolean overlap(float[] a, float[] b) {
        float ax2 = a[0] + a[2], ay2 = a[1] + a[3];
        float bx2 = b[0] + b[2], by2 = b[1] + b[3];
        return a[0] < bx2 - 0.01f && b[0] < ax2 - 0.01f
                && a[1] < by2 - 0.01f && b[1] < ay2 - 0.01f;
    }

    /** 글자 폭(dp) — 모노스페이스 한 칸 = 1em = 글자 크기(dp). */
    static float textDp(String s, float sp) {
        return PlayerBars.emWidth(s) * sp;
    }

    /**
     * 한 폭(px)에서 1줄·2줄 자리를 재고 겹침·바깥·글자 잘림을 본다.
     * 돌려주는 값은 `{화면 폭 dp, 가장 좁은 칸 dp, 위치 칸 dp, 칸 배열}`.
     */
    /** 앱(`VideoPlayer.row1Labels()`·`row2Labels()`)이 자리를 잴 때 쓰는 글자 — 늘 가장 긴 상태. */
    static final String[] L1 = {"-10초", "\u25C0 이전", "\u23F8 일시정지", "16 / 1965",
            "다음 \u25B6", "+10초"};
    static final String[] L2 = {"배속 1.25x", "비율 채움", "화면 회전", "잠금", "소리 15/15",
            "밝기 100%", "종료"};

    static Object[] audit(String name, float wDp, float hDp, boolean strict) {
        return audit(name, wDp, hDp, strict, true);
    }

    static Object[] audit(String name, float wDp, float hDp, boolean strict, boolean fitCheck) {
        float dp = 2.75f;                        // 폴드8 접은 화면 밀도
        float w = wDp * dp;
        float h = hDp * dp;
        float bh = PlayerBars.bottomHeight(w, dp);
        float keysTop = h - bh + PlayerBars.keysTop(0f, dp);
        float[][] k = PlayerBars.keys(0f, w, keysTop, dp, L1, L2);

        boolean inside = true;
        boolean tall = true;
        float minW = 9999f;
        for (float[] r : k) {
            if (r[0] < -0.01f || r[0] + r[2] > w + 0.01f) inside = false;
            if (r[1] < keysTop - 0.01f || r[1] + r[3] > h + 0.01f) inside = false;
            if (r[3] < 44f * dp) tall = false;
            minW = Math.min(minW, r[2] / dp);
        }
        boolean anyOverlap = false;
        for (int i = 0; i < k.length; i++) {
            for (int j = i + 1; j < k.length; j++) {
                if (overlap(k[i], k[j])) anyOverlap = true;
            }
        }
        check(name + " — 자리 13개(단추 12 + 위치 1)", k.length == PlayerBars.COUNT && k.length == 13,
                "" + k.length);
        check(name + " — 모두 44dp 이상", tall, "");
        check(name + " — 모두 화면 안", inside, "");
        check(name + " — 어느 두 칸도 겹치지 않는다", !anyOverlap, "");
        check(name + " — 1줄과 2줄이 위아래로 나뉜다",
                near(k[PlayerBars.BACK10][1], k[PlayerBars.PREV][1])
                        && near(k[PlayerBars.FWD10][1], k[PlayerBars.PLAY][1])
                        && k[PlayerBars.SPEED][1] > k[PlayerBars.BACK10][1] + 40f * dp,
                k[PlayerBars.BACK10][1] + " → " + k[PlayerBars.SPEED][1]);

        // 1줄 순서 — 뒤로 · 이전 · 재생 · 위치 · 다음 · 앞으로 (왼 → 오)
        String[] row1 = {"뒤로", "이전", "재생", "위치", "다음", "앞으로"};
        int[] order = {PlayerBars.BACK10, PlayerBars.PREV, PlayerBars.PLAY, PlayerBars.POS,
                PlayerBars.NEXT, PlayerBars.FWD10};
        boolean asc = true;
        for (int i = 1; i < order.length; i++) {
            if (k[order[i]][0] <= k[order[i - 1]][0] + 0.01f) asc = false;
        }
        check(name + " — 1줄 순서 " + String.join("·", row1), asc, "");

        // 2줄 순서 — 배속 · 비율 · 화면 회전 · 잠금 · 소리 · 밝기 · 종료
        int[] order2 = {PlayerBars.SPEED, PlayerBars.RATIO, PlayerBars.ROT, PlayerBars.LOCK,
                PlayerBars.VOL, PlayerBars.BRIGHT, PlayerBars.CLOSE};
        boolean asc2 = true;
        for (int i = 1; i < order2.length; i++) {
            if (k[order2[i]][0] <= k[order2[i - 1]][0] + 0.01f) asc2 = false;
        }
        check(name + " — 2줄 순서 배속·비율·화면회전·잠금·소리·밝기·종료", asc2, "");
        check(name + " — [잠금] 은 1줄이 아니라 2줄", k[PlayerBars.LOCK][1] > k[PlayerBars.PLAY][1],
                "");
        check(name + " — [종료] 는 맨 끝", PlayerBars.CLOSE == PlayerBars.COUNT - 1, "");

        // 위치 칸 — 1줄에서 가장 넓고 `16 / 1965` 가 들어간다
        boolean widest = true;
        for (int i = 0; i < PlayerBars.ROW1_COUNT; i++) {
            if (k[i][2] > k[PlayerBars.POS][2] + 0.01f) widest = false;
        }
        float posW = k[PlayerBars.POS][2] / dp;
        if (strict) {
            check(name + " — 위치 칸이 1줄에서 가장 넓다", widest, "");
            check(name + " — 위치 칸 폭 " + Math.round(posW) + "dp", posW >= 60f, "" + posW);
            check(name + " — `16 / 1965`(≈" + Math.round(textDp("16 / 1965", 12.5f))
                            + "dp)가 위치 칸(" + Math.round(posW) + "dp)에 들어간다",
                    textDp("16 / 1965", 12.5f) + 6f <= posW, posW + "dp");
        }

        // 글자 — 그리는 쪽은 12.5sp 부터 9sp 까지 줄여 맞춘다(drawLabel).
        //  · 가장 긴 상태(⏸ 일시정지 · 소리 15/15 · 밝기 100%)도 9sp 면 `…` 없이 들어가야 한다.
        //  · 펼친 화면(673dp)에서는 그 긴 글자도 12.5sp 그대로 들어간다.
        String[] labels1 = L1;
        String[] labels2 = L2;
        String worst = "";
        boolean fits9 = true;
        boolean fitsFull = true;
        for (int i = 0; i < labels1.length; i++) {
            float cell = k[i][2] / dp;
            if (textDp(labels1[i], 9f) + 6f > cell + 0.01f) {
                fits9 = false;
                worst = labels1[i] + " " + Math.round(textDp(labels1[i], 9f) + 6f) + "dp > "
                        + Math.round(cell) + "dp";
            }
            if (textDp(labels1[i], 12.5f) + 6f > cell + 0.01f) fitsFull = false;
        }
        for (int i = 0; i < labels2.length; i++) {
            float cell = k[PlayerBars.SPEED + i][2] / dp;
            if (textDp(labels2[i], 9f) + 6f > cell + 0.01f) {
                fits9 = false;
                worst = labels2[i] + " " + Math.round(textDp(labels2[i], 9f) + 6f) + "dp > "
                        + Math.round(cell) + "dp";
            }
            if (textDp(labels2[i], 12.5f) + 6f > cell + 0.01f) fitsFull = false;
        }
        if (fitCheck) {
            check(name + " — 9sp 면 모든 글자가 `…` 없이 들어간다", fits9, worst);
            if (wDp >= 600f) check(name + " — 펼친 화면에서는 12.5sp 그대로", fitsFull, "");
        }

        return new Object[]{wDp, minW, posW, k};
    }

    public static void main(String[] args) {
        System.out.println("[단추 높이 — 44~48dp]");
        check("단추 높이 46dp", near(PlayerBars.KEY_DP, 46f), "" + PlayerBars.KEY_DP);
        check("44dp 이상", PlayerBars.KEY_DP >= 44f, "");
        check("48dp 이하", PlayerBars.KEY_DP <= 48f, "");

        System.out.println("[1줄 6칸 · 2줄 7칸 — 폭이 달라도 그대로]");
        check("1줄 여섯 칸", PlayerBars.ROW1_COUNT == 6, "" + PlayerBars.ROW1_COUNT);
        check("2줄 일곱 칸", PlayerBars.ROW2_COUNT == 7, "" + PlayerBars.ROW2_COUNT);
        check("1줄 기본 글자", PlayerBars.ROW1_LABELS.length == 6
                && "16 / 1965".equals(PlayerBars.ROW1_LABELS[PlayerBars.POS])
                && "-10초".equals(PlayerBars.ROW1_LABELS[PlayerBars.BACK10])
                && "+10초".equals(PlayerBars.ROW1_LABELS[PlayerBars.FWD10]), "");
        check("2줄 기본 글자 — [화면 회전]", PlayerBars.ROW2_LABELS.length == 7
                && "화면 회전".equals(PlayerBars.ROW2_LABELS[PlayerBars.ROT - PlayerBars.SPEED])
                && "잠금".equals(PlayerBars.ROW2_LABELS[PlayerBars.LOCK - PlayerBars.SPEED])
                && "종료".equals(PlayerBars.ROW2_LABELS[PlayerBars.CLOSE - PlayerBars.SPEED]), "");

        System.out.println("[글자 비례 폭 — 긴 글자가 넓다]");
        float[] w1 = PlayerBars.row1Weights(PlayerBars.ROW1_LABELS);
        float s = 0f;
        for (float x : w1) s += x;
        check("1줄 비율 합 1.0", near(s, 1f), "" + s);
        check("`16 / 1965` 가 `-10초` 보다 넓은 비율",
                w1[PlayerBars.POS] > w1[PlayerBars.BACK10], "");
        check("`⏸ 일시정지` 로 재면 [재생] 이 더 넓어진다",
                PlayerBars.row1Weights(new String[]{"-10초", "◀ 이전", "⏸ 일시정지", "16 / 1965",
                        "다음 ▶", "+10초"})[PlayerBars.PLAY] > w1[PlayerBars.PLAY], "");
        float[] w2 = PlayerBars.row2Weights(PlayerBars.ROW2_LABELS);
        s = 0f;
        for (float x : w2) s += x;
        check("2줄 비율 합 1.0", near(s, 1f), "" + s);

        System.out.println("[아래 바 높이]");
        check("두 줄 고정 — 374dp 와 673dp 높이 같다",
                near(PlayerBars.bottomHeight(374f, 1f), PlayerBars.bottomHeight(673f, 1f)), "");
        float bh = PlayerBars.bottomHeight(374f, 1f);
        check("137dp (여백 4·4 + 시간 13 + 시크바 16 + 4 + 46 + 4 + 46)",
                near(bh, (4 + 4 + 13 + 16 + 4) + 46 + 4 + 46), "" + bh);
        check("620dp 화면의 1/3 미만", bh < 620f / 3f, "" + bh);
        check("320dp 가로 화면의 절반 미만", bh < 160f, "" + bh);

        System.out.println("[시크바 자리]");
        float[] sk = PlayerBars.seek(0f, 620f - bh, 374f, 1f);
        check("시크바 손가락 자리 16dp", near(sk[3], 16f), "" + sk[3]);
        check("시크바 폭이 화면 폭 − 여백", near(sk[2], 374f - 8f), "" + sk[2]);
        check("단추 줄이 시크바 아래", PlayerBars.keysTop(620f - bh, 1f) >= sk[1] + sk[3] - 0.01f, "");
        check("2줄은 1줄 아래", near(PlayerBars.row2Top(100f, 1f), 100f + 46f + 4f), "");

        System.out.println("[접은 폴드 374dp]");
        audit("374dp", 374f, 620f, false);
        System.out.println("[S25 411dp]");
        audit("411dp", 411f, 700f, false);
        System.out.println("[펼친 폴드 673dp]");
        audit("673dp", 673f, 780f, true);

        System.out.println("[S24 360dp]");
        audit("360dp", 360f, 640f, false);
        System.out.println("[가장 좁은 화면 320dp — 겹치지만 않게]");
        Object[] narrow = audit("320dp", 320f, 560f, false, false);
        check("320dp 가장 좁은 칸 26dp 이상", (Float) narrow[1] >= 26f, "" + narrow[1]);

        System.out.println();
        System.out.println("PlayerBars: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
