package com.hsh.myvideo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * 동영상 목록 — 도스 감성으로 직접 그리는 한 화면.
 *
 *   ┌──────────────────────────────────────────────┐
 *   │ ┌────────┐  VID_20261214_210355.mp4          │
 *   │ │  ▶ 00:34│  00:34 · 128M · 12-14 21:03      │
 *   │ └────────┘                                    │
 *   ├──────────────────────────────────────────────┤
 *   │ ┌────────┐  Camera                           │  ← [폴더별] 보기
 *   │ │  12편  │  동영상 12개 · 최근 12-14 21:03    │
 *   └──────────────────────────────────────────────┘
 *
 *  · 한 손가락 위아래 = 스크롤, 한 번 탭 = 열기(폴더면 그 폴더로 들어가기)
 *  · 썸네일은 {@link Thumbs} 가 뒤에서 만들고, 준비되면 그 줄만 다시 그린다(invalidate)
 *  · 자리 계산은 순수 자바 {@link VideoList} — JVM 시험이 그대로 검사한다
 */
final class VideoListView extends View {

    /** 한 번 탭 = 동영상 열기 / 폴더 들어가기. */
    interface Listener {
        void onVideo(int index, Clip clip);

        void onFolder(VideoCatalog.Folder folder);
    }

    /** 보기 — 최근 동영상 / 폴더별. */
    static final int MODE_RECENT = 0;
    static final int MODE_FOLDERS = 1;

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final RectF thumb = new RectF();
    private final RectF badge = new RectF();
    private final RectF box = new RectF();

    private final Listener listener;
    private final Thumbs thumbs;
    private ArrayList<Clip> items = new ArrayList<Clip>();
    private ArrayList<VideoCatalog.Folder> folders = new ArrayList<VideoCatalog.Folder>();
    private int mode = MODE_RECENT;

    private float scroll;
    private boolean moved;
    private float downY;
    private float lastY;
    private int pressed = -1;
    private final int slop;
    private String emptyText = "동영상이 없습니다";
    private String footnote = "";

    VideoListView(Context c, Thumbs thumbs, Listener l) {
        super(c);
        this.thumbs = thumbs;
        this.listener = l;
        setClickable(true);
        pText.setTypeface(Dos.mono());
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(Math.max(1f, Dos.dp(c, 1f)));
        pFill.setStyle(Paint.Style.FILL);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    // ────────────────────────────────────── 넣기

    void setClips(List<Clip> list) {
        items = list == null ? new ArrayList<Clip>() : new ArrayList<Clip>(list);
        mode = MODE_RECENT;
        scroll = 0f;
        invalidate();
    }

    void setFolders(List<VideoCatalog.Folder> list) {
        folders = list == null ? new ArrayList<VideoCatalog.Folder>() : new ArrayList<VideoCatalog.Folder>(list);
        mode = MODE_FOLDERS;
        scroll = 0f;
        invalidate();
    }

    void setEmptyText(String s) {
        emptyText = s == null ? "" : s;
        invalidate();
    }

    /** 목록 아래 한 줄 안내 (엔진·권한 상태). */
    void setFootnote(String s) {
        footnote = s == null ? "" : s;
        invalidate();
    }

    int count() {
        return mode == MODE_FOLDERS ? folders.size() : items.size();
    }

    int mode() {
        return mode;
    }

    /** 지금 목록의 동영상(폴더 보기면 빈 목록). */
    ArrayList<Clip> clips() {
        return items;
    }

    void scrollToTop() {
        scroll = 0f;
        invalidate();
    }

    // ────────────────────────────────────── 그리기

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        float d = getResources().getDisplayMetrics().density;

        c.drawColor(Dos.BG);

        int n = count();
        float rowH = VideoList.rowHeight(d);
        int rows = VideoList.rows(n);
        float contentH = VideoList.totalHeight(rows, d);
        scroll = VideoList.clampScroll(scroll, contentH, h);

        if (n == 0) {
            drawEmpty(c, w, h, d);
            return;
        }

        int cols = VideoList.columns();
        int first = VideoList.firstVisible(scroll, rows, d);
        int last = VideoList.lastVisible(scroll, h, rows, d);
        float cellW = VideoList.cellWidth(w);
        for (int r = first; r <= last; r++) {
            float top = VideoList.rowTop(r, d) - scroll;
            for (int cIdx = 0; cIdx < cols; cIdx++) {
                int i = r * cols + cIdx;
                if (i >= n) break;
                if (cols == 1) {
                    drawRow(c, i, top, w, d, rowH);
                } else {
                    // 두 열 — 칸만큼 옮기고 잘라서 그린다
                    int save = c.save();
                    c.translate(VideoList.cellLeft(i, w), 0f);
                    c.clipRect(0f, top, cellW, top + rowH);
                    drawRow(c, i, top, (int) cellW, d, rowH);
                    c.restoreToCount(save);
                }
            }
        }
        // 위·아래로 더 있으면 가장자리에 흐린 선
        if (scroll > 0f) {
            pLine.setColor(Dos.CYAN);
            c.drawLine(0, 0, w, 0, pLine);
        }
        if (scroll < VideoList.maxScroll(contentH, h) - 0.5f) {
            pLine.setColor(Dos.CYAN);
            c.drawLine(0, h - 1, w, h - 1, pLine);
        }
    }

