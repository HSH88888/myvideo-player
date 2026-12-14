package com.hsh.myvideo;

import java.util.Locale;

/**
 * 목록·재생기에 보여 주는 글자 — 시간·크기·백분율·순번.
 *
 * 같은 계산이 순수 Rust(`myvideo-core/src/format.rs`)에도 있고, JNI(`MyVideoCore`)가 있으면
 * Rust 가, 없으면 이 클래스가 답한다. **두 곳의 규칙은 같아야 한다** — 단위 시험
 * (`VideoFmtTest` · `cargo test`)이 같은 값을 확인한다.
 *
 *   · 시간   `0:07` · `12:34` · `1:02:03` · 목록은 `12:34`
 *   · 크기   `812B` · `128K` · `1.4G` (MDIR 의 Dos.size 와 같은 규칙)
 *   · 순번   `3 / 12`
 *   · 백분율 `50%`
 */
final class VideoFmt {

    private VideoFmt() {
    }

    /** `0:07` · `12:34` · `1:02:03` — 음수는 0 으로 본다. */
    static String time(long ms) {
        if (ms < 0) ms = 0;
        long total = ms / 1000L;
        long h = total / 3600L;
        long m = (total % 3600L) / 60L;
        long s = total % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    /** 재생기 위 글자 — `0:07 / 3:45`. */
    static String clock(long posMs, long durationMs) {
        return time(posMs) + " / " + time(durationMs);
    }

    /**
     * 크기 — 1024 단위, 소수점은 K·M·G 에서 한 자리.
     *   `812B` `128K` `1.4M` `3.2G` `1.0T`
     */
    static String size(long bytes) {
        if (bytes < 0) bytes = 0;
        if (bytes < 1024) return bytes + "B";
        double v = bytes / 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.0fK", v);
        v /= 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.1fM", v);
        v /= 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.1fG", v);
        return String.format(Locale.US, "%.1fT", v / 1024.0);
    }

    /** `3 / 12` — 범위 밖 번호는 목록 안으로 붙잡는다. 빈 목록은 `0 / 0`. */
    static String count(int index, int count) {
        if (count <= 0) return "0 / 0";
        int i = index < 0 ? 0 : (index > count - 1 ? count - 1 : index);
        return (i + 1) + " / " + count;
    }

    /** `50%` — 0~1 을 반올림해 백분율로. */
    static String percent(float f) {
        if (f < 0f) f = 0f;
        if (f > 1f) f = 1f;
        return Math.round(f * 100f) + "%";
    }

    /** 목록 한 줄에 쓰는 날짜 — `12-14 21:03` (유닉스 초). 없으면 "". */
    static String date(long secs, java.util.TimeZone tz) {
        if (secs <= 0) return "";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.KOREA);
        if (tz != null) f.setTimeZone(tz);
        return f.format(new java.util.Date(secs * 1000L));
    }
}
