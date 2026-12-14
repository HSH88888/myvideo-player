package com.hsh.myvideo;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 정통 MDIR III 도스 색/글꼴/모양 도우미.
 *
 * 색은 두 가지 테마를 쓴다 — {@link #applyTheme(boolean)} 로 바꾼다.
 *   파랑 : MDIR 코발트 블루(#0000AA) + 시안/노랑/흰색 (원래 도스 화면)
 *   블랙 : OLED 리얼 블랙(#0A0C10) + 시안(#00E5FF)/앰버(#FFD54F)/흰색
 * 화면을 새로 그리기 전에 applyTheme 을 부르므로, 화면 코드는 늘 지금 테마 색을 본다.
 */
final class Dos {
    // ── 지금 테마의 색 (applyTheme 이 바꾼다)
    static int BG = 0xFF0000AA;
    static int CYAN = 0xFF00FFFF;
    static int YELLOW = 0xFFFFFF55;
    static int WHITE = 0xFFFFFFFF;
    static int BLACK = 0xFF000000;
    static int CURSOR_BG = 0xFF00AAAA;
    static int DIM = 0xFF006A6A;
    static int PALE = 0xFF55FFFF;
    /** 지금 블랙 테마인가. */
    static boolean BLACK_THEME = false;

    // ── 베이지 기계식 키캡 (테마와 무관)
    static final int CAP_TOP = 0xFFF4EAD2;
    static final int CAP = 0xFFE6D9BC;
    static final int CAP_LOW = 0xFFCFBE9C;
    static final int CAP_SIDE = 0xFFB4A17C;
    static final int CAP_TEXT = 0xFF3B2E1C;
    static final int CAP_TEXT_DIM = 0xFF7A6A50;
    static final int CAP_AMBER = 0xFFE8B84A;
    static final int CAP_PRESS = 0xFFD8C7A4;

    private static final ThreadLocal<SimpleDateFormat> DATE_FMT =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    return new SimpleDateFormat("yy-MM-dd HH:mm", Locale.KOREA);
                }
            };

    private Dos() {
    }

    /** 테마를 고른다. 화면을 만들기 전에 부른다. */
    static void applyTheme(boolean black) {
        BLACK_THEME = black;
        if (black) {
            BG = 0xFF0A0C10;
            CYAN = 0xFF00E5FF;
            YELLOW = 0xFFFFD54F;
            WHITE = 0xFFFFFFFF;
            BLACK = 0xFF000000;
            CURSOR_BG = 0xFF00A6BE;
            DIM = 0xFF15606C;
            PALE = 0xFF7FE7F2;
        } else {
            BG = 0xFF0000AA;
            CYAN = 0xFF00FFFF;
            YELLOW = 0xFFFFFF55;
            WHITE = 0xFFFFFFFF;
            BLACK = 0xFF000000;
            CURSOR_BG = 0xFF00AAAA;
            DIM = 0xFF006A6A;
            PALE = 0xFF55FFFF;
        }
    }

    static String themeName() {
        return BLACK_THEME ? "블랙" : "파랑";
    }

    static Typeface mono() {
        return Typeface.MONOSPACE;
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                c.getResources().getDisplayMetrics());
    }

    static GradientDrawable solid(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        return d;
    }

    /** 1dp 직선 테두리 상자. */
    static GradientDrawable box(Context c, int stroke, int fill, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(Math.max(1, dp(c, strokeDp)), stroke);
        d.setCornerRadius(0f);
        return d;
    }

    static TextView label(Context c, String text, int color, float sizeSp) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color);
        t.setTypeface(mono());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** 도스 기능키 모양 버튼. */
    static TextView key(Context c, String text, final Runnable action) {
        TextView t = label(c, text, YELLOW, 13.5f);
        t.setBackground(box(c, YELLOW, BG, 1f));
        int px = dp(c, 10);
        int py = dp(c, 7);
        t.setPadding(px, py, px, py);
        t.setMinimumHeight(dp(c, 38));
        t.setMinimumWidth(dp(c, 42));
        t.setGravity(Gravity.CENTER);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) action.run();
            }
        });
        return t;
    }

    /** 작은 기능키 — 글자 크기·보기 전환처럼 목록 바로 위 보조 줄에 쓴다. */
    static TextView keySmall(Context c, String text, final Runnable action) {
        TextView t = label(c, text, YELLOW, 12f);
        t.setBackground(box(c, YELLOW, BG, 1f));
        int px = dp(c, 8);
        int py = dp(c, 3);
        t.setPadding(px, py, px, py);
        t.setMinimumHeight(dp(c, 32));
        t.setMinimumWidth(dp(c, 40));
        t.setGravity(Gravity.CENTER);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) action.run();
            }
        });
        return t;
    }

    /** 지금 상태를 보여 주는 토글 버튼 (켜져 있으면 앰버 바탕 + 검은 글씨). */
    static TextView toggle(Context c, String text, boolean on, final Runnable action) {
        TextView t = label(c, text, on ? BLACK : YELLOW, 12.5f);
        t.setBackground(on ? solid(YELLOW) : box(c, YELLOW, BG, 1f));
        int px = dp(c, 8);
        int py = dp(c, 5);
        t.setPadding(px, py, px, py);
        t.setMinimumHeight(dp(c, 32));
        t.setGravity(Gravity.CENTER);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) action.run();
            }
        });
        return t;
    }

    // ── 상단 툴바 한 줄용 촘촘한 키 (v1.0.4)
    //    줄 높이는 레이아웃이 정하고(34dp), 여기서는 좌우 여백과 최소 폭만 잡는다.
    //    한 줄에 최대한 담아 오른쪽 끝(노트북 OFF 등)이 잘리지 않게 하는 것이 목적이다.

    /** 툴바 기능키. */
    static TextView barKey(Context c, String text, final Runnable action) {
        return barButton(c, text, 12.5f, false, action);
    }

    /** 툴바 토글 — 켜져 있으면 앰버 바탕 + 검은 글씨. */
    static TextView barToggle(Context c, String text, boolean on, final Runnable action) {
        return barButton(c, text, 12.5f, on, action);
    }

    /** 내림(∨/▲) 버튼 — 줄 오른쪽 끝에 고정한다. */
    static TextView barArrow(Context c, String text, final Runnable action) {
        return barButton(c, text, 13.5f, false, action);
    }

    private static TextView barButton(Context c, String text, float sp, boolean on,
                                      final Runnable action) {
        TextView t = label(c, text, on ? BLACK : YELLOW, sp);
        t.setBackground(on ? solid(YELLOW) : box(c, YELLOW, BG, 1f));
        t.setPadding(dp(c, 6), 0, dp(c, 6), 0);
        t.setMinimumWidth(dp(c, 34));
        t.setMinimumHeight(dp(c, 34));
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (action != null) action.run();
            }
        });
        return t;
    }

    static String size(long bytes) {
        if (bytes < 1024) return bytes + "B";
        double v = bytes / 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.0fK", v);
        v /= 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.1fM", v);
        v /= 1024.0;
        if (v < 1024) return String.format(Locale.US, "%.1fG", v);
        return String.format(Locale.US, "%.1fT", v / 1024.0);
    }

    static String date(long secs) {
        if (secs <= 0) return "";
        try {
            return DATE_FMT.get().format(new Date(secs * 1000L));
        } catch (RuntimeException e) {
            return "";
        }
    }

    static String freeSpace(String path) {
        try {
            android.os.StatFs st = new android.os.StatFs(path);
            return size(st.getAvailableBytes());
        } catch (RuntimeException e) {
            return "?";
        }
    }

    static Drawable transparent() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x00000000);
        return d;
    }
}
