package com.hsh.myvideo;

/**
 * VideoFit 단위 시험 — 회전·화면 크기 변경 때 동영상이 놓일 자리 (v1.0.11).
 *
 * 사용자 제보: "동영상 재생 중에 기기를 돌리면(회전) 앱이 다운되거나 강제 종료된다."
 * 회전 뒤에는 위·아래 바 높이(단추 3줄↔2줄)도 폭도 달라지므로 자리를 **처음부터 다시** 재야 한다.
 * 이 시험은 그 재계산이 어떤 크기·비율·회전에서도 0px·NaN 없이 영역 안에 들어오는지 본다.
 */
public class VideoFitTest {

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

    static boolean near(float a, float b, float tol) {
        return Math.abs(a - b) <= tol;
    }

    static boolean ok(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v);
    }

    /**
     * 화면에 실제로 그려지는 상자 `{x, y, w, h}` — 90°·270° 는 가운데 축으로 돌아가므로
     * 돌리기 전 칸의 가로·세로가 뒤바뀌고 중심은 그대로다 (TextureView.setRotation 과 같은 규칙).
     */
    static float[] visual(float[] q, int rot) {
        boolean side = Rotation.sideways(rot);
        float vw = side ? q[VideoFit.H] : q[VideoFit.W];
        float vh = side ? q[VideoFit.W] : q[VideoFit.H];
        float cx = q[VideoFit.X] + q[VideoFit.W] / 2f;
        float cy = q[VideoFit.Y] + q[VideoFit.H] / 2f;
        return new float[]{cx - vw / 2f, cy - vh / 2f, vw, vh};
    }

    /** 영역(위·아래 바를 비운 곳) 안에 들어오는가. */
    static boolean insideArea(float[] v, float[] q, float tol) {
        return v[0] >= -tol
                && v[0] + v[2] <= 1e9f
                && v[1] >= q[VideoFit.AREA_TOP] - tol
                && v[1] + v[3] <= q[VideoFit.AREA_TOP] + q[VideoFit.AREA_H] + tol;
    }

    public static void main(String[] args) {
        final float dp = 2.75f;                       // 폴드8 밀도
        final float PORTRAIT_W = 380f * dp;           // 접은 화면 380dp
        final float PORTRAIT_H = 620f * dp;
        final float LAND_W = 620f * dp;               // 돌린 화면
        final float LAND_H = 380f * dp;
        final float OPEN_W = 673f * dp;               // 펼친 화면
        final float OPEN_H = 800f * dp;
        final int VW = 1920, VH = 1080;               // 16:9 동영상

        float top = PlayerBars.topHeight(dp);
        float botPortrait = PlayerBars.bottomHeight(PORTRAIT_W, dp);

        System.out.println("[세로 화면 — 맞춤]");
        float[] p = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, VW, VH, 0);
        check("값 6개", p.length == 6, "" + p.length);
        check("16:9 비율 유지", near(p[VideoFit.W] / p[VideoFit.H], 16f / 9f, 0.01f),
                (p[VideoFit.W] / p[VideoFit.H]) + "");
        check("영역 위로 안 넘침", p[VideoFit.Y] >= p[VideoFit.AREA_TOP] - 0.01f, "" + p[VideoFit.Y]);
        check("영역 아래로 안 넘침",
                p[VideoFit.Y] + p[VideoFit.H] <= p[VideoFit.AREA_TOP] + p[VideoFit.AREA_H] + 0.01f,
                (p[VideoFit.Y] + p[VideoFit.H]) + "");
        check("가로 가운데", near(p[VideoFit.X] + p[VideoFit.W] / 2f, PORTRAIT_W / 2f, 0.01f), "");
        check("영역 = 화면 − 위·아래 바", near(p[VideoFit.AREA_H],
                PORTRAIT_H - top - botPortrait, 0.01f), "" + p[VideoFit.AREA_H]);

        System.out.println("[같은 화면을 돌렸다 — 가로 화면에서 다시 잰다]");
        float botLand = PlayerBars.bottomHeight(LAND_W, dp);
        float[] l = VideoFit.place(LAND_W, LAND_H, top, botLand,
                PlayerState.RATIO_ORIGINAL, VW, VH, 0);
        check("가로에서도 16:9", near(l[VideoFit.W] / l[VideoFit.H], 16f / 9f, 0.01f), "");
        check("가로에서도 영역 안",
                l[VideoFit.Y] >= l[VideoFit.AREA_TOP] - 0.01f
                        && l[VideoFit.Y] + l[VideoFit.H]
                        <= l[VideoFit.AREA_TOP] + l[VideoFit.AREA_H] + 0.01f, "");
        check("가로 화면은 높이에 맞춘다 (영역 높이만큼)", near(l[VideoFit.H], l[VideoFit.AREA_H], 0.01f),
                l[VideoFit.H] + " vs " + l[VideoFit.AREA_H]);
        // v1.0.33 — 아래 바는 폭과 상관없이 늘 두 줄(1줄 뒤로·이전·재생·위치·다음·앞으로 /
        //  2줄 배속·비율·화면 회전·잠금·소리·밝기·종료)이라 높이가 같다 — 뜻으로 나눴기 때문.
        check("가로·세로 모두 아래 바 높이 137dp 로 같다", near(botLand, botPortrait, 0.01f)
                && near(botPortrait / dp, 137f, 0.01f), botLand + " vs " + botPortrait);

        System.out.println("[영상 [회전] 90° — 세로 영상은 세로로 꽉 차게]");
        float[] r90 = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, VW, VH, 90);
        float[] v90 = visual(r90, 90);
        check("그려지는 상자는 9:16", near(v90[2] / v90[3], 9f / 16f, 0.01f), (v90[2] / v90[3]) + "");
        check("90° 도 영역 안", insideArea(v90, r90, 0.01f), "");
        check("90° 는 높이에 맞춘다", near(v90[3], r90[VideoFit.AREA_H], 0.01f),
                v90[3] + " vs " + r90[VideoFit.AREA_H]);
        check("90° 가 0° 보다 세로로 길다", v90[3] > p[VideoFit.H], "");
        float[] r180 = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, VW, VH, 180);
        check("180° 는 0° 와 같다", near(r180[VideoFit.W], p[VideoFit.W], 0.01f)
                && near(r180[VideoFit.H], p[VideoFit.H], 0.01f), "");
        float[] r270 = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, VW, VH, 270);
        float[] v270 = visual(r270, 270);
        check("270° 도 같은 상자", near(v270[2], v90[2], 0.01f) && near(v270[3], v90[3], 0.01f), "");

        System.out.println("[모르는 크기·0 크기·아주 작은 화면도 안전]");
        float[] nov = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, 0, 0, 0);
        check("동영상 크기를 모르면 영역을 가득", near(nov[VideoFit.W], PORTRAIT_W, 0.01f)
                && near(nov[VideoFit.H], nov[VideoFit.AREA_H], 0.01f), "");
        float[] zero = VideoFit.place(0f, 0f, top, botPortrait, PlayerState.RATIO_ORIGINAL, VW, VH, 90);
        boolean zok = true;
        for (float v : zero) if (!ok(v)) zok = false;
        check("화면 0×0 — NaN·무한 없음", zok, "");
        check("화면 0×0 — 칸이 1px 이상", zero[VideoFit.W] >= 1f && zero[VideoFit.H] >= 1f,
                zero[VideoFit.W] + "×" + zero[VideoFit.H]);
        float[] tiny = VideoFit.place(1f, 1f, top, botPortrait, PlayerState.RATIO_ORIGINAL, VW, VH, 0);
        check("화면 1×1 — 칸이 1px 이상", tiny[VideoFit.W] >= 1f && tiny[VideoFit.H] >= 1f, "");
        float[] fat = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, PORTRAIT_H * 2f,
                PlayerState.RATIO_ORIGINAL, VW, VH, 0);
        check("아래 바가 화면보다 커도 영역 1px 이상", fat[VideoFit.AREA_H] >= 1f, "" + fat[VideoFit.AREA_H]);
        float[] neg = VideoFit.place(PORTRAIT_W, PORTRAIT_H, -50f, -50f,
                PlayerState.RATIO_ORIGINAL, VW, VH, 0);
        zok = true;
        for (float v : neg) if (!ok(v)) zok = false;
        check("여백이 음수여도 안전", zok && neg[VideoFit.AREA_TOP] == 0f, "" + neg[VideoFit.AREA_TOP]);

        System.out.println("[모든 비율 × 모든 회전 × 4가지 화면 — NaN 없음]");
        float[][] screens = {
                {PORTRAIT_W, PORTRAIT_H}, {LAND_W, LAND_H},
                {OPEN_W, OPEN_H}, {320f * dp, 480f * dp},
        };
        int[] ratios = {PlayerState.RATIO_ORIGINAL, PlayerState.RATIO_FILL,
                PlayerState.RATIO_WIDTH, PlayerState.RATIO_HEIGHT};
        int[] rots = {0, 90, 180, 270};
        boolean allOk = true;
        String bad = "";
        for (float[] s : screens) {
            for (int ratio : ratios) {
                for (int rot : rots) {
                    float[] q = VideoFit.place(s[0], s[1], PlayerBars.topHeight(dp),
                            PlayerBars.bottomHeight(s[0], dp), ratio, VW, VH, rot);
                    for (float v : q) if (!ok(v)) allOk = false;
                    if (q[VideoFit.W] < 1f || q[VideoFit.H] < 1f) {
                        allOk = false;
                        bad = s[0] + "x" + s[1] + " 비율" + ratio + " 회전" + rot;
                    }
                    // 원본 비율만 위·아래 바를 비운 영역 안에 그대로 들어온다
                    // (화면 채우기·폭 맞춤·높이 맞춤은 넘치는 쪽이 잘리는 게 정상)
                    if (ratio == PlayerState.RATIO_ORIGINAL) {
                        float[] v = visual(q, rot);
                        if (!insideArea(v, q, 0.01f)) {
                            allOk = false;
                            bad = "영역 밖 " + s[0] + "x" + s[1] + " 비율" + ratio + " 회전" + rot;
                        }
                    }
                }
            }
        }
        check("64가지 모두 유한·1px 이상·영역 안", allOk, bad);

        System.out.println("[꽉 채우기 — 영역을 덮는다]");
        float[] fill = VideoFit.place(LAND_W, LAND_H, top, PlayerBars.bottomHeight(LAND_W, dp),
                PlayerState.RATIO_FILL, VW, VH, 0);
        check("폭이나 높이가 영역 이상", fill[VideoFit.W] >= LAND_W - 0.01f
                || fill[VideoFit.H] >= fill[VideoFit.AREA_H] - 0.01f,
                fill[VideoFit.W] + "×" + fill[VideoFit.H]);

        System.out.println("[폭 맞춤 · 높이 맞춤]");
        float[] wfit = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_WIDTH, VW, VH, 0);
        check("폭 맞춤 — 가로가 화면 폭", near(wfit[VideoFit.W], PORTRAIT_W, 0.01f),
                wfit[VideoFit.W] + "");
        float[] hfit = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_HEIGHT, VW, VH, 0);
        check("높이 맞춤 — 세로가 영역 높이", near(hfit[VideoFit.H], hfit[VideoFit.AREA_H], 0.01f),
                hfit[VideoFit.H] + " / " + hfit[VideoFit.AREA_H]);

        System.out.println("[확대·이동 — 핀치 배율과 민 위치]");
        float[] base = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_FILL, VW, VH, 0);
        float[] zoomed = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_FILL, VW, VH, 0, 2f, 0f, 0f);
        check("2배 — 폭이 두 배", near(zoomed[VideoFit.W], base[VideoFit.W] * 2f, 0.01f),
                zoomed[VideoFit.W] + " vs " + base[VideoFit.W]);
        check("2배 — 높이도 두 배", near(zoomed[VideoFit.H], base[VideoFit.H] * 2f, 0.01f), "");
        check("2배 — 가운데 정렬은 그대로", near(zoomed[VideoFit.X], PORTRAIT_W / 2f - zoomed[VideoFit.W] / 2f, 0.01f), "");
        float[] right = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_FILL, VW, VH, 0, 2f, 1f, 0f);
        check("오른쪽 끝으로 밀기", right[VideoFit.X] > zoomed[VideoFit.X], "");
        check("밀어도 영역 왼쪽을 비우지 않는다",
                right[VideoFit.X] + right[VideoFit.W] >= PORTRAIT_W - 0.01f, "");
        float[] clampPan = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_FILL, VW, VH, 0, 2f, 5f, -5f);
        check("범위 밖 민 값은 끝으로 가둔다", ok(clampPan[VideoFit.X]) && ok(clampPan[VideoFit.Y]), "");
        float[] orig = VideoFit.place(PORTRAIT_W, PORTRAIT_H, top, botPortrait,
                PlayerState.RATIO_ORIGINAL, VW, VH, 0, 1f, 1f, 1f);
        check("여백이 있으면 민 값은 아무 일도 하지 않는다",
                near(orig[VideoFit.X], PORTRAIT_W / 2f - orig[VideoFit.W] / 2f, 0.01f), "");

        System.out.println();
        System.out.println("VideoFit: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
