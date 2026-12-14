package com.hsh.myvideo;

/**
 * {@link VideoFmt} 단위 시험 — Rust `myvideo-core::format` 과 **같은 값**을 확인한다.
 * 두 쪽 값이 어긋나면 기기에서 Rust 를 쓰든 못 쓰든 같은 화면이 나오지 않는다.
 */
public class VideoFmtTest {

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
        System.out.println("[시간]");
        eq("0:00", "0:00", VideoFmt.time(0));
        eq("0:07", "0:07", VideoFmt.time(7000));
        eq("12:34", "12:34", VideoFmt.time(754000));
        eq("1:02:03", "1:02:03", VideoFmt.time(3723000));
        eq("음수는 0:00", "0:00", VideoFmt.time(-500));
        eq("59.999초는 0:59", "0:59", VideoFmt.time(59999));
        eq("시계", "0:07 / 3:45", VideoFmt.clock(7000, 225000));
        eq("빈 시계", "0:00 / 0:00", VideoFmt.clock(0, 0));

        System.out.println("[크기]");
        eq("0B", "0B", VideoFmt.size(0));
        eq("812B", "812B", VideoFmt.size(812));
        eq("1023B", "1023B", VideoFmt.size(1023));
        eq("1K", "1K", VideoFmt.size(1024));
        eq("127K", "127K", VideoFmt.size(130000));
        eq("1.0M", "1.0M", VideoFmt.size(1024 * 1024));
        eq("1.4M", "1.4M", VideoFmt.size(1468006));
        eq("3.2G", "3.2G", VideoFmt.size(3435973837L));
        eq("음수는 0B", "0B", VideoFmt.size(-5));

        System.out.println("[순번·백분율]");
        eq("1 / 12", "1 / 12", VideoFmt.count(0, 12));
        eq("12 / 12", "12 / 12", VideoFmt.count(11, 12));
        eq("음수 번호", "1 / 12", VideoFmt.count(-3, 12));
        eq("큰 번호", "12 / 12", VideoFmt.count(99, 12));
        eq("빈 목록", "0 / 0", VideoFmt.count(0, 0));
        eq("50%", "50%", VideoFmt.percent(0.5f));
        eq("0%", "0%", VideoFmt.percent(0f));
        eq("100%", "100%", VideoFmt.percent(1f));
        eq("넘치면 100%", "100%", VideoFmt.percent(1.7f));
        eq("음수는 0%", "0%", VideoFmt.percent(-0.2f));

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
