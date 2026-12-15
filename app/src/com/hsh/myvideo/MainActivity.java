package com.hsh.myvideo;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

/**
 * MyVideo Player — 기기 안 동영상을 골라 보는 독립 앱 (v1.0.0).
 *
 * MDIR v1.0.33 의 자체 동영상 플레이어(`VideoPlayer`)를 **MDIR 과 별개 앱**으로 옮기고,
 * 그 앞에 단독 실행용 목록 화면을 붙였다. 파일 관리자 기능은 없다 — 동영상만 본다.
 *
 * ```
 *  ┌────────────────────────────────────────────┐
 *  │ ▶ MyVideo v1.0.0                [업데이트]  │  ← 제목줄 (버전 표시)
 *  ├────────────────────────────────────────────┤
 *  │ [최근 동영상] [폴더별] [찾기]      128개     │
 *  ├────────────────────────────────────────────┤
 *  │ [썸네일] VID_20261214_210355.mp4           │  ← 탭하면 플레이어 (그 목록의 3 / 128)
 *  │          00:34 · 128M · 12-14 21:03        │
 *  ├────────────────────────────────────────────┤
 *  │ 동영상 128개 · 12.4G · myvideo-core (Rust)  │
 *  └────────────────────────────────────────────┘
 * ```
 *
 *  · **단독 실행** — 위 목록이 나오고, 고른 동영상부터 같은 목록 순서로 ◀ ▶ 가 이어진다.
 *    플레이어 `[종료]` 를 누르면 목록으로 돌아온다.
 *  · **다른 앱에서 열기** — 파일 관리자·메시지 앱이 `ACTION_VIEW`(`video/*`)로 넘기면 목록 없이
 *    바로 플레이어가 뜨고, `[종료]` 를 누르면 앱이 닫힌다. 같은 폴더의 동영상이 있으면 ◀ ▶ 로 이어진다.
 *  · **플레이어는 MDIR v1.0.33 그대로** — 두 줄 제어 바, `[배속]`·`[비율]` 칩, 소리·밝기 게이지,
 *    왼쪽 절반 위아래 = 소리 / 오른쪽 절반 = 밝기, [화면 회전]·[잠금]·[종료]. 좌우 넘김은 없다.
 *  · **버전·업데이트** — 제목줄 `MyVideo v1.0.0` 과 `[업데이트]`. GitHub 최신 릴리스와 견주어
 *    새 `.apk` 를 내려받아 설치기로 넘긴다(`AppUpdate`·`UpdateProvider`).
 *  · **인터넷은 [업데이트] 를 눌렀을 때만** 쓴다. 광고·분석·추적 없음.
 */
public class MainActivity extends Activity {

    /** 지금 앱 버전 — 제목줄·업데이트 견주기에 쓴다. `app/AndroidManifest.xml` 과 함께 올린다. */
    static final String VERSION_NAME = "1.1.0";

    private static final int REQ_MEDIA = 1001;

    /** 전체 화면(목록·플레이어·창이 모두 여기에 얹힌다). */
    private FrameLayout root;
    /** 플레이어와 도스 창을 얹는 판. */
    private FrameLayout overlay;
    private LinearLayout listScreen;
    private VideoListView list;
    private TextView titleLabel;
    private TextView updateKey;
    private TextView recentKey;
    private TextView folderKey;
    private TextView findKey;
    private TextView backKey;
    private TextView countLabel;
    private TextView statusLabel;
    private LinearLayout permRow;
    private TextView permMsg;
    private TextView permKey;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Thumbs thumbs;

    /** MediaStore 에서 읽은 전체 목록(최신순). */
    private final ArrayList<Clip> allRecent = new ArrayList<Clip>();
    /** 폴더별 목록. */
    private ArrayList<VideoCatalog.Folder> folders = new ArrayList<VideoCatalog.Folder>();

    private int viewMode = VideoListView.MODE_RECENT;
    /** 폴더별에서 들어간 폴더 — null 이면 폴더 목록. */
    private String folderPath = null;
    /** 이름 찾기 — 빈 문자열이면 없음. */
    private String query = "";
    /** 지금 목록(찾기·폴더 반영) — 플레이어에 넘길 순서. */
    private ArrayList<Clip> shown = new ArrayList<Clip>();

    private VideoPlayer player;
    /** 다른 앱이 넘긴 동영상을 열었는가 — [종료] 로 앱을 닫는다. */
    private boolean external;
    private boolean loading;
    private boolean askedOnce;
    private String loadedMessage = "";

    private DosDialog dialog;
    private boolean updateBusy;
    private String pendingInstall;
    private boolean awaitingInstallReturn;

