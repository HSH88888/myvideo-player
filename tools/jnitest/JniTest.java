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

    /** v1.1.0 재생 엔진 — 컨테이너 판별·트랙·패킷·시크 (실제 파일을 만들어 확인한다). */
    static void engineTests() {
        System.out.println("[재생 엔진 — RustEngineNative]");
        eq("Rust 라이브러리", true, RustEngineNative.libraryReady());
        eq("엔진 버전", "myvideo-core 1.1.0", RustEngineNative.engineVersion());

        byte[] head = new byte[64];
        head[0] = 'F';
        head[1] = 'L';
        head[2] = 'V';
        head[3] = 1;
        eq("매직바이트 FLV", "FLV", RustEngineNative.detectFormat(head, "noext"));
        byte[] ogg = new byte[64];
        ogg[0] = 'O';
        ogg[1] = 'g';
        ogg[2] = 'g';
        ogg[3] = 'S';
        eq("매직바이트 OGG", "OGG", RustEngineNative.detectFormat(ogg, "a.bin"));
        byte[] ts = new byte[600];
        ts[0] = 0x47;
        ts[188] = 0x47;
        ts[376] = 0x47;
        eq("매직바이트 TS", "TS", RustEngineNative.detectFormat(ts, "a.bin"));
        byte[] junk = new byte[32];
        eq("모르는 머리 + mkv 확장자", "MKV", RustEngineNative.detectFormat(junk, "a.mkv"));

        java.io.File f = null;
        long h = 0;
        try {
            f = java.io.File.createTempFile("myvideo-jni", ".flv");
            java.io.FileOutputStream out = new java.io.FileOutputStream(f);
            out.write(flvBytes());
            out.close();
            h = RustEngineNative.openPath(f.getAbsolutePath(), "sample.flv");
        } catch (Exception e) {
            System.out.println("  !! 시험 파일을 만들지 못했습니다: " + e);
        }
        eq("FLV 파일을 열었다", true, h != 0);
        if (h != 0) {
            eq("컨테이너", "FLV", RustEngineNative.container(h));
            eq("길이(ms)", 2000L, RustEngineNative.duration(h));
            eq("영상 MIME", "video/avc", RustEngineNative.videoMime(h));
            int[] vs = RustEngineNative.videoSize(h);
            eq("영상 트랙 있음", true, vs != null);
            byte[] csd = RustEngineNative.videoCsd(h);
            eq("SPS/PPS(CSD) 를 뽑았다", true, csd != null && csd.length > 0);
            eq("코덱 설명", "H.264 + PCM16", RustEngineNative.labels(h));
            String plan = RustEngineNative.plan(h, false);
            eq("세션 계획 = Rust 엔진", 1, RustEngineNative.kvi(plan, "route", -1));
            eq("세션 계획 소리 = PCM", 1, RustEngineNative.kvi(plan, "audio", -1));
            eq("코덱 부족 없음", "", RustEngineNative.kv(plan, "gap"));
            String lay2 = RustEngineNative.layout(h, 1080, 2400, 2.625f);
            // 가짜 SPS 라 크기를 못 읽는다 → 비율을 모르니 원본(0) 이 답
            eq("크기를 모르면 원본 비율", 0, RustEngineNative.kvi(lay2, "fit", -1));
            int[] ai = RustEngineNative.audioInfo(h);
            eq("소리 트랙 있음", true, ai != null);
            if (ai != null) {
                eq("샘플레이트", 44100, ai[0]);
                eq("채널", 2, ai[1]);
            }
            long[] meta = new long[2];
            byte[] p1 = RustEngineNative.readVideo(h, meta);
            eq("첫 영상 패킷", true, p1 != null && p1.length > 4);
            eq("첫 패킷 시각", 0L, meta[0]);
            eq("첫 패킷 키프레임", 1L, meta[1]);
            eq("Annex-B 시작코드", true, p1 != null && p1[0] == 0 && p1[1] == 0 && p1[2] == 0 && p1[3] == 1);
            byte[] pcm = new byte[4096];
            int n = RustEngineNative.readAudio(h, pcm, meta);
            eq("소리 PCM 이 나온다", true, n > 0);
            eq("PCM 은 2바이트 단위", 0, n % 2);
            eq("시크", true, RustEngineNative.seek(h, 0));
            RustEngineNative.close(h);
            eq("닫은 뒤 길이 0", 0L, RustEngineNative.duration(h));
        }
        eq("없는 파일은 0", 0L, RustEngineNative.openPath("/no/such/file.mp4", ""));
        if (f != null) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** v1.1.0 두뇌 — 재생 경로·코덱 진단·배치·단추·목록 질의. */
    static void brainTests() {
        System.out.println("[두뇌 — brain]");
        eq("두뇌 버전", "myvideo-brain 1.1.0", RustEngineNative.brainVersion());
        eq("mp4 는 MediaPlayer 길", 0, RustEngineNative.preflight("mp4"));
        eq("mkv 도 MediaPlayer 길", 0, RustEngineNative.preflight("mkv"));
        eq("avi 는 Rust 길", 1, RustEngineNative.preflight("avi"));
        eq("m2ts 는 Rust 길", 1, RustEngineNative.preflight("m2ts"));

        // 코덱 진단 — 파일을 못 열어도 이름으로 짐작한다
        String gap = RustEngineNative.gapFor("영화.wmv");
        eq("WMV 는 추가 코덱 안내", true, RustEngineNative.kv(gap, "msg").contains("추가 코덱"));
        eq("WMV 코덱 이름", "WMV (WMV3)", RustEngineNative.kv(gap, "label"));
        eq("RM 도 안내", true,
                RustEngineNative.kv(RustEngineNative.gapFor("a.rmvb"), "msg").contains("추가 코덱"));
        eq("mp4 는 안내 없음", "", RustEngineNative.gapFor("보통.mp4"));

        // 세션 없이 세운 계획
        String planFor = RustEngineNative.planFor("클립.avi");
        eq("avi 계획 경로 = Rust", 1, RustEngineNative.kvi(planFor, "route", -1));
        String planMp4 = RustEngineNative.planFor("클립.mp4");
        eq("mp4 계획 경로 = MediaPlayer", 0, RustEngineNative.kvi(planMp4, "route", -1));

        // 배치 — 세션 없이(영상 크기 0) 화면만으로
        String lay = RustEngineNative.layout(0, 1080, 2400, 2.625f);
        eq("배치 키 높이", 46f, RustEngineNative.kvf(lay, "key", -1f));
        eq("배치 위 바", 34f, RustEngineNative.kvf(lay, "top", -1f));
        eq("배치 한 열", 1, RustEngineNative.kvi(lay, "cols", -1));
        String wide = RustEngineNative.layout(0, 2208, 1840, 2.0f);
        eq("펼친 화면 두 열", 2, RustEngineNative.kvi(wide, "cols", -1));
        eq("펼친 화면 단추 50dp", 50f, RustEngineNative.kvf(wide, "key", -1f));

        // 단추 — 준비되면 재생·±10초가 눌리고, 다음 편이 없으면 다음은 못 누른다
        int[] btns = RustEngineNative.buttons(true, true, true, false, true, false, false, false, 60000, 1000);
        eq("단추 15개", 15, btns == null ? -1 : btns.length);
        if (btns != null) {
            eq("재생 누를 수 있음", 1, btns[2] & 1);
            eq("다음 편 없음", 0, btns[4] & 1);
            eq("위치 칸은 읽기 전용", 0, btns[3] & 1);
            eq("추가 코덱 단추 숨김", 0, btns[13] & 2);
        }
        int[] locked = RustEngineNative.buttons(true, true, true, true, true, true, false, false, 60000, 0);
        if (locked != null) {
            int visible = 0;
            for (int b : locked) if ((b & 2) != 0) visible++;
            eq("잠금이면 단추 하나만", 1, visible);
        }

        // 목록 질의
        String[] names = {"Trip.mp4", "VID_0001.mkv", "old.avi", "clip.ts"};
        long[] sizes = {900_000_000L, 90_000_000L, 1_500_000_000L, 12_000_000L};
        long now = System.currentTimeMillis() / 1000L;
        long[] times = {now - 3600, now - 86400 * 3, now - 86400 * 40, now - 600};
        long[] durs = {20 * 60_000L, 3 * 60_000L, 120 * 60_000L, 40_000L};
        String[] exts = {"mp4", "mkv", "avi", "ts"};
        int[] byName = RustEngineNative.query("trip", names, sizes, times, durs, exts);
        eq("이름 찾기", "[0]", byName == null ? "null" : java.util.Arrays.toString(byName));
        int[] longOnes = RustEngineNative.query("10분", names, sizes, times, durs, exts);
        eq("10분 넘는 것", "[0, 2]", longOnes == null ? "null" : java.util.Arrays.toString(longOnes));
        int[] big = RustEngineNative.query("큰", names, sizes, times, durs, exts);
        eq("큰 것부터", 2, big == null || big.length == 0 ? -1 : big[0]);
        int[] ext = RustEngineNative.query("ts", names, sizes, times, durs, exts);
        eq("ts 만", "[3]", ext == null ? "null" : java.util.Arrays.toString(ext));
        String note = RustEngineNative.queryNote("10분 큰", names, sizes, times, durs, exts);
        eq("질의 설명", true, note.contains("분") && note.contains("큰"));
    }

    /** 재생 엔진 시험용 작은 FLV — AVC 2프레임 + AAC 2프레임 + duration 2초. */
    static byte[] flvBytes() {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] header = {'F', 'L', 'V', 1, 5, 0, 0, 0, 9, 0, 0, 0, 0};
        out.write(header, 0, header.length);

        java.io.ByteArrayOutputStream meta = new java.io.ByteArrayOutputStream();
        meta.write(0x02);
        meta.write(0);
        meta.write(10);
        writeBytes(meta, "onMetaData");
        meta.write(0x03);
        meta.write(0);
        meta.write(8);
        writeBytes(meta, "duration");
        meta.write(0x00);
        long bits = Double.doubleToLongBits(2.0);
        for (int i = 7; i >= 0; i--) meta.write((int) ((bits >> (i * 8)) & 0xFF));
        meta.write(0);
        meta.write(0);
        meta.write(9);
        tag(out, 18, 0, meta.toByteArray());

        byte[] avcc = {0x01, 0x42, (byte) 0xC0, 0x1F, (byte) 0xFF, (byte) 0xE1, 0x00, 0x04,
                0x67, 0x42, (byte) 0xC0, 0x1F, 0x01, 0x00, 0x02, 0x68, (byte) 0xCE};
        java.io.ByteArrayOutputStream cfg = new java.io.ByteArrayOutputStream();
        cfg.write(0x17);
        cfg.write(0x00);
        cfg.write(0);
        cfg.write(0);
        cfg.write(0);
        cfg.write(avcc, 0, avcc.length);
        tag(out, 9, 0, cfg.toByteArray());

        byte[] frame = {0x17, 0x01, 0, 0, 0, 0, 0, 0, 5, 0x65, (byte) 0x88, (byte) 0x84, 0x21, 0x00};
        tag(out, 9, 0, frame);
        byte[] frame2 = {0x27, 0x01, 0, 0, 0, 0, 0, 0, 4, 0x41, (byte) 0x9A, 0x00, 0x11};
        tag(out, 9, 40, frame2);

        // 소리는 무압축 PCM(형식 0 · 44.1kHz · 16비트 · 스테레오) — Rust 가 곧바로 PCM 으로 옮긴다
        byte[] pcm1 = new byte[65];
        pcm1[0] = 0x0F;                       // 형식 0 · 44.1kHz · 16비트 · 스테레오
        for (int i = 1; i < pcm1.length; i++) pcm1[i] = (byte) (i * 3);
        tag(out, 8, 0, pcm1);
        byte[] pcm2 = new byte[65];
        pcm2[0] = 0x0F;
        for (int i = 1; i < pcm2.length; i++) pcm2[i] = (byte) (255 - i);
        tag(out, 8, 46, pcm2);
        return out.toByteArray();
    }

    static void tag(java.io.ByteArrayOutputStream out, int type, int ts, byte[] body) {
        int n = body.length;
        out.write(type);
        out.write((n >> 16) & 0xFF);
        out.write((n >> 8) & 0xFF);
        out.write(n & 0xFF);
        out.write((ts >> 16) & 0xFF);
        out.write((ts >> 8) & 0xFF);
        out.write(ts & 0xFF);
        out.write((ts >> 24) & 0xFF);
        out.write(0);
        out.write(0);
        out.write(0);
        out.write(body, 0, n);
        int prev = n + 11;
        out.write((prev >> 24) & 0xFF);
        out.write((prev >> 16) & 0xFF);
        out.write((prev >> 8) & 0xFF);
        out.write(prev & 0xFF);
    }

    static void writeBytes(java.io.ByteArrayOutputStream out, String s) {
        for (int i = 0; i < s.length(); i++) out.write(s.charAt(i) & 0xFF);
    }

    public static void main(String[] args) {
        System.out.println("[엔진]");
        eq("Rust 라이브러리를 읽었다", true, MyVideoCore.nativeReady());
        eq("엔진 이름", "myvideo-core 1.1.0 (Rust)", MyVideoCore.engineLabel());
        eq("Rust version()", "myvideo-core 1.1.0", MyVideoCore.nativeVersion());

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

        engineTests();
        brainTests();

        System.out.println();
        System.out.println("JniTest: " + pass + " OK, " + fail + " FAIL");
        if (fail > 0) System.exit(1);
    }
}
