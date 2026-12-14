package com.hsh.myvideo;

import java.util.Arrays;

/**
 * JNI 통합 시험 — 호스트 JVM 에서 `libmyvideo.so` 를 실제로 불러 Java↔Rust 경계를 검사한다.
 *
 * `tools/unittest` 는 Rust 를 못 읽는 자리에서 자바 폴백이 도는지 보고, 이 시험은 반대로
 * **Rust 가 켜졌을 때 값이 자바와 똑같은지**를 본다(둘 다 통과해야 화면이 기기와 시험에서 같다).
 */
public class JniTest {

    static int pass = 0;
    static int fail = 0;

    static void eq(String name, Object want, Object got) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) {
            pass++;
            System.out.println("  OK   " + name + "  " + got);
        } else {
            fail++;
            System.out.println("  FAIL " + name + "  want=" + want + " got=" + got);
        }
    }

    public static void main(String[] args) {
        System.out.println("[엔진]");
        eq("Rust 라이브러리를 읽었다", true, MyVideoCore.nativeReady());
        eq("엔진 이름", "myvideo-core 1.0.0 (Rust)", MyVideoCore.engineLabel());
        eq("Rust version()", "myvideo-core 1.0.0", MyVideoCore.nativeVersion());

        System.out.println("[글자 — Rust == Java]");
        long[] times = {0, 7000, 59999, 754000, 3723000, -5};
        for (long t : times) {
            eq("time(" + t + ")", VideoFmt.time(t), MyVideoCore.time(t));
        }
        long[] sizes = {0, 812, 1023, 1024, 130000, 1048576, 1468006, 3435973837L, -5};
        for (long b : sizes) {
            String java = VideoFmt.size(b);
            String rust = MyVideoCore.size(b);
            eq("size(" + b + ")", java, rust);
        }
        eq("count", VideoFmt.count(2, 12), MyVideoCore.count(2, 12));
        eq("count 빈 목록", VideoFmt.count(0, 0), MyVideoCore.count(0, 0));
        eq("percent", VideoFmt.percent(0.5f), MyVideoCore.percent(0.5f));

        System.out.println("[목록 — Rust == Java]");
        long[] mt = {100, 300, 300, 50, 300};
        String[] names = {"c.mp4", "b.mp4", "a.mp4", "d.mp4", "B.mp4"};
        String[] paths = {"/x/c.mp4", "/x/b.mp4", "/x/a.mp4", "/x/d.mp4", "/y/B.mp4"};
        eq("sortRecent", Arrays.toString(MyVideoCore.sortRecentJava(mt, names, paths)),
                Arrays.toString(MyVideoCore.sortRecentOrder(mt, names, paths)));
        String[] pool = {"IMG_0421.mp4", "VID_20261214.mp4", "Trip.MP4"};
        eq("filter vid", Arrays.toString(MyVideoCore.filterJava(pool, "vid")),
                Arrays.toString(MyVideoCore.filterOrder(pool, "vid")));
        eq("filter 빈 검색어", 3, MyVideoCore.filterOrder(pool, "  ").length);
        eq("step", 1, MyVideoCore.step(0, 3, 1));
        eq("step 끝", -1, MyVideoCore.step(2, 3, 1));
        eq("clamp", 2, MyVideoCore.clamp(9, 3));

        System.out.println();
        System.out.println("JniTest: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
