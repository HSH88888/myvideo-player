package com.hsh.myvideo;

/**
 * PlayerState 단위 시험 — 자체 동영상 플레이어의 제어 계산 (v1.0.9).
 *
 * 사용자 요청: 배속 0.5~2.0x, 비율(맞춤·채움·4:3·16:9), 90° 회전, -10초/+10초,
 * 시크바 위치, 같은 폴더 이전/다음, 소리·밝기 한 칸. 이 시험은 그 계산을 그대로 검사한다.
 */
public class PlayerStateTest {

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

    public static void main(String[] args) {
        System.out.println("[배속 — 0.5x → … → 2.0x → 0.5x]");
        PlayerState p = new PlayerState();
        check("처음 1.0x", p.speedLabel().equals("1.0x"), p.speedLabel());
        check("처음 배속 값 1.0", near(p.speed(), 1f), "" + p.speed());
        check("1.0x → 1.25x", p.nextSpeed().equals("1.25x"), p.speedLabel());
        check("→ 1.5x", p.nextSpeed().equals("1.5x"), p.speedLabel());
        check("→ 2.0x", p.nextSpeed().equals("2.0x"), p.speedLabel());
        check("→ 0.5x (처음으로)", p.nextSpeed().equals("0.5x"), p.speedLabel());
        check("→ 0.75x", p.nextSpeed().equals("0.75x"), p.speedLabel());
        check("→ 1.0x", p.nextSpeed().equals("1.0x"), p.speedLabel());
        p.nextSpeed();
        p.resetSpeed();
        check("처음으로 되돌리기", near(p.speed(), 1f) && "1.0x".equals(p.speedLabel()), p.speedLabel());
        check("배속 여섯 가지", PlayerState.SPEEDS.length == 6
                && PlayerState.SPEED_LABELS[0].equals("0.5x")
                && PlayerState.SPEED_LABELS[5].equals("2.0x"), "");

        System.out.println("[화면 비율 — 원본 → 화면 채우기 → 폭 맞춤 → 높이 맞춤]");
        PlayerState r = new PlayerState();
        check("처음 원본 비율", "원본 비율".equals(r.ratioLabel()), r.ratioLabel());
        StringBuilder seq = new StringBuilder(r.ratioLabel());
        for (int i = 0; i < 3; i++) seq.append(" > ").append(r.nextRatio());
        check("순서", "원본 비율 > 화면 채우기 > 폭 맞춤 > 높이 맞춤".equals(seq.toString()), seq.toString());
        check("한 바퀴", "원본 비율".equals(r.nextRatio()), r.ratioLabel());
        check("되돌리기", r.ratio() == PlayerState.RATIO_ORIGINAL, "" + r.ratio());
        r.nextRatio();
        r.resetRatio();
        check("처음 비율로", r.ratio() == PlayerState.RATIO_ORIGINAL, "" + r.ratio());
        check("단추 이름은 늘 `화면 비율`", "화면 비율".equals(PlayerState.ratioButtonLabel()),
                PlayerState.ratioButtonLabel());

        System.out.println("[회전 — 0 → 90 → 180 → 270 → 0]");
        PlayerState v = new PlayerState();
        check("처음 0°", v.rotation() == 0, "" + v.rotation());
        check("90", v.nextRotation() == 90, "" + v.rotation());
        check("180", v.nextRotation() == 180, "" + v.rotation());
        check("270", v.nextRotation() == 270, "" + v.rotation());
        check("360 → 0", v.nextRotation() == 0, "" + v.rotation());
        check("글자", "회전 0°".equals(v.rotationLabel()), v.rotationLabel());
        v.resetRotation();
        check("되돌리기", v.rotation() == 0, "");

        System.out.println("[사각형 — 원본 비율]");
        float[] fit = PlayerState.rect(PlayerState.RATIO_ORIGINAL, 1000f, 2000f, 1920, 1080, 0);
        check("가로를 꽉 채운다", near(fit[2], 1000f), "" + fit[2]);
        check("세로는 비율대로", near(fit[3], 562.5f), "" + fit[3]);
        check("가운데 정렬 (x)", near(fit[0], 0f), "" + fit[0]);
        check("가운데 정렬 (y)", near(fit[1], (2000f - 562.5f) / 2f), "" + fit[1]);

        System.out.println("[사각형 — 채움]");
        float[] fill = PlayerState.rect(PlayerState.RATIO_FILL, 1000f, 2000f, 1920, 1080, 0);
        check("세로를 꽉 채운다", near(fill[3], 2000f), "" + fill[3]);
        check("가로는 넘친다(잘림)", fill[2] > 1000f, "" + fill[2]);
        check("넘친 만큼 x 가 음수", fill[0] < 0f, "" + fill[0]);

        System.out.println("[사각형 — 폭 맞춤 · 높이 맞춤]");
        float[] rw = PlayerState.rect(PlayerState.RATIO_WIDTH, 1000f, 2000f, 1920, 1080, 0);
        check("폭 맞춤 — 가로가 화면 폭", near(rw[2], 1000f), "" + rw[2]);
        check("폭 맞춤 — 세로는 비율대로", near(rw[3], 562.5f), "" + rw[3]);
        float[] rh = PlayerState.rect(PlayerState.RATIO_HEIGHT, 1000f, 2000f, 1920, 1080, 0);
        check("높이 맞춤 — 세로가 화면 높이", near(rh[3], 2000f), "" + rh[3]);
        check("높이 맞춤 — 가로는 넘친다", rh[2] > 1000f, "" + rh[2]);
        check("높이 맞춤 — 넘친 만큼 x 가 음수", rh[0] < 0f, "" + rh[0]);

        System.out.println("[사각형 — 90° 회전은 가로·세로가 뒤바뀐다]");
        float[] rot = PlayerState.rect(PlayerState.RATIO_ORIGINAL, 1000f, 2000f, 1920, 1080, 90);
        check("폭이 화면 폭", near(rot[2], 1000f), "" + rot[2]);
        check("높이가 길어진다", rot[3] > 1500f, "" + rot[3]);
        check("90° 가 0° 와 다르다", !near(rot[3], fit[3]), "" + rot[3]);
        float[] deg180 = PlayerState.rect(PlayerState.RATIO_ORIGINAL, 1000f, 2000f, 1920, 1080, 180);
        check("180° 는 0° 와 같다", near(deg180[2], fit[2]) && near(deg180[3], fit[3]), "");

        System.out.println("[사각형 — 크기를 모를 때]");
        float[] none = PlayerState.rect(PlayerState.RATIO_ORIGINAL, 1000f, 2000f, 0, 0, 0);
        check("화면 전체", near(none[2], 1000f) && near(none[3], 2000f), "");
        float[] zero = PlayerState.rect(PlayerState.RATIO_ORIGINAL, 0f, 0f, 1920, 1080, 0);
        check("화면 크기 0 이면 빈 사각형", near(zero[2], 0f) && near(zero[3], 0f), "");

        System.out.println("[-10초 / +10초]");
        check("+10초", PlayerState.seek(5000, PlayerState.SEEK_STEP_MS, 60000) == 15000, "");
        check("-10초", PlayerState.seek(5000, -PlayerState.SEEK_STEP_MS, 60000) == 0, "");
        check("끝을 넘지 않는다", PlayerState.seek(55000, 10000, 60000) == 60000, "");
        check("0 아래로 넘지 않는다", PlayerState.seek(1000, -10000, 60000) == 0, "");
        check("한 번에 10초", PlayerState.SEEK_STEP_MS == 10000L, "" + PlayerState.SEEK_STEP_MS);

        System.out.println("[시크바]");
        check("절반", near(PlayerState.fraction(30000, 60000), 0.5f), "");
        check("범위 밖은 1", near(PlayerState.fraction(90000, 60000), 1f), "");
        check("길이 0 이면 0", near(PlayerState.fraction(5000, 0), 0f), "");
        check("0.25 → 15초", PlayerState.at(0.25f, 60000) == 15000, "" + PlayerState.at(0.25f, 60000));
        check("-0.5 는 0", PlayerState.at(-0.5f, 60000) == 0, "");

        System.out.println("[시간 글자]");
        check("0:07", "0:07".equals(PlayerState.time(7000)), PlayerState.time(7000));
        check("12:34", "12:34".equals(PlayerState.time(754000)), PlayerState.time(754000));
        check("1:02:03", "1:02:03".equals(PlayerState.time(3723000)), PlayerState.time(3723000));
        check("음수는 0:00", "0:00".equals(PlayerState.time(-5)), PlayerState.time(-5));
        check("시계", "0:07 / 1:00".equals(PlayerState.clock(7000, 60000)), PlayerState.clock(7000, 60000));

        System.out.println("[같은 폴더 이전·다음]");
        check("다음", PlayerState.step(0, 3, 1) == 1, "");
        check("마지막이면 없음", PlayerState.step(2, 3, 1) == -1, "");
        check("처음이면 이전 없음", PlayerState.step(0, 3, -1) == -1, "");
        check("위치 글자", "1 / 3".equals(PlayerState.count(0, 3)), PlayerState.count(0, 3));
        check("빈 목록", "0 / 0".equals(PlayerState.count(0, 0)), PlayerState.count(0, 0));

        System.out.println("[밝기·소리 한 칸]");
        check("밝기 +1 (처음 -1 은 0.5 로)", near(PlayerState.brightStep(-1f, 1), 0.6f),
                "" + PlayerState.brightStep(-1f, 1));
        check("밝기 -1", near(PlayerState.brightStep(0.6f, -1), 0.5f), "");
        check("밝기 최대 1.0", near(PlayerState.brightStep(0.98f, 1), 1f), "");
        check("밝기 최소 0.05", near(PlayerState.brightStep(0.08f, -1), 0.05f), "");
        check("밝기 글자", "밝기 60%".equals(PlayerState.brightLabel(0.6f)), PlayerState.brightLabel(0.6f));
        check("소리 +1", PlayerState.volumeStep(7, 1, 15) == 8, "");
        check("소리 최대", PlayerState.volumeStep(15, 1, 15) == 15, "");
        check("소리 최소", PlayerState.volumeStep(0, -1, 15) == 0, "");
        check("소리 글자", "소리 8/15".equals(PlayerState.volumeLabel(8, 15)), PlayerState.volumeLabel(8, 15));
        check("소리 없음", "소리 -".equals(PlayerState.volumeLabel(0, 0)), PlayerState.volumeLabel(0, 0));

        System.out.println("[v1.0.33 — 선택 바(칩)에서 바로 고르기]");
        PlayerState c = new PlayerState();
        check("배속 칸 3 → 1.25x", c.setSpeed(3) == 3 && "1.25x".equals(c.speedLabel()),
                c.speedLabel());
        check("배속 값도 따라온다", near(c.speed(), 1.25f), "" + c.speed());
        check("범위 밖은 가까운 칸", c.setSpeed(99) == 5 && "2.0x".equals(c.speedLabel()),
                c.speedLabel());
        check("음수도 0 칸", c.setSpeed(-3) == 0 && "0.5x".equals(c.speedLabel()), c.speedLabel());
        check("칸 글자 0.75x", "0.75x".equals(PlayerState.speedLabelAt(1)),
                PlayerState.speedLabelAt(1));
        check("비율 칸 2 → 폭 맞춤", c.setRatio(2) == 2 && "폭 맞춤".equals(c.ratioLabel()), c.ratioLabel());
        check("비율 칸 글자 높이 맞춤", "높이 맞춤".equals(PlayerState.ratioLabelAt(3)),
                PlayerState.ratioLabelAt(3));
        check("비율 범위 밖은 끝 칸", c.setRatio(9) == 3, "" + c.ratio());
        check("화면 비율 카드는 다섯 — 다섯째가 위치 조정",
                PlayerState.CHIP_FREE == 4 && "위치 조정".equals(PlayerState.freeLabel()), "");

        System.out.println("[v1.0.33 — 게이지 비율 · 끌어서 맞추기]");
        check("소리 7/15 → 0.466", near(PlayerState.volumeFraction(7, 15), 7f / 15f),
                "" + PlayerState.volumeFraction(7, 15));
        check("소리 최대는 1", near(PlayerState.volumeFraction(15, 15), 1f), "");
        check("소리 정보 없으면 0", near(PlayerState.volumeFraction(3, 0), 0f), "");
        check("밝기 -1 은 0.5", near(PlayerState.brightFraction(-1f), 0.5f), "");
        check("밝기 범위 밖은 1", near(PlayerState.brightFraction(1.4f), 1f), "");
        check("0.5 → 소리 8/15", PlayerState.volumeAt(0.5f, 15) == 8,
                "" + PlayerState.volumeAt(0.5f, 15));
        check("비율 범위 밖은 가둔다", PlayerState.volumeAt(1.4f, 15) == 15
                && PlayerState.volumeAt(-1f, 15) == 0, "");
        check("0.3 → 밝기 0.3", near(PlayerState.brightAt(0.3f), 0.3f), "");
        check("밝기 최소 0.05", near(PlayerState.brightAt(0f), PlayerState.BRIGHT_MIN),
                "" + PlayerState.brightAt(0f));
        check("백분율 글자", "50%".equals(PlayerState.percent(0.5f)), PlayerState.percent(0.5f));

        System.out.println("[확대·이동 (핀치 줌 · 위치 조정)]");
        PlayerState z = new PlayerState();
        check("처음 배율 1.0", near(z.userScale(), 1f), "" + z.userScale());
        check("처음 위치 0", near(z.panX(), 0f) && near(z.panY(), 0f), "");
        z.scaleBy(2f);
        check("핀치 2배", near(z.userScale(), 2f), "" + z.userScale());
        z.scaleBy(10f);
        check("최대 4.0", near(z.userScale(), 4f), "" + z.userScale());
        z.setUserScale(0.5f);
        check("최소 1.0", near(z.userScale(), 1f), "" + z.userScale());
        z.panBy(2f, 0f);
        check("오른쪽 끝에서 멈춘다", near(z.panX(), 1f), "" + z.panX());
        z.panBy(-3f, 0f);
        check("왼쪽 끝에서 멈춘다", near(z.panX(), -1f), "" + z.panX());
        z.panBy(0f, 0.4f);
        check("세로도 민다", near(z.panY(), 0.4f), "" + z.panY());
        check("위치 조정 켜기", z.toggleFree(), "");
        check("켜도 배율·위치는 그대로", near(z.userScale(), 1f) && near(z.panY(), 0.4f), "");
        check("위치 조정 끄기", !z.toggleFree(), "");
        check("껐다고 값이 사라지지 않는다", near(z.panY(), 0.4f), "" + z.panY());
        z.resetView();
        check("resetView — 처음으로", near(z.userScale(), 1f) && near(z.panX(), 0f) && near(z.panY(), 0f), "");
        z.scaleBy(3f);
        z.setRatio(PlayerState.RATIO_FILL);
        check("새 비율을 고르면 확대는 처음으로", near(z.userScale(), 1f), "" + z.userScale());
        check("새 비율은 위치 조정을 끈다", !z.free(), "");

        System.out.println("[다음 동영상 — 처음 상태로]");
        PlayerState n = new PlayerState();
        n.nextSpeed();
        n.nextRatio();
        n.nextRotation();
        n.reset();
        check("배속·비율·회전 모두 처음", "1.0x".equals(n.speedLabel())
                && n.ratio() == PlayerState.RATIO_ORIGINAL && n.rotation() == 0,
                n.speedLabel() + " " + n.ratioLabel() + " " + n.rotationLabel());

        System.out.println();
        System.out.println("PlayerState: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
