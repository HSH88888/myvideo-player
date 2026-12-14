package com.hsh.myvideo;

/**
 * PlayerGesture 단위 시험 — 화면 좌/우 절반 위아래 끌기 (v1.0.33).
 *
 * 사용자 확정 사항: "왼쪽 절반 위아래 = 소리, 오른쪽 절반 위아래 = 밝기.
 * 짧은 탭과 구분되게 터치 슬롭·세로 우세일 때만 끌기로 본다."
 */
public class PlayerGestureTest {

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
        return Math.abs(a - b) < 0.001f;
    }

    public static void main(String[] args) {
        System.out.println("[어느 쪽 절반인가]");
        check("왼쪽 절반 → 소리", PlayerGesture.kind(100f, 1000f) == PlayerGesture.VOLUME, "");
        check("오른쪽 절반 → 밝기", PlayerGesture.kind(900f, 1000f) == PlayerGesture.BRIGHT, "");
        check("가운데(500)는 오른쪽", PlayerGesture.kind(500f, 1000f) == PlayerGesture.BRIGHT, "");
        check("폭 0 이면 없음", PlayerGesture.kind(10f, 0f) == PlayerGesture.NONE, "");

        System.out.println("[탭과 끌기 구분]");
        float slop = 24f;
        check("슬롭 아래는 탭", !PlayerGesture.isDrag(3f, 8f, slop), "");
        check("세로로 슬롭 넘으면 끌기", PlayerGesture.isDrag(3f, 40f, slop), "");
        check("가로 우세면 끌기 아님(좌우 넘김 없음)", !PlayerGesture.isDrag(120f, 40f, slop), "");
        check("정확히 같으면 끌기 아님", !PlayerGesture.isDrag(50f, 50f, slop), "");
        check("위로도 아래로도 같다", PlayerGesture.isDrag(0f, -40f, slop), "");

        System.out.println("[끌어서 맞추기 — 화면 높이의 65% 가 0→100%]");
        float h = 2000f;
        check("위로 65% → 100%", near(PlayerGesture.slide(0f, h * 0.65f, h), 1f), "");
        check("아래로 65% → 0%", near(PlayerGesture.slide(1f, -h * 0.65f, h), 0f), "");
        check("절반에서 위로 절반 → 100%", near(PlayerGesture.slide(0.5f, h * 0.325f, h), 1f), "");
        check("절반에서 위로 10% → 0.5+0.154",
                near(PlayerGesture.slide(0.5f, h * 0.1f, h), 0.5f + 0.1f / 0.65f), "");
        check("0 아래로 못 간다", near(PlayerGesture.slide(0.1f, -h, h), 0f), "");
        check("1 위로 못 간다", near(PlayerGesture.slide(0.9f, h, h), 1f), "");
        check("높이 0 이어도 터지지 않는다", near(PlayerGesture.slide(0.4f, 10f, 0f), 0.4f), "");

        System.out.println("[손을 떼면 그 값 그대로]");
        check("움직이지 않으면 시작값", near(PlayerGesture.slide(0.42f, 0f, h), 0.42f), "");
        check("모든 값은 0~1", PlayerGesture.clamp(-3f) == 0f && PlayerGesture.clamp(7f) == 1f, "");

        System.out.println();
        System.out.println("PlayerGesture: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