    private final VideoListView.Listener listListener = new VideoListView.Listener() {
        @Override
        public void onVideo(int index, Clip clip) {
            openPlayer(shown, index);
        }

        @Override
        public void onFolder(VideoCatalog.Folder folder) {
            folderPath = folder.path;
            query = "";
            render();
        }
    };

    private final VideoPlayer.Listener playerListener = new VideoPlayer.Listener() {
        @Override
        public void onPage(int index, Clip clip) {
            if (clip != null) {
                setMsg("▶ " + clip.name + "  —  " + MyVideoCore.count(index, shownSize())
                        + (external ? "  ·  [종료] 를 누르면 앱이 닫힙니다" : ""));
            }
            if (list != null) list.invalidate();
        }

        @Override
        public void onClose(int index, Clip clip) {
            closePlayer();
            if (external) {
                finish();
                return;
            }
            if (clip != null && clip.durationMs > 0 && list != null) list.invalidate();
            render();
            setMsg("목록으로 돌아왔습니다 — " + shown.size() + "개");
        }

        @Override
        public void onOpenWithOther(Clip clip) {
            openWithOther(clip);
        }
    };

    // ────────────────────────────────────── 만들기

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Dos.applyTheme(true);               // 동영상 앱 — OLED 검정 + 시안/앰버
        Window w = getWindow();
        w.setStatusBarColor(Dos.BG);
        w.setNavigationBarColor(Dos.BG);

        thumbs = new Thumbs(Dos.dp(this, VideoList.THUMB_W_DP), Dos.dp(this, VideoList.THUMB_H_DP));
        buildUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** 지금 화면 위에 도스 창을 얹는 판. */
    private FrameLayout dialogHost() {
        return overlay;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Dos.BG);

        listScreen = new LinearLayout(this);
        listScreen.setOrientation(LinearLayout.VERTICAL);
        listScreen.setBackgroundColor(Dos.BG);
        listScreen.setPadding(Dos.dp(this, 2), Dos.dp(this, 2), Dos.dp(this, 2), Dos.dp(this, 2));

        listScreen.addView(buildTitleRow(), new LinearLayout.LayoutParams(-1, Dos.dp(this, 34)));
        listScreen.addView(buildNavRow(), new LinearLayout.LayoutParams(-1, -2));
        listScreen.addView(buildPermRow(), new LinearLayout.LayoutParams(-1, -2));

