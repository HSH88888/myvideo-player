package com.hsh.myvideo;

/**
 * {@link VideoList} 단위 시험 — 목록 한 줄의 자리·손가락이 짚은 줄·스크롤 한계.
 */
public class VideoListTest {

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

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 0.01f;
    }

    public static void main(String[] args) {
        final float dp = 2.75f;      // 폴드8 밀도
        System.out.println("[줄 자리]");
        eq("줄 높이 58dp", true, near(VideoList.rowHeight(dp), 58f * dp));
        eq("0번째 위", 0f, VideoList.rowTop(0, dp));
        eq("3번째 위", 3 * 58f * dp, VideoList.rowTop(3, dp));
        eq("12줄 전체 높이", 12 * 58f * dp, VideoList.totalHeight(12, dp));
        eq("빈 목록 높이 0", 0f, VideoList.totalHeight(0, dp));

        System.out.println("[손가락이 짚은 줄]");
        eq("맨 위", 0, VideoList.indexAt(1f, 0f, 10, dp));
        eq("두 번째", 1, VideoList.indexAt(58f * dp + 1f, 0f, 10, dp));
        eq("스크롤 반영", 5, VideoList.indexAt(1f, 5 * 58f * dp, 10, dp));
        eq("목록 밖", -1, VideoList.indexAt(1f, 10 * 58f * dp, 10, dp));
        eq("빈 목록", -1, VideoList.indexAt(10f, 0f, 0, dp));
        eq("음수 y 는 위로 밀린 상태", -1, VideoList.indexAt(-5f, 0f, 10, dp));

        System.out.println("[스크롤 한계]");
        eq("화면보다 길다", 580f * dp - 400f, VideoList.maxScroll(580f * dp, 400f));
        eq("화면보다 짧으면 0", 0f, VideoList.maxScroll(300f, 400f));
        eq("위로 넘치지 않는다", 0f, VideoList.clampScroll(-50f, 580f * dp, 400f));
        eq("아래로 넘치지 않는다", 580f * dp - 400f,
                VideoList.clampScroll(99999f, 580f * dp, 400f));
        eq("중간은 그대로", 100f, VideoList.clampScroll(100f, 580f * dp, 400f));

        System.out.println("[보이는 줄]");
        eq("처음 보이는 줄", 0, VideoList.firstVisible(0f, 10, dp));
        eq("3줄 밀면", 3, VideoList.firstVisible(3 * 58f * dp, 10, dp));
        eq("끝을 넘지 않는다", 9, VideoList.firstVisible(999f * dp, 10, dp));
        eq("마지막 보이는 줄", 2, VideoList.lastVisible(0f, 400f, 10, dp));
        eq("빈 목록", 0, VideoList.lastVisible(0f, 400f, 0, dp));

        System.out.println("[썸네일 자리]");
        eq("왼쪽 여백 5dp", 5f * dp, VideoList.thumbLeft(dp));
        eq("위 여백 2dp", 2f * dp, VideoList.thumbTop(dp));
        eq("썸네일 96×54dp", true,
                near(VideoList.THUMB_W_DP, 96f) && near(VideoList.THUMB_H_DP, 54f));

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