    private void drawEmpty(Canvas c, int w, int h, float d) {
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTextSize(Dos.sp(getContext(), 13f));
        pText.setColor(Dos.YELLOW);
        c.drawText(emptyText, w / 2f, h * 0.42f, pText);
        pText.setTextSize(Dos.sp(getContext(), 11f));
        pText.setColor(Dos.PALE);
        String[] notes = footnote.isEmpty() ? new String[0] : footnote.split("\n");
        float y = h * 0.42f + 22f * d;
        for (String line : notes) {
            y += 17f * d;
            c.drawText(line, w / 2f, y, pText);
        }
        pText.setTextAlign(Paint.Align.LEFT);
    }

    private void drawRow(Canvas c, int i, float top, int w, float d, float rowH) {
        boolean on = i == pressed;
        if (on) {
            pFill.setColor(Dos.CURSOR_BG);
            c.drawRect(0, top, w, top + rowH, pFill);
        }
        // 줄 구분선 — 얇은 청록
        pLine.setColor(on ? Dos.YELLOW : Dos.DIM);
        c.drawLine(0, top + rowH - 1, w, top + rowH - 1, pLine);

        float left = VideoList.thumbLeft(d);
        float tTop = top + VideoList.thumbTop(d);
        float tw = VideoList.THUMB_W_DP * d;
        float th = VideoList.THUMB_H_DP * d;
        thumb.set(left, tTop, left + tw, tTop + th);

        if (mode == MODE_FOLDERS) {
            drawFolderRow(c, i, top, w, d, on);
            return;
        }

        Clip clip = items.get(i);
        Bitmap bmp = thumbs == null ? null : thumbs.get(getContext(), clip, new Thumbs.OnReady() {
            public void onReady(String key) {
                invalidate();
            }
        });
        // 썸네일 바탕 — 그림이 없으면 `▶` 상자
        pFill.setColor(0xFF07161B);
        c.drawRect(thumb, pFill);
        if (bmp != null) {
            c.drawBitmap(bmp, null, thumb, null);
        } else {
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setTextSize(Dos.sp(getContext(), 20f));
            pText.setColor(Dos.CYAN);
            c.drawText("▶", thumb.centerX(), thumb.centerY() + pText.getTextSize() * 0.35f, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }
        pLine.setColor(on ? Dos.YELLOW : Dos.DIM);
        c.drawRect(thumb, pLine);

        // 재생시간 — 썸네일 오른쪽 아래 작은 검정 띠
        if (clip.durationMs > 0) {
            String dur = VideoFmt.time(clip.durationMs);
            pText.setTextSize(Dos.sp(getContext(), 9f));
            float bw = pText.measureText(dur) + 6f * d;
            badge.set(thumb.right - bw - 1f, thumb.bottom - 13f * d, thumb.right - 1f, thumb.bottom - 1f);
            pFill.setColor(0xC0000000);
            c.drawRect(badge, pFill);
            pText.setTextAlign(Paint.Align.CENTER);
            pText.setColor(Dos.WHITE);
            c.drawText(dur, badge.centerX(), badge.centerY() + pText.getTextSize() * 0.36f, pText);
            pText.setTextAlign(Paint.Align.LEFT);
        }

        float tx = thumb.right + 8f * d;
        float room = Math.max(10f, w - tx - 6f * d);
        pText.setTextSize(Dos.sp(getContext(), 12.5f));
        pText.setColor(on ? Dos.BLACK : Dos.WHITE);
        c.drawText(fit(clip.name, room, 12.5f), tx, top + 20f * d, pText);

        pText.setTextSize(Dos.sp(getContext(), 10.5f));
        pText.setColor(on ? 0xCC000000 : Dos.PALE);
        String meta = (clip.durationMs > 0 ? VideoFmt.time(clip.durationMs) + " · " : "")
                + VideoFmt.size(clip.size)
                + (clip.mtime > 0 ? " · " + VideoFmt.date(clip.mtime, null) : "");
        c.drawText(fit(meta, room, 10.5f), tx, top + 38f * d, pText);
    }

    private void drawFolderRow(Canvas c, int i, float top, int w, float d, boolean on) {
        VideoCatalog.Folder f = folders.get(i);
        float left = VideoList.thumbLeft(d);
        float tTop = top + VideoList.thumbTop(d);
        float tw = VideoList.THUMB_W_DP * d;
        float th = VideoList.THUMB_H_DP * d;
        thumb.set(left, tTop, left + tw, tTop + th);

        pFill.setColor(on ? Dos.YELLOW : 0xFF07161B);
        c.drawRect(thumb, pFill);
        pLine.setColor(on ? Dos.BLACK : Dos.CYAN);
        c.drawRect(thumb, pLine);
        // 폴더 표시 — 위쪽에 탭 하나
        box.set(thumb.left + 6f * d, thumb.top + 6f * d,
                thumb.left + 30f * d, thumb.top + 12f * d);
        c.drawRect(box, pFill);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTextSize(Dos.sp(getContext(), 15f));
        pText.setColor(on ? Dos.BLACK : Dos.CYAN);
        c.drawText(String.valueOf(f.count), thumb.centerX(), thumb.centerY() + pText.getTextSize() * 0.4f, pText);
        pText.setTextSize(Dos.sp(getContext(), 8.5f));
        c.drawText("편", thumb.centerX(), thumb.bottom - 4f * d, pText);
        pText.setTextAlign(Paint.Align.LEFT);

        float tx = thumb.right + 8f * d;
        float room = Math.max(10f, w - tx - 6f * d);
        pText.setTextSize(Dos.sp(getContext(), 12.5f));
        pText.setColor(on ? Dos.BLACK : Dos.WHITE);
        c.drawText(fit(f.name, room, 12.5f), tx, top + 20f * d, pText);
        pText.setTextSize(Dos.sp(getContext(), 10.5f));
        pText.setColor(on ? 0xCC000000 : Dos.PALE);
        String meta = "동영상 " + f.count + "개"
                + (f.mtime > 0 ? " · 최근 " + VideoFmt.date(f.mtime, null) : "");
        c.drawText(fit(meta, room, 10.5f), tx, top + 38f * d, pText);
    }

    /** 칸보다 넓으면 `…` 로 줄인다. */
    private String fit(String s, float maxW, float sizeSp) {
        if (s == null || s.isEmpty()) return "";
        pText.setTextSize(Dos.sp(getContext(), sizeSp));
        if (pText.measureText(s) <= maxW) return s;
        int n = s.length();
        while (n > 1) {
            String t = s.substring(0, n) + "…";
            if (pText.measureText(t) <= maxW) return t;
            n--;
        }
        return "…";
    }

    // ────────────────────────────────────── 손가락

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float d = getResources().getDisplayMetrics().density;
        int n = count();
        float rowH = VideoList.rowHeight(d);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = ev.getY();
                lastY = downY;
                moved = false;
                pressed = VideoList.indexAt(ev.getX(), ev.getY(), scroll, n, getWidth(), d);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dy = ev.getY() - downY;
                if (!moved && Math.abs(dy) > slop) {
                    moved = true;
                    pressed = -1;
                }
                if (moved) {
                    float contentH = VideoList.totalHeight(VideoList.rows(n), d);
                    scroll = VideoList.clampScroll(scroll - (ev.getY() - lastY), contentH, getHeight());
                    invalidate();
                }
                lastY = ev.getY();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                int i = pressed;
                pressed = -1;
                invalidate();
                if (!moved && i >= 0 && i < n) {
                    if (mode == MODE_FOLDERS) {
                        if (listener != null) listener.onFolder(folders.get(i));
                    } else {
                        if (listener != null) listener.onVideo(i, items.get(i));
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                moved = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }
}
