package com.hsh.myvideo;

import java.util.List;

/**
 * {@link MyVideoCore} 단위 시험 — Rust 를 못 읽는 JVM 에서 **자바 폴백**이 Rust 와 같은 값을 내는지.
 *
 * 여기서는 `System.loadLibrary("myvideo")` 가 실패하므로 폴백이 돈다(그것이 이 시험의 목적이다).
 * JNI 가 실제로 이어지는지는 `tools/jnitest` 가 호스트에서 `libmyvideo.so` 를 불러 확인한다.
 */
public class VideoCoreTest {

    static int pass = 0, fail = 0;

    static void eq(String name, Object want, Object got) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) {
            pass++;
            System.out.println("  OK   " + name);
        } else {
            fail++;
            System.out.println("  FAIL " + name + "  want=" + want + " got=" + got);
        }
    }

    public static void main(String[] args) {
        System.out.println("[엔진]");
        eq("JVM 시험에서는 자바 폴백", false, MyVideoCore.nativeReady());
        eq("엔진 이름에 (Java)", true, MyVideoCore.engineLabel().contains("(Java)"));

        System.out.println("[글자 — Rust 와 같은 값]");
        eq("time", "0:07", MyVideoCore.time(7000));
        eq("time long", "1:02:03", MyVideoCore.time(3723000));
        eq("size", "3.2G", MyVideoCore.size(3435973837L));
        eq("count", "3 / 12", MyVideoCore.count(2, 12));
        eq("percent", "50%", MyVideoCore.percent(0.5f));

        System.out.println("[최신순 정렬 — 시각 → 이름 → 경로]");
        long[] mt = {100, 300, 300, 50};
        String[] names = {"c.mp4", "b.mp4", "a.mp4", "d.mp4"};
        String[] paths = {"/x/c.mp4", "/x/b.mp4", "/x/a.mp4", "/x/d.mp4"};
        int[] order = MyVideoCore.sortRecentOrder(mt, names, paths);
        eq("개수", 4, order.length);
        eq("1번째(최신 a)", 2, order[0]);
        eq("2번째(최신 b)", 1, order[1]);
        eq("3번째(100초 c)", 0, order[2]);
        eq("4번째(50초 d)", 3, order[3]);
        List<String> sorted = MyVideoCore.sortedNames(mt, names, paths);
        eq("이름 순서", "[a.mp4, b.mp4, c.mp4, d.mp4]", sorted.toString());

        long[] same = {10, 10};
        String[] sameNames = {"a.mp4", "a.mp4"};
        String[] samePaths = {"/b/a.mp4", "/a/a.mp4"};
        int[] byPath = MyVideoCore.sortRecentOrder(same, sameNames, samePaths);
        eq("같은 이름은 경로순", 1, byPath[0]);
        eq("빈 목록", 0, MyVideoCore.sortRecentOrder(new long[0], new String[0], new String[0]).length);

        System.out.println("[이름 찾기]");
        String[] pool = {"IMG_0421.mp4", "VID_20261214.mp4", "Trip.MP4"};
        int[] vid = MyVideoCore.filterOrder(pool, "vid");
        eq("'vid' → 1개", 1, vid.length);
        eq("'vid' → VID 파일", 1, vid[0]);
        eq("'mp4' → 전부(대소문자 무시)", 3, MyVideoCore.filterOrder(pool, "mp4").length);
        eq("빈 검색어 → 전부", 3, MyVideoCore.filterOrder(pool, "  ").length);
        eq("없는 이름 → 0", 0, MyVideoCore.filterOrder(pool, "없는이름").length);
        eq("자바 폴백 직접", 1, MyVideoCore.filterJava(pool, "20261214").length);

        System.out.println("[목록 이동]");
        eq("다음", 1, MyVideoCore.step(0, 3, 1));
        eq("끝에서 멈춘다", -1, MyVideoCore.step(2, 3, 1));
        eq("처음에서 이전 없음", -1, MyVideoCore.step(0, 3, -1));
        eq("빈 목록", -1, MyVideoCore.step(0, 0, 1));
        eq("clamp 아래", 0, MyVideoCore.clamp(-5, 3));
        eq("clamp 위", 2, MyVideoCore.clamp(9, 3));
        eq("clamp 그대로", 1, MyVideoCore.clamp(1, 3));
        eq("clamp 빈 목록", 0, MyVideoCore.clamp(0, 0));

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
