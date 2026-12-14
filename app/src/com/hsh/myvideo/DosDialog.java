package com.hsh.myvideo;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 도스 창 모양 확인/입력 상자.
 * AlertDialog 의 회색 테마 대신 화면 위에 직접 겹쳐 그려 MDIR III 느낌을 유지한다.
 *
 * 베이지 키보드(도킹 2줄·풀 6행)가 떠 있을 때는 시스템 키보드를 올리지 않고,
 * 그 키보드의 글쇠를 {@link #insertText}·{@link #backspaceKey}·{@link #pressEnter}
 * 로 이 입력칸에 바로 넣는다.
 */
class DosDialog {

    interface OnResult {
        void onChoose(int index, String input);
    }

    /** v1.0.9 — 단추 아래 '늘 이렇게 열기' 같은 확인칸이 함께 있는 창. */
    interface OnResultCheck {
        void onChoose(int index, String input, boolean checked);
    }

    /** 풀 키보드가 떠 있는 동안 true — 시스템 키보드를 올리지 않는다. */
    static boolean IME_OFF = false;

    /**
     * 지금 떠 있는 창들 (v1.0.29) — 새 창을 띄우기 전에 같은 판에 남은 창을 먼저 닫는다.
     * 남겨 두면 반투명 검정 막(`0x99000000`)이 한 겹씩 겹쳐 화면이 새까맣게 된다.
     */
    private static final java.util.ArrayList<DosDialog> OPEN = new java.util.ArrayList<>();

    /** 같은 판에 이미 떠 있는 창을 모두 닫는다 — 검정 막 겹침 방지. */
    private static void closeOpenOn(FrameLayout root) {
        if (root == null) return;
        DosDialog[] now;
        synchronized (OPEN) {
            now = OPEN.toArray(new DosDialog[0]);
        }
        for (DosDialog d : now) {
            if (d != null && d.root == root) d.dismiss();
        }
    }

    private final Activity activity;
    private final FrameLayout root;
    private View overlay;
    private EditText input;
    private View firstButton;
    /** v1.0.9 — 확인칸(늘 이렇게 열기). 없으면 null. */
    private android.widget.CheckBox remember;

    private DosDialog(Activity a, FrameLayout root) {
        this.activity = a;
        this.root = root;
    }

    static DosDialog show(Activity a, FrameLayout root, String title, String[] lines,
                          String inputDefault, String[] buttons, final OnResult cb) {
        closeOpenOn(root);                       // v1.0.29 — 남은 창의 검정 막이 겹치지 않게
        DosDialog d = new DosDialog(a, root);
        d.cb = cb;
        d.build(title, lines, inputDefault, buttons, cb, null, false);
        return d;
    }

    /**
     * v1.0.9 — 아래에 확인칸이 붙는 창. 단추를 누를 때 확인칸의 상태를 함께 돌려준다.
     * 사진·동영상을 열 때 [MDIR 뷰어] ↔ [다른 앱] 을 고르며 '이 확장자를 늘 이렇게 열기'를
     * 함께 정하는 데 쓴다.
     */
    static DosDialog showCheck(Activity a, FrameLayout root, String title, String[] lines,
                               String checkText, boolean checkDefault,
                               String[] buttons, final OnResultCheck cb) {
        closeOpenOn(root);                       // v1.0.29 — 남은 창의 검정 막이 겹치지 않게
        DosDialog d = new DosDialog(a, root);
        d.build(title, lines, null, buttons, new OnResult() {
                    @Override
                    public void onChoose(int index, String input) {
                        // build 의 단추 클릭이 확인칸 상태와 함께 cbCheck 로 넘긴다.
                    }
                }, checkText, checkDefault);
        d.cbCheck = cb;
        return d;
    }

    /** showCheck 로 만든 창의 결과를 받는 곳 — build 의 단추 클릭이 이걸 부른다. */
    private OnResultCheck cbCheck;
    /** 창 바깥을 눌렀을 때(index = -1) 알려 줄 곳 (v1.0.29). */
    private OnResult cb;

    /** 확인칸이 있는 창인가 (시험·안내용). */
    boolean hasCheck() {
        return remember != null;
    }

    /** 확인칸 상태 — 확인칸이 없으면 false. */
    boolean isChecked() {
        return remember != null && remember.isChecked();
    }

    boolean isShowing() {
        return overlay != null && overlay.getParent() != null;
    }

    void dismiss() {
        if (overlay != null) {
            try {
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
                if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            } catch (RuntimeException ignored) {
            }
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
            overlay = null;
        }
        synchronized (OPEN) {
            OPEN.remove(this);
        }
    }

    /**
     * 창 바깥(어두운 막)을 누르면 닫는다 (v1.0.29) — 뒤로 가기와 같은 뜻이다.
     * 결과를 기다리는 곳에는 `index = -1` 로 알린다(부른 쪽이 '그냥 닫기' 로 받는다).
     */
    private void tapOutside() {
        OnResultCheck check = cbCheck;
        OnResult call = cb;
        cbCheck = null;
        cb = null;
        dismiss();
        if (check != null) check.onChoose(-1, null, isChecked());
        else if (call != null) call.onChoose(-1, null);
    }

    // ─────────────────────────────── 베이지 키보드에서 오는 입력

    boolean hasInput() {
        return input != null && isShowing();
    }

    /** 조합 중인 글자 일부를 지우고 새 글자를 넣는다 (한글 조합). */
    void replaceTail(int delete, String insert) {
        if (input == null) return;
        Editable e = input.getText();
        int selStart = input.getSelectionStart();
        int selEnd = input.getSelectionEnd();
        if (selStart < 0 || selEnd < 0) return;
        String text = insert == null ? "" : insert;
        if (selStart != selEnd) {
            // 선택된 부분을 갈아 끼운다 (처음 열 때 이름 전체가 선택돼 있다).
            int a = Math.min(selStart, selEnd);
            int b = Math.max(selStart, selEnd);
            e.replace(a, b, text);
            input.setSelection(Math.min(e.length(), a + text.length()));
            return;
        }
        int end = selEnd;
        int start = Math.max(0, end - Math.max(0, delete));
        e.replace(start, end, text);
        input.setSelection(Math.min(e.length(), start + text.length()));
    }

    void insertText(String s) {
        replaceTail(0, s);
    }

    void backspaceKey() {
        if (input == null) return;
        Editable e = input.getText();
        int start = input.getSelectionStart();
        int end = input.getSelectionEnd();
        if (start < 0 || end < 0) return;
        if (start != end) {
            int a = Math.min(start, end);
            int b = Math.max(start, end);
            e.delete(a, b);
            input.setSelection(a);
        } else if (end > 0) {
            e.delete(end - 1, end);
            input.setSelection(end - 1);
        }
    }

    /** 커서를 좌우로. */
    void moveCaret(int d) {
        if (input == null) return;
        Editable e = input.getText();
        int p = input.getSelectionEnd();
        if (p < 0) p = e.length();
        p = Math.max(0, Math.min(e.length(), p + d));
        input.setSelection(p);
    }

    /** Enter — 첫 단추를 누른다. 단추가 없으면 false. */
    boolean pressEnter() {
        if (firstButton == null) return false;
        firstButton.performClick();
        return true;
    }

    String inputText() {
        return input == null ? null : input.getText().toString();
    }

    // ─────────────────────────────── 창 만들기

    private void build(final String title, String[] lines, String inputDefault,
                       String[] buttons, final OnResult cb,
                       String checkText, boolean checkDefault) {
        FrameLayout layer = new FrameLayout(activity);
        layer.setBackgroundColor(0x99000000);
        layer.setClickable(true);
        // v1.0.29 — 바깥(어두운 막)을 누르면 그냥 닫는다.
        layer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tapOutside();
            }
        });

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        // 창 안쪽을 눌렀을 때 바깥 누름으로 새지 않게 막는다.
        box.setClickable(true);
        box.setBackground(Dos.box(activity, Dos.CYAN, Dos.BG, 1f));
        int pad = Dos.dp(activity, 8);
        box.setPadding(pad, pad, pad, pad);

        // 제목 줄 (청록 바탕 + 검은 글씨)
        TextView t = Dos.label(activity, " " + title, Dos.BLACK, 12.5f);
        t.setBackground(Dos.solid(Dos.CURSOR_BG));
        t.setPadding(Dos.dp(activity, 4), Dos.dp(activity, 3), Dos.dp(activity, 4), Dos.dp(activity, 3));
        box.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (lines != null && lines.length > 0) {
            LinearLayout body = new LinearLayout(activity);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(0, Dos.dp(activity, 6), 0, Dos.dp(activity, 4));
            for (String line : lines) {
                TextView lt = Dos.label(activity, line, Dos.WHITE, 12f);
                lt.setPadding(0, Dos.dp(activity, 1), 0, Dos.dp(activity, 1));
                body.addView(lt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            box.addView(body);
        }

        if (inputDefault != null) {
            input = new EditText(activity);
            input.setText(inputDefault);
            input.setSingleLine(true);
            input.setTextColor(Dos.YELLOW);
            input.setTypeface(Dos.mono());
            input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            input.setBackground(Dos.box(activity, Dos.YELLOW, Dos.BG, 1f));
            input.setPadding(Dos.dp(activity, 6), Dos.dp(activity, 5), Dos.dp(activity, 6), Dos.dp(activity, 5));
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setSelectAllOnFocus(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Dos.dp(activity, 4);
            lp.bottomMargin = Dos.dp(activity, 4);
            box.addView(input, lp);
        }

        if (checkText != null) {
            // v1.0.9 — '늘 이렇게 열기' 확인칸. 단추를 누를 때 이 상태를 함께 돌려준다.
            remember = new android.widget.CheckBox(activity);
            remember.setText(" " + checkText);
            remember.setTextColor(Dos.YELLOW);
            remember.setTypeface(Dos.mono());
            remember.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            remember.setChecked(checkDefault);
            remember.setPadding(0, Dos.dp(activity, 2), 0, Dos.dp(activity, 2));
            box.addView(remember, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        if (buttons != null && buttons.length > 0) {
            int perRow = 3;
            for (int start = 0; start < buttons.length; start += perRow) {
                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, Dos.dp(activity, 4), 0, 0);
                for (int i = start; i < Math.min(buttons.length, start + perRow); i++) {
                    final int idx = i;
                    TextView b = Dos.key(activity, buttons[i], null);
                    b.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            String text = input == null ? null : input.getText().toString();
                            boolean ck = isChecked();
                            OnResultCheck check = cbCheck;
                            cbCheck = null;
                            dismiss();
                            if (check != null) check.onChoose(idx, text, ck);
                            else if (cb != null) cb.onChoose(idx, text);
                        }
                    });
                    if (firstButton == null) firstButton = b;
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    blp.rightMargin = Dos.dp(activity, 4);
                    row.addView(b, blp);
                }
                // 빈칸 채우기
                for (int i = Math.min(buttons.length, start + perRow) - start; i < perRow; i++) {
                    View spacer = new View(activity);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                    slp.rightMargin = Dos.dp(activity, 4);
                    row.addView(spacer, slp);
                }
                box.addView(row);
            }
        }

        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int boxW = Math.min(screenW - Dos.dp(activity, 48), Dos.dp(activity, 380));

        ScrollView sc = new ScrollView(activity);
        sc.addView(box, new ScrollView.LayoutParams(boxW, ViewGroup.LayoutParams.WRAP_CONTENT));
        sc.setPadding(Dos.dp(activity, 10), 0, Dos.dp(activity, 10), 0);

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // v1.0.9 — 줄이 많은 창(F1 도움말·[연결] 목록)은 화면을 넘지 않게 높이를 잡고 그 안에서 민다.
        if (lines != null && lines.length > 14) {
            boxLp.height = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.78f);
        }
        // 베이지 키보드가 떠 있으면 창을 화면 위쪽에 두어 키보드에 가리지 않게.
        boxLp.gravity = IME_OFF && input != null ? Gravity.TOP | Gravity.CENTER_HORIZONTAL : Gravity.CENTER;
        if (boxLp.gravity != Gravity.CENTER) boxLp.topMargin = Dos.dp(activity, 6);
        layer.addView(sc, boxLp);
        root.addView(layer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = layer;
        synchronized (OPEN) {
            OPEN.add(this);
        }

        if (input != null) {
            input.requestFocus();
            input.setSelection(input.getText().length());
            if (!IME_OFF) {
                input.post(new Runnable() {
                    @Override
                    public void run() {
                        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
                    }
                });
            }
        }
    }
}
