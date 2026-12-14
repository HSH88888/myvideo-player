package com.hsh.myvideo;

import java.util.ArrayList;

/**
 * {@link VideoCatalog} 단위 시험 — 최신순 정렬·이름 찾기·폴더 묶기·순번 찾기·용량 합.
 * 정렬·찾기는 `MyVideoCore` 를 거치며, JVM 에서는 자바 폴백이 돈다(Rust 와 같은 규칙).
 */
public class VideoCatalogTest {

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

    static Clip clip(String name, String folder, long mtime, long size) {
        return new Clip("content://v/" + name, folder + "/" + name, name, size, mtime, 0);
    }

    static String names(ArrayList<Clip> list) {
        StringBuilder sb = new StringBuilder();
        for (Clip c : list) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(c.name);
        }
        return sb.toString();
    }

    public static void main(String[] args) {
        ArrayList<Clip> all = new ArrayList<Clip>();
        all.add(clip("c.mp4", "/storage/DCIM/Camera", 100, 10));
        all.add(clip("b.mp4", "/storage/DCIM/Camera", 300, 20));
        all.add(clip("a.mp4", "/storage/Movies", 300, 30));
        all.add(clip("d.mp4", "/storage/Download", 50, 40));
        all.add(clip("e.mp4", "/storage/Movies", 400, 50));

        System.out.println("[최근 동영상 — 최신순]");
        ArrayList<Clip> recent = VideoCatalog.sortRecent(all);
        eq("정렬", "e.mp4, a.mp4, b.mp4, c.mp4, d.mp4", names(recent));
        eq("빈 목록", 0, VideoCatalog.sortRecent(null).size());
        eq("uri 없는 항목은 빠진다", 0,
                VideoCatalog.sortRecent(java.util.Collections.singletonList(
                        new Clip("", "/x/a.mp4", "a.mp4", 1, 1, 0))).size());

        System.out.println("[이름 찾기]");
        eq("mp4 전부", 5, VideoCatalog.filter(all, "mp4").size());
        eq("'a.mp4'", "a.mp4", names(VideoCatalog.filter(all, "a.mp4")));
        eq("대소문자 무시", 0, VideoCatalog.filter(all, "A.MP4").size() - 1);
        eq("빈 검색어", 5, VideoCatalog.filter(all, "  ").size());
        eq("없는 이름", 0, VideoCatalog.filter(all, "없음").size());

        System.out.println("[폴더 묶기 — 최근 동영상이 든 순]");
        ArrayList<VideoCatalog.Folder> folders = VideoCatalog.folders(all);
        eq("폴더 수", 3, folders.size());
        eq("1번째 폴더", "Movies", folders.get(0).name);
        eq("Movies 개수", 2, folders.get(0).count);
        eq("2번째 폴더", "Camera", folders.get(1).name);
        eq("Camera 개수", 2, folders.get(1).count);
        eq("3번째 폴더", "Download", folders.get(2).name);

        System.out.println("[한 폴더의 동영상]");
        ArrayList<Clip> movies = VideoCatalog.inFolder(all, "/storage/Movies");
        eq("Movies", "e.mp4, a.mp4", names(movies));
        eq("없는 폴더", 0, VideoCatalog.inFolder(all, "/storage/Nope").size());

        System.out.println("[순번 찾기]");
        eq("uri 로 찾기", 1, VideoCatalog.indexOf(recent, all.get(2)));
        Clip sameNameOtherUri = new Clip("content://other/a.mp4", "", "a.mp4", 0, 0, 0);
        eq("주소가 달라도 이름으로", 1, VideoCatalog.indexOf(recent, sameNameOtherUri));
        eq("없으면 -1", -1, VideoCatalog.indexOf(recent, clip("zzz.mp4", "/x", 0, 0)));

        System.out.println("[용량 합]");
        eq("150", 150L, VideoCatalog.totalSize(all));
        eq("빈 목록 0", 0L, VideoCatalog.totalSize(null));

        System.out.println("[content 만 있는 항목은 '기타' 폴더]");
        ArrayList<Clip> odd = new ArrayList<Clip>();
        odd.add(new Clip("content://x/1", "", "1", 0, 5, 0));
        ArrayList<VideoCatalog.Folder> of = VideoCatalog.folders(odd);
        eq("기타 한 칸", 1, of.size());
        eq("이름", "기타", of.get(0).name);
        eq("빈 폴더로 찾기", 1, VideoCatalog.inFolder(odd, "").size());

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
