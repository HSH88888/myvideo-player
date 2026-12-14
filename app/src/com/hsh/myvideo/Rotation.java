package com.hsh.myvideo;

/**
 * 화면 회전 계산 (MDIR v1.0.33 의 `PhotoFit` 에서 동영상에 필요한 부분만 옮김).
 *
 *  · 회전: 0° → 90° → 180° → 270° → 0° (다음 편을 열면 0° 로 돌아간다)
 *  · 90°·270° 에서는 영상의 가로·세로가 뒤바뀐 것으로 보고 화면에 맞춘다
 *
 * 안드로이드에 기대지 않아 JVM 단위 시험(`PlayerStateTest`·`VideoFitTest`)이 그대로 검사한다.
 */
final class Rotation {

    /** 회전 한 번에 더하는 각도. */
    static final int STEP_DEG = 90;

    private Rotation() {
    }

    /** 0·90·180·270 으로 맞춘 각도. */
    static int norm(int deg) {
        int d = deg % 360;
        if (d < 0) d += 360;
        return (d / STEP_DEG) * STEP_DEG;
    }

    /** [화면 회전] 을 한 번 눌렀을 때의 각도. */
    static int next(int deg) {
        return norm(norm(deg) + STEP_DEG);
    }

    /** 90°·270° — 영상의 가로·세로가 뒤바뀌는 각도인가. */
    static boolean sideways(int deg) {
        return norm(deg) % 180 == STEP_DEG;
    }

    /** 버튼·안내에 그릴 글자 — `회전 0°`. */
    static String label(int deg) {
        return "회전 " + norm(deg) + "\u00B0";
    }
}
