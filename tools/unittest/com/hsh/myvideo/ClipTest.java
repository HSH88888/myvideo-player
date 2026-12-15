package com.hsh.myvideo;

import java.util.ArrayList;

/**
 * {@link Clip}·{@link MediaNames} 단위 시험 — 이름·폴더·확장자·재생시간.
 */
public class ClipTest {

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
        System.out.println("[Clip — 이름·폴더]");
        Clip a = new Clip("content://media/external/video/media/42",
                "/storage/emulated/0/DCIM/Camera/VID_20261214.mp4",
                null, 1024, 1765800000L, 34000);
        eq("이름은 경로에서", "VID_20261214.mp4", a.name);
        eq("폴더", "/storage/emulated/0/DCIM/Camera", a.folder());
        eq("폴더 이름", "Camera", a.folderName());
        eq("확장자", "mp4", a.ext());
        eq("크기", 1024L, a.size);
        eq("길이", 34000L, a.durationMs);
        a.setDuration(0);
        eq("0 은 무시", 34000L, a.durationMs);
        a.setDuration(61000);
        eq("재생기가 알려 준 길이", 61000L, a.durationMs);

        Clip b = new Clip("/storage/emulated/0/Movies/a.mkv", "", "a.mkv", 0, 0, -5);
        eq("경로만 있는 항목", "a.mkv", b.name);
        eq("빈 경로면 uri 로 폴더", "/storage/emulated/0/Movies", b.folder());
        eq("음수 길이는 0", 0L, b.durationMs);
        eq("음수 크기는 0", 0L, new Clip("/x/a.mp4", "", "a.mp4", -3, -3, 0).size);

        Clip c = new Clip("content://x/1", "", "", 0, 0, 0);
        eq("content 만 있으면 폴더 없음", "", c.folder());
        eq("content 이름", "1", c.name);
        eq("MediaNames.extOf 쿼리 제거", "mp4", MediaNames.extOf("https://x/a.mp4?t=1"));

        System.out.println("[MediaNames — 여는 확장자]");
        eq("mp4", true, MediaNames.isVideo("a.mp4"));
        eq("MP4 대문자", true, MediaNames.isVideo("/a/B.MP4"));
        eq("mkv", true, MediaNames.isVideo("a.mkv"));
        eq("webm", true, MediaNames.isVideo("a.webm"));
        eq("mov", true, MediaNames.isVideo("a.mov"));
        eq("3gp", true, MediaNames.isVideo("a.3gp"));
        eq("m4v", true, MediaNames.isVideo("a.m4v"));
        eq("jpg 아님", false, MediaNames.isVideo("a.jpg"));
        eq("확장자 없음", false, MediaNames.isVideo("a"));
        eq(".mp4 만 있는 이름", false, MediaNames.isVideo(".mp4"));
        eq("MIME mp4", "video/mp4", MediaNames.mimeOf("a.mp4"));
        eq("MIME mkv", "video/x-matroska", MediaNames.mimeOf("a.mkv"));
        eq("MIME 모르면 video/*", "video/*", MediaNames.mimeOf("a.xyz"));

        System.out.println("[MediaNames — v1.1.0 전 포맷 22개]");
        String[] exts = {"mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "m2ts", "mts",
                "flv", "f4v", "wmv", "asf", "ogv", "mpg", "mpeg", "vob", "rm", "rmvb", "divx", "xvid"};
        eq("확장자 22개", 22, MediaNames.VIDEO_EXTS.length);
        int yes = 0;
        for (String e : exts) {
            if (MediaNames.isVideo("clip." + e)) yes++;
        }
        eq("22개 모두 동영상", 22, yes);
        eq("대문자 M2TS", true, MediaNames.isVideo("/sdcard/REC.M2TS"));
        eq("VOB", true, MediaNames.isVideo("dvd.vob"));
        eq("RMVB", true, MediaNames.isVideo("old.rmvb"));
        eq("AVI MIME", "video/x-msvideo", MediaNames.mimeOf("a.avi"));
        eq("TS MIME", "video/mp2t", MediaNames.mimeOf("a.m2ts"));
        eq("FLV MIME", "video/x-flv", MediaNames.mimeOf("a.flv"));
        eq("WMV MIME", "video/x-ms-wmv", MediaNames.mimeOf("a.wmv"));
        eq("OGV MIME", "video/ogg", MediaNames.mimeOf("a.ogv"));
        eq("MPG MIME", "video/mpeg", MediaNames.mimeOf("a.mpeg"));
        eq("RM MIME", "application/vnd.rn-realmedia-vbr", MediaNames.mimeOf("a.rm"));
        eq("mp3 는 목록에 안 넣는다", false, MediaNames.isVideo("a.mp3"));

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