        list = new VideoListView(this, thumbs, listListener);
        listScreen.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
        // v1.1.0 — 화면 크기가 정해질 때마다 두뇌가 목록 배치(열·줄 높이)를 정해 준다
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                applyListLayout();
            }
        });

        statusLabel = Dos.label(this, "", Dos.PALE, 10.5f);
        statusLabel.setSingleLine(false);
        statusLabel.setMaxLines(2);
        statusLabel.setEllipsize(TextUtils.TruncateAt.END);
        statusLabel.setPadding(Dos.dp(this, 5), Dos.dp(this, 3), Dos.dp(this, 5), Dos.dp(this, 3));
        statusLabel.setBackground(Dos.box(this, Dos.DIM, Dos.BG, 1f));
        listScreen.addView(statusLabel, new LinearLayout.LayoutParams(-1, -2));

        root.addView(listScreen, new FrameLayout.LayoutParams(-1, -1));

        overlay = new FrameLayout(this);
        overlay.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        setMsg("MyVideo v" + VERSION_NAME + " — 기기 안 동영상을 찾습니다…");
    }

    private View buildTitleRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Dos.box(this, Dos.CYAN, Dos.BG, 1f));
        row.setPadding(Dos.dp(this, 5), 0, Dos.dp(this, 3), 0);

        titleLabel = Dos.label(this, "▶ MyVideo v" + VERSION_NAME, Dos.YELLOW, 12.5f);
        titleLabel.setGravity(Gravity.CENTER_VERTICAL);
        titleLabel.setSingleLine(true);
        titleLabel.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(titleLabel, new LinearLayout.LayoutParams(0, -1, 1f));

        updateKey = Dos.label(this, "[업데이트]", Dos.YELLOW, 10.5f);
        updateKey.setGravity(Gravity.CENTER);
        updateKey.setSingleLine(true);
        updateKey.setPadding(Dos.dp(this, 6), 0, Dos.dp(this, 6), 0);
        updateKey.setBackground(Dos.box(this, Dos.YELLOW, Dos.BG, 1f));
        updateKey.setClickable(true);
        updateKey.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                checkUpdate();
            }
        });
        row.addView(updateKey, new LinearLayout.LayoutParams(-2, Dos.dp(this, 26)));
        return row;
    }

    private View buildNavRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Dos.dp(this, 3), Dos.dp(this, 3), Dos.dp(this, 3), Dos.dp(this, 3));

        backKey = Dos.keySmall(this, "[.. 상위]", new Runnable() {
            public void run() {
                folderPath = null;
                render();
            }
        });
        backKey.setVisibility(View.GONE);
        row.addView(backKey, keyLp());

        recentKey = Dos.toggle(this, "[최근 동영상]", true, new Runnable() {
            public void run() {
                viewMode = VideoListView.MODE_RECENT;
                folderPath = null;
                query = "";
                render();
            }
        });
        row.addView(recentKey, keyLp());

        folderKey = Dos.toggle(this, "[폴더별]", false, new Runnable() {
            public void run() {
                viewMode = VideoListView.MODE_FOLDERS;
                folderPath = null;
                query = "";
                render();
            }
        });
        row.addView(folderKey, keyLp());

        findKey = Dos.keySmall(this, "[찾기]", new Runnable() {
            public void run() {
                find();
            }
        });
        row.addView(findKey, keyLp());

        View spacer = new View(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        countLabel = Dos.label(this, "", Dos.PALE, 10.5f);
        countLabel.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        countLabel.setSingleLine(true);
        // 높이는 wrap_content — wrap_content 인 줄 안에서 match_parent 를 쓰면 0px 로 잴 수 있다.
        row.addView(countLabel, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private View buildPermRow() {
        permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        permRow.setGravity(Gravity.CENTER_VERTICAL);
        permRow.setPadding(Dos.dp(this, 3), 0, Dos.dp(this, 3), Dos.dp(this, 3));
        permRow.setVisibility(View.GONE);

        permMsg = Dos.label(this, "", Dos.YELLOW, 10.5f);
        permMsg.setSingleLine(false);
        permMsg.setMaxLines(2);
        permRow.addView(permMsg, new LinearLayout.LayoutParams(0, -2, 1f));

        permKey = Dos.keySmall(this, "[권한 허용]", new Runnable() {
            public void run() {
                requestMediaPermissions();
            }
        });
        permRow.addView(permKey, keyLp());
        return permRow;
    }

    private LinearLayout.LayoutParams keyLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.rightMargin = Dos.dp(this, 4);
        return p;
    }

    // ────────────────────────────────────── 열린 인텐트 (다른 앱에서 열기)

    /**
     * 앱이 시작되거나 다른 앱이 `ACTION_VIEW` 로 부를 때 — 동영상이 넘어왔으면 목록 없이 바로 재생한다.
     * 넘어온 동영상의 폴더에 다른 동영상이 있으면 그 목록 전체로 ◀ ▶ 가 이어진다(순번 유지).
     */
    private void handleIntent(Intent intent) {
        Uri data = intent == null ? null : intent.getData();
        String action = intent == null ? null : intent.getAction();
        if (data == null || action == null || !Intent.ACTION_VIEW.equals(action)) {
            // 앱 아이콘으로 다시 열었다 — 다른 앱에서 연 상태였다면 목록으로 돌아온다.
            external = false;
            if (player != null) {
                player.close();
                player = null;
            }
            if (listScreen != null) listScreen.setVisibility(View.VISIBLE);
            if (hasMediaPermission()) loadList();
            else askPermissionsIfNeeded();
            return;
        }
        external = true;
        final Clip target = MediaQuery.one(getContentResolver(), data);
        if (target == null) {
            external = false;
            setMsg("넘어온 동영상 주소를 읽지 못했습니다");
            if (hasMediaPermission()) loadList();
            else askPermissionsIfNeeded();
            return;
        }
        setMsg("넘어온 동영상을 여는 중… " + target.name);
        new Thread(new Runnable() {
            public void run() {
                final ArrayList<Clip> sib = MediaQuery.siblings(getContentResolver(), target);
                runOnUiThread(new Runnable() {
                    public void run() {
                        shown = sib;
                        int at = VideoCatalog.indexOf(sib, target);
                        hideListForPlayer();
                        openPlayer(sib, at < 0 ? 0 : at);
                    }
                });
            }
        }, "myvideo-open-intent").start();
    }

    private void hideListForPlayer() {
        if (listScreen != null) listScreen.setVisibility(View.GONE);
    }

    // ────────────────────────────────────── 권한

    /** MediaStore 를 읽을 수 있는가. */
    private boolean hasMediaPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
            // Android 14 — '선택한 사진·동영상만' 도 읽을 수는 있다
            return Build.VERSION.SDK_INT >= 34
                    && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 전체 동영상을 볼 수 있는가 (Android 14 의 '선택한 항목만' 이 아닌지). */
    private boolean hasFullPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private String[] neededPermissions() {
        if (Build.VERSION.SDK_INT >= 34) {
            return new String[]{
                    Manifest.permission.READ_MEDIA_VIDEO,
                    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            };
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{Manifest.permission.READ_MEDIA_VIDEO};
        }
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    private void askPermissionsIfNeeded() {
        if (hasMediaPermission()) {
            loadList();
            return;
        }
        permRow.setVisibility(View.VISIBLE);
        permMsg.setText("동영상을 보려면 기기 동영상 접근을 허용해야 합니다.");
        permKey.setText("[권한 허용]");
        if (!askedOnce) {
            askedOnce = true;
            requestMediaPermissions();
        }
    }

    private void requestMediaPermissions() {
        try {
            requestPermissions(neededPermissions(), REQ_MEDIA);
        } catch (RuntimeException e) {
            setMsg("권한을 요청하지 못했습니다 — 설정 > 앱 > MyVideo > 권한에서 허용해 주세요");
            openAppSettings();
        }
    }

    private void openAppSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_MEDIA) return;
        if (hasMediaPermission()) {
            permRow.setVisibility(View.GONE);
            if (hasFullPermission()) {
                setMsg("동영상 접근이 허용되었습니다");
            } else {
                setMsg("선택한 동영상만 보입니다 — [전체 허용] 을 누르면 모든 동영상이 보입니다");
                permRow.setVisibility(View.VISIBLE);
                permMsg.setText("지금은 직접 고른 동영상만 보입니다.");
                permKey.setText("[전체 허용]");
            }
            loadList();
            return;
        }
        permRow.setVisibility(View.VISIBLE);
        permMsg.setText("동영상 접근이 꺼져 있습니다. 설정에서 허용하면 목록이 나타납니다.");
        permKey.setText("[설정 열기]");
        permKey.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openAppSettings();
            }
        });
        setMsg("동영상 접근 권한이 없습니다 — [설정 열기] 로 허용해 주세요");
        list.setEmptyText("동영상 접근 권한이 없습니다");
        list.setFootnote("설정 > 앱 > MyVideo > 권한 > 동영상");
    }

    // ────────────────────────────────────── 목록 읽기

    private void loadList() {
        if (loading) return;
        loading = true;
        setMsg("동영상 목록을 읽는 중…");
        new Thread(new Runnable() {
            public void run() {
                final ArrayList<Clip> got = MediaQuery.all(getContentResolver());
                final ArrayList<Clip> sorted = VideoCatalog.sortRecent(got);
                final ArrayList<VideoCatalog.Folder> folds = VideoCatalog.folders(sorted);
                runOnUiThread(new Runnable() {
                    public void run() {
                        loading = false;
                        allRecent.clear();
                        allRecent.addAll(sorted);
                        folders = folds;
                        loadedMessage = sorted.isEmpty()
                                ? "기기에 동영상이 없습니다"
                                : "동영상 " + sorted.size() + "개 · "
                                + MyVideoCore.size(VideoCatalog.totalSize(sorted));
                        render();
                    }
                });
            }
        }, "myvideo-scan").start();
    }

    /** 폴더·찾기·보기 상태에 맞춰 목록을 다시 그린다. */
    private void render() {
        if (list == null) return;
        boolean inFolder = folderPath != null && viewMode == VideoListView.MODE_FOLDERS;
        backKey.setVisibility(inFolder ? View.VISIBLE : View.GONE);
        recentKey.setVisibility(inFolder ? View.GONE : View.VISIBLE);
        folderKey.setVisibility(inFolder ? View.GONE : View.VISIBLE);

        styleToggle(recentKey, !inFolder && viewMode == VideoListView.MODE_RECENT);
        styleToggle(folderKey, !inFolder && viewMode == VideoListView.MODE_FOLDERS);
        findKey.setText(query.isEmpty() ? "[찾기]" : "[찾기 해제]");

        list.setEmptyText(hasMediaPermission() ? "동영상이 없습니다" : "동영상 접근 권한이 없습니다");
        list.setFootnote(hasMediaPermission()
                ? "다른 앱에서 연 동영상도 이 목록 순서로 이어집니다"
                : "설정 > 앱 > MyVideo > 권한 > 동영상");

        if (inFolder) {
            ArrayList<Clip> f = VideoCatalog.inFolder(allRecent, folderPath);
            shown = f;
            list.setClips(f);
            String name = folderPath.isEmpty() ? "기타" : folderPath.substring(folderPath.lastIndexOf('/') + 1);
            countLabel.setText(name + " · " + f.size() + "개");
            setMsg(name + " — 동영상 " + f.size() + "개 · " + MyVideoCore.size(VideoCatalog.totalSize(f)));
            return;
        }

        if (viewMode == VideoListView.MODE_FOLDERS) {
            shown = new ArrayList<Clip>();
            list.setFolders(folders);
            countLabel.setText("폴더 " + folders.size() + "개");
            setMsg(loadedMessage.isEmpty() ? "폴더별 보기" : loadedMessage + " · 폴더 " + folders.size() + "개");
            return;
        }

        ArrayList<Clip> base = allRecent;
        String note = "";
        if (!query.isEmpty()) {
            // v1.1.0 — 찾기도 두뇌(brain)가 조율한다: "10분", "큰", "mp4", "이번주" 같은 말을
            // 거르기·정렬로 바꾼다. 두뇌가 없으면 예전처럼 이름으로 거른다.
            base = searchByBrain(allRecent, query);
            note = brainNote;
        }
        shown = base;
        list.setClips(base);
        countLabel.setText(base.size() + "개");
        if (query.isEmpty()) {
            setMsg(loadedMessage.isEmpty() ? "동영상을 찾지 못했습니다" : loadedMessage
                    + (hasFullPermission() ? "" : " · 선택한 동영상만"));
        } else {
            setMsg("찾기 \"" + query + "\"" + (note.isEmpty() ? "" : " (" + note + ")")
                    + " — " + base.size() + "개");
        }
    }

    /** 두뇌가 마지막 찾기에 붙인 설명("10분 이상 · 큰 것부터"). */
    private String brainNote = "";

    /**
     * 찾기 — 두뇌에게 물어 거르고 정렬한다.
     *
     * 두뇌가 없거나 아무것도 못 고르면 예전의 이름 찾기로 조용히 넘어간다(화면이 비지 않게).
     */
    private ArrayList<Clip> searchByBrain(ArrayList<Clip> all, String text) {
        brainNote = "";
        int n = all.size();
        if (n == 0) return new ArrayList<Clip>();
        String[] names = new String[n];
        long[] sizes = new long[n];
        long[] times = new long[n];
        long[] durs = new long[n];
        String[] exts = new String[n];
        for (int i = 0; i < n; i++) {
            Clip c = all.get(i);
            names[i] = c.name;
            sizes[i] = c.size;
            times[i] = c.mtime;
            durs[i] = c.durationMs;
            exts[i] = c.ext();
        }
        int[] keep = RustEngineNative.query(text, names, sizes, times, durs, exts);
        if (keep == null) {
            return VideoCatalog.filter(all, text);
        }
        ArrayList<Clip> out = new ArrayList<Clip>();
        for (int i : keep) {
            if (i >= 0 && i < n) out.add(all.get(i));
        }
        brainNote = RustEngineNative.queryNote(text, names, sizes, times, durs, exts);
        return out;
    }

    /**
     * v1.1.0 — 두뇌가 정한 목록 배치(열 수·줄 높이)를 적용한다.
     * 넓은 화면(폴드 펼침·태블릿)에서만 두 열이 되고, 폰에서는 예전 그대로 한 열이다.
     */
    private void applyListLayout() {
        if (list == null) return;
        int w = list.getWidth();
        int h = list.getHeight();
        if (w <= 0 || h <= 0) return;
        String line = RustEngineNative.layout(0, w, h, getResources().getDisplayMetrics().density);
        if (line.isEmpty()) return;
        VideoList.setMetrics(RustEngineNative.kvi(line, "cols", 1),
                RustEngineNative.kvf(line, "row", VideoList.ROW_DP));
    }

    /** 보기 전환 단추를 켜짐/꺼짐 모양으로. */
    private void styleToggle(TextView t, boolean on) {
        if (t == null) return;
        t.setTextColor(on ? Dos.BLACK : Dos.YELLOW);
        t.setBackground(on ? Dos.solid(Dos.YELLOW) : Dos.box(this, Dos.YELLOW, Dos.BG, 1f));
    }

    /** 이름 찾기 — 도스 입력 창. */
    private void find() {
        if (!query.isEmpty()) {
            query = "";
            render();
            return;
        }
        dialog = DosDialog.show(this, dialogHost(), "동영상 찾기 — 이름의 일부",
                new String[]{"이름에 들어 있는 글자를 적으세요 (대소문자 무시).", "빈 칸으로 두면 모두 보입니다."},
                query, new String[]{"찾기", "취소"}, new DosDialog.OnResult() {
                    @Override
                    public void onChoose(int index, String input) {
                        dialog = null;
                        if (index != 0) return;
                        query = input == null ? "" : input.trim();
                        if (viewMode == VideoListView.MODE_FOLDERS) {
                            viewMode = VideoListView.MODE_RECENT;
                            folderPath = null;
                        }
                        render();
                    }
                });
    }

    private int shownSize() {
        return shown == null ? 0 : shown.size();
    }

    // ────────────────────────────────────── 플레이어

    /** 목록의 index 번째 동영상부터 플레이어를 연다 (그 목록 순서대로 ◀ ▶). */
    private void openPlayer(ArrayList<Clip> list, int index) {
        if (list == null || list.isEmpty()) {
            setMsg("재생할 동영상이 없습니다");
            return;
        }
        if (player != null && player.isShowing()) return;
        shown = list;
        Clip[] arr = list.toArray(new Clip[0]);
        listScreen.setVisibility(View.GONE);
        player = VideoPlayer.open(this, overlay, arr, index, playerListener);
    }

    /** 플레이어를 닫고 목록으로 돌아온다 (겹침 판만 걷어 낸다). */
    private void closePlayer() {
        if (player != null) {
            player.close();
            player = null;
        }
        if (!external) listScreen.setVisibility(View.VISIBLE);
    }

    /** 재생 오류 — 그 동영상을 다룰 수 있는 다른 앱으로 넘긴다(우리 앱은 빼고 고른다). */
    private void openWithOther(Clip clip) {
        if (clip == null || clip.uri.isEmpty()) return;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse(clip.uri), MediaNames.mimeOf(clip.name));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "다른 앱으로 열기"));
        } catch (ActivityNotFoundException e) {
            setMsg("이 동영상을 열 수 있는 다른 앱이 없습니다");
        } catch (RuntimeException e) {
            setMsg("다른 앱을 열지 못했습니다: " + e.getMessage());
        }
    }

    @Override
    public void onBackPressed() {
        if (dialog != null && dialog.isShowing()) {
            dialog.dismiss();
            dialog = null;
            return;
        }
        if (player != null && player.isShowing()) {
            player.back();          // 잠금이면 먼저 풀고, 아니면 닫는다(→ onClose)
            return;
        }
        if (folderPath != null) {
            folderPath = null;
            render();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            onBackPressed();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        retryPendingInstall();
        // 설정에서 권한을 켜고 돌아왔으면 목록을 이어서 읽는다.
        if (!external && !loading && allRecent.isEmpty() && hasMediaPermission()) {
            permRow.setVisibility(View.GONE);
            loadList();
        }
    }

    @Override
    protected void onDestroy() {
        if (thumbs != null) thumbs.shutdown();
        super.onDestroy();
    }

    /** 상태줄 글자. */
    private void setMsg(String s) {
        if (statusLabel != null) statusLabel.setText(s == null ? "" : s);
    }

    // ────────────────────────────────────── 버전·업데이트 확인

    /**
     * [업데이트] — GitHub 최신 릴리스(`releases/latest`)를 백그라운드에서 물어 지금 버전과 숫자로 견준다.
     *   · 최신 이하    → "최신 버전입니다 (v1.0.0)" 안내 창
     *   · 더 높은 버전 → 새 버전명·변경 요약 일부 + [설치] / [취소]
     *   · 연결 실패    → 크래시 없이 안내 창(직접 받을 주소까지)
     */
    private void checkUpdate() {
        if (updateBusy) {
            setMsg("업데이트 확인 중입니다…");
            return;
        }
        updateBusy = true;
        if (updateKey != null) updateKey.setText("[확인 중]");
        setMsg("업데이트 확인 중 — GitHub " + AppUpdate.PAGE);
        new Thread(new Runnable() {
            public void run() {
                String json = null;
                String err = null;
                HttpURLConnection conn = null;
                InputStream in = null;
                try {
                    conn = (HttpURLConnection) new URL(AppUpdate.API).openConnection();
                    conn.setConnectTimeout(AppUpdate.TIMEOUT_MS);
                    conn.setReadTimeout(AppUpdate.TIMEOUT_MS);
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "MyVideo-Android");
                    int code = conn.getResponseCode();
                    if (code == 200) {
                        in = conn.getInputStream();
                        json = readAll(in);
                    } else if (code == 404) {
                        err = "아직 공개된 릴리스가 없습니다";
                    } else {
                        err = "GitHub 응답 " + code;
                    }
                } catch (IOException e) {
                    err = "인터넷에 연결하지 못했습니다";
                } catch (RuntimeException e) {
                    err = "인터넷에 연결하지 못했습니다";
                } finally {
                    closeQuietly(in);
                    if (conn != null) conn.disconnect();
                }
                final String body = json;
                final String fail = err;
                runOnUiThread(new Runnable() {
                    public void run() {
                        updateBusy = false;
                        if (updateKey != null) updateKey.setText("[업데이트]");
                        AppUpdate.Release rel = AppUpdate.parse(body);
                        if (rel == null) {
                            String why = fail != null ? fail : "릴리스 정보를 읽지 못했습니다";
                            setMsg("업데이트 확인 실패 — " + why);
                            problemDialog("업데이트 확인 실패", why);
                            return;
                        }
                        if (!AppUpdate.isNewer(rel.tag, VERSION_NAME)) {
                            setMsg("최신 버전입니다 (v" + VERSION_NAME + ")");
                            dialog = DosDialog.show(MainActivity.this, dialogHost(), "업데이트 확인",
                                    new String[]{
                                            "지금 버전: v" + VERSION_NAME,
                                            "GitHub 최신 버전: " + rel.tagV(),
                                            "새 버전이 없습니다.",
                                    }, null, new String[]{"확인"}, new DosDialog.OnResult() {
                                        public void onChoose(int index, String input) {
                                            dialog = null;
                                        }
                                    });
                            return;
                        }
                        askUpdate(rel);
                    }
                });
            }
        }, "myvideo-update-check").start();
    }

    /** 새 버전이 있을 때 — 버전명과 변경 요약 일부, [설치] / [취소]. */
    private void askUpdate(final AppUpdate.Release rel) {
        setMsg("새 버전이 있습니다 — " + rel.tagV() + " (지금 v" + VERSION_NAME + ")");
        String[] notes = AppUpdate.noteLines(rel.notes, 4, 44);
        ArrayList<String> lines = new ArrayList<String>();
        lines.add("지금 버전: v" + VERSION_NAME);
        lines.add("새 버전: " + rel.tagV() + (rel.name.isEmpty() ? "" : " — " + rel.name));
        if (notes.length > 0) {
            lines.add("");
            for (String n : notes) lines.add("· " + n);
        }
        lines.add("");
        lines.add(rel.apkUrl == null
                ? "이 릴리스에 APK 파일이 없습니다. 직접 받아 주세요:"
                : "지금 내려받아 설치기를 열까요?");
        if (rel.apkUrl == null) lines.add(AppUpdate.PAGE);
        String[] buttons = rel.apkUrl == null ? new String[]{"확인"} : new String[]{"설치", "취소"};
        dialog = DosDialog.show(this, dialogHost(), "업데이트 — " + rel.tagV(),
                lines.toArray(new String[0]), null, buttons, new DosDialog.OnResult() {
                    public void onChoose(int index, String input) {
                        dialog = null;
                        if (rel.apkUrl == null) {
                            setMsg("릴리스에 APK 파일이 없습니다 — " + AppUpdate.PAGE);
                            return;
                        }
                        if (index == 0) downloadUpdate(rel);
                        else setMsg("업데이트를 취소했습니다 (지금 v" + VERSION_NAME + ")");
                    }
                });
    }

    /** [설치] — `.apk` 를 앱 캐시 폴더에 내려받아 설치기로 넘긴다. */
    private void downloadUpdate(final AppUpdate.Release rel) {
        if (rel.apkUrl == null) {
            setMsg("릴리스에 APK 파일이 없습니다 — " + AppUpdate.PAGE);
            return;
        }
        final File dir = new File(getCacheDir(), "update");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            setMsg("업데이트를 둘 폴더를 만들지 못했습니다");
            return;
        }
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                if (f != null && f.isFile()) f.delete();
            }
        }
        final File out = new File(dir, AppUpdate.fileName(rel.apkUrl));
        setMsg("업데이트 내려받는 중…  " + rel.tagV());
        new Thread(new Runnable() {
            public void run() {
                String err = null;
                HttpURLConnection conn = null;
                InputStream in = null;
                FileOutputStream fos = null;
                try {
                    conn = (HttpURLConnection) new URL(rel.apkUrl).openConnection();
                    conn.setConnectTimeout(AppUpdate.TIMEOUT_MS);
                    conn.setReadTimeout(AppUpdate.TIMEOUT_MS);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("Accept", "application/octet-stream");
                    conn.setRequestProperty("User-Agent", "MyVideo-Android");
                    int code = conn.getResponseCode();
                    if (code != 200) throw new IOException("GitHub 응답 " + code);
                    long total = conn.getContentLength();
                    in = new BufferedInputStream(conn.getInputStream(), 16384);
                    fos = new FileOutputStream(out);
                    byte[] buf = new byte[16384];
                    long done = 0;
                    int shownPct = -1;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100L / total) : -1;
                        if (pct >= 0 && pct >= shownPct + 10) {
                            shownPct = pct;
                            progress(pct, done);
                        }
                    }
                    fos.flush();
                } catch (IOException e) {
                    err = e.getMessage() == null ? "내려받기 실패" : "내려받기 실패 — " + e.getMessage();
                } catch (RuntimeException e) {
                    err = "내려받기 실패";
                } finally {
                    closeQuietly(fos);
                    closeQuietly(in);
                    if (conn != null) conn.disconnect();
                }
                final String fail = err;
                final long size = out.length();
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (fail != null || size <= 0) {
                            out.delete();
                            String why = fail != null ? fail : "내려받은 파일이 비었습니다";
                            setMsg(why + " — 직접 받기: " + AppUpdate.PAGE);
                            problemDialog("업데이트 내려받기 실패", why);
                            return;
                        }
                        setMsg("내려받았습니다 (" + MyVideoCore.size(size) + ") — 설치기를 엽니다");
                        installApk(out.getAbsolutePath());
                    }
                });
            }
        }, "myvideo-update-download").start();
    }

    private void progress(final int pct, final long done) {
        runOnUiThread(new Runnable() {
            public void run() {
                setMsg("업데이트 내려받는 중… " + pct + "%  (" + MyVideoCore.size(done) + ")");
            }
        });
    }

    private void problemDialog(String title, String why) {
        dialog = DosDialog.show(this, dialogHost(), title,
                new String[]{
                        why,
                        "인터넷 연결을 확인한 뒤 [업데이트]를 다시 눌러 주세요.",
                        "직접 받기: " + AppUpdate.PAGE,
                }, null, new String[]{"확인"}, new DosDialog.OnResult() {
                    public void onChoose(int index, String input) {
                        dialog = null;
                    }
                });
    }

    /** `.apk` 설치 — 출처를 알 수 없는 앱 설치가 꺼져 있으면 먼저 안내하고 설정에 다녀온다. */
    private void installApk(final String path) {
        File f = new File(path);
        if (!f.exists() || f.isDirectory()) {
            setMsg("설치 파일이 없습니다: " + path);
            return;
        }
        if (!Files.unknownSourcesAllowed(this)) {
            pendingInstall = path;
            setMsg("APK 설치 — 설정에서 '출처를 알 수 없는 앱 설치'를 켜 주세요");
            dialog = DosDialog.show(this, dialogHost(), "APK 설치 — 먼저 허용",
                    new String[]{
                            "이 기기에서는 MyVideo 에게 '출처를 알 수 없는 앱 설치'를 허용해야 합니다.",
                            "설정에서 MyVideo 스위치를 켜고 뒤로 오면 설치를 바로 이어 갑니다.",
                            "설치 파일: " + Files.nameOf(path),
                            "용량: " + MyVideoCore.size(f.length()),
                    }, null, new String[]{"설정 열기", "취소"}, new DosDialog.OnResult() {
                        public void onChoose(int index, String input) {
                            dialog = null;
                            if (index != 0) {
                                pendingInstall = null;
                                awaitingInstallReturn = false;
                                setMsg("설치를 취소했습니다");
                                return;
                            }
                            awaitingInstallReturn = Files.openUnknownSourcesSettings(MainActivity.this);
                            if (!awaitingInstallReturn) {
                                pendingInstall = null;
                                setMsg("설정 화면을 열 수 없습니다 — 설정 > 앱 > MyVideo > 출처를 알 수 없는 앱 설치");
                            }
                        }
                    });
            return;
        }
        startInstall(path);
    }

    private void startInstall(String path) {
        if (!Files.isFile(path)) {
            setMsg("설치 파일이 없습니다: " + path);
            return;
        }
        Intent i = Files.installIntent(path);
        try {
            startActivity(i);
            setMsg("패키지 설치기로 넘겼습니다 — " + Files.nameOf(path));
        } catch (ActivityNotFoundException e) {
            setMsg("패키지 설치기를 찾지 못했습니다");
        } catch (RuntimeException e) {
            setMsg("설치기를 열지 못했습니다: " + e.getMessage());
        }
    }

    /** 설정에서 돌아왔을 때 — 허용이 켜졌으면 멈춰 둔 설치를 이어 간다. */
    private void retryPendingInstall() {
        if (pendingInstall == null || !awaitingInstallReturn) return;
        awaitingInstallReturn = false;
        if (!Files.unknownSourcesAllowed(this)) {
            pendingInstall = null;
            setMsg("'출처를 알 수 없는 앱 설치'가 꺼져 있어 설치를 멈췄습니다 — 다시 누르면 안내합니다");
            return;
        }
        String p = pendingInstall;
        pendingInstall = null;
        startInstall(p);
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bo.size() + n > 4 * 1024 * 1024) throw new IOException("응답이 너무 큽니다");
            bo.write(buf, 0, n);
        }
        return bo.toString("UTF-8");
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }
}
