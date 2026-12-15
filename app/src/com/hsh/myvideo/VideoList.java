package com.hsh.myvideo;

/**
 * 목록 한 줄의 자리 계산 (순수 자바) — `MainActivity` 의 직접-그림 목록이 쓴다.
 *
 *   ┌──────────────────────────────────────────────┐
 *   │ ┌────────┐  2026-12-14 21-03-55.mp4          │  ← 이름 (흰색/노랑)
 *   │ │ 썸네일 │  00:34 · 128M · 12-14 21:03        │  ← 둘째 줄 (연한 청록)
 *   │ └────────┘                                   │
 *   └──────────────────────────────────────────────┘
 *
 * 줄 높이는 58dp 고정(썸네일 96×54dp + 위아래 2dp), 목록은 한 손가락으로 민다.
 * 시험(`VideoListTest`)이 줄 자리·손가락이 짚은 줄·스크롤 한계를 그대로 검사한다.
 */
final class VideoList {

    /** 한 줄 높이 (dp) — 썸네일 54dp + 위아래 2dp. */
    static final float ROW_DP = 58f;
    /** 열 수(v1.1.0) — 폴드 펼침처럼 넓은 화면에서 두뇌가 2 로 정해 준다. */
    private static int columns = 1;
    /** 두뇌가 정한 한 줄 높이(dp). */
    private static float rowDp = ROW_DP;
    /** 목록 좌우 여백 (dp). */
    static final float PAD_DP = 5f;
    /** 썸네일 크기 (dp) — 16:9. */
    static final float THUMB_W_DP = 96f;
    static final float THUMB_H_DP = 54f;

    private VideoList() {
    }

    /**
     * 두뇌(brain)가 정한 목록 배치를 적용한다 — 열 수와 줄 높이.
     * 값이 이상하면 기본(한 열·58dp)으로 되돌린다.
     */
    static void setMetrics(int cols, float row) {
        columns = cols == 2 ? 2 : 1;
        rowDp = (row < 44f || row > 96f) ? ROW_DP : row;
    }

    static int columns() {
        return columns;
    }

    static float rowDp() {
        return rowDp;
    }

    /** 몇 줄인가 — 두 열이면 절반으로 올림. */
    static int rows(int count) {
        int n = Math.max(0, count);
        return columns == 2 ? (n + 1) / 2 : n;
    }

    /** 한 줄 높이 (px). */
    static float rowHeight(float dp) {
        return rowDp * dp;
    }

    /** i번째 줄의 위 (px, 스크롤 반영 전). */
    static float rowTop(int i, float dp) {
        return Math.max(0, i) * rowHeight(dp);
    }

    /** 목록 전체 높이 (px) — `rows` 는 줄 수(`rows(count)`). */
    static float totalHeight(int rows, float dp) {
        return Math.max(0, rows) * rowHeight(dp);
    }

    /** 칸(열) 너비 (px). */
    static float cellWidth(int viewW) {
        return columns <= 0 ? viewW : viewW / (float) columns;
    }

    /** i번째 항목이 놓이는 칸의 왼쪽 (px). */
    static float cellLeft(int i, int viewW) {
        if (columns <= 1) return 0f;
        return cellWidth(viewW) * (Math.max(0, i) % columns);
    }

    /** i번째 항목이 놓이는 줄 번호. */
    static int rowOf(int i) {
        return columns <= 1 ? Math.max(0, i) : Math.max(0, i) / columns;
    }

    /**
     * 손가락이 짚은 줄 번호 — 없으면 -1.
     * `y` 는 화면 기준, `scroll` 은 목록이 위로 밀린 거리(px).
     */
    static int indexAt(float y, float scroll, int count, float dp) {
        float h = rowHeight(dp);
        if (h <= 0f || count <= 0) return -1;
        float content = y + Math.max(0f, scroll);
        if (content < 0f) return -1;
        int i = (int) (content / h);
        if (i < 0 || i >= count) return -1;
        return i;
    }

    /**
     * 손가락이 짚은 **항목** 번호 — 두 열이면 x 로 어느 칸인지 가른다. 없으면 -1.
     */
    static int indexAt(float x, float y, float scroll, int count, int viewW, float dp) {
        float h = rowHeight(dp);
        if (h <= 0f || count <= 0) return -1;
        float content = y + Math.max(0f, scroll);
        if (content < 0f) return -1;
        int row = (int) (content / h);
        if (row < 0) return -1;
        int col = 0;
        if (columns == 2) {
            float cw = cellWidth(viewW);
            if (cw <= 0f) return -1;
            col = (int) (x / cw);
            if (col < 0) col = 0;
            if (col > 1) col = 1;
        }
        int i = row * columns + col;
        if (i < 0 || i >= count) return -1;
        return i;
    }

    /** 목록을 밀 수 있는 최대 거리 (px) — 목록이 화면보다 짧으면 0. */
    static float maxScroll(float contentH, float viewH) {
        float m = contentH - viewH;
        return m > 0f ? m : 0f;
    }

    /** 스크롤 값을 0 ~ maxScroll 로 가둔다. */
    static float clampScroll(float scroll, float contentH, float viewH) {
        float max = maxScroll(contentH, viewH);
        if (scroll < 0f) return 0f;
        return scroll > max ? max : scroll;
    }

    /** 화면에 처음 보이는 줄 번호. */
    static int firstVisible(float scroll, int count, float dp) {
        float h = rowHeight(dp);
        if (h <= 0f || count <= 0) return 0;
        int i = (int) (Math.max(0f, scroll) / h);
        return Math.min(count - 1, Math.max(0, i));
    }

    /** 화면에 마지막으로 걸치는 줄 번호. */
    static int lastVisible(float scroll, float viewH, int count, float dp) {
        float h = rowHeight(dp);
        if (h <= 0f || count <= 0) return 0;
        int i = (int) ((Math.max(0f, scroll) + Math.max(0f, viewH)) / h);
        return Math.min(count - 1, Math.max(0, i));
    }

    /** 썸네일이 놓이는 x (px) — 화면 왼쪽에서. */
    static float thumbLeft(float dp) {
        return PAD_DP * dp;
    }

    /** 썸네일이 놓이는 y (px) — 줄 위에서. */
    static float thumbTop(float dp) {
        return (ROW_DP - THUMB_H_DP) / 2f * dp;
    }
}
