package com.hsh.myvideo;

/**
 * {@link AppUpdate} 단위 시험 — 버전 견주기와 GitHub 릴리스 JSON 읽기.
 * JVM 에서 그대로 돈다(안드로이드 없음).
 */
public class AppUpdateTest {

    static int pass = 0;
    static int fail = 0;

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

    /** HSH88888/myvideo-player 가 실제로 주는 모양 — 이스케이프된 줄바꿈·유니코드·여러 자산. */
    static final String REAL = "{"
            + "\"url\":\"https://api.github.com/repos/HSH88888/myvideo-player/releases/1\","
            + "\"assets_url\":\"https://api.github.com/repos/HSH88888/myvideo-player/releases/1/assets\","
            + "\"upload_url\":\"https://uploads.github.com/repos/x/releases/1/assets{?name,label}\","
            + "\"html_url\":\"https://github.com/HSH88888/myvideo-player/releases/tag/v1.0.0\","
            + "\"id\":1234567,"
            + "\"author\":{\"login\":\"HSH88888\",\"id\":99,\"name\":\"황세환\",\"type\":\"User\"},"
            + "\"tag_name\":\"v1.0.0\","
            + "\"target_commitish\":\"main\","
            + "\"name\":\"MyVideo Player v1.0.0 — 첫 릴리스\","
            + "\"draft\":false,"
            + "\"prerelease\":false,"
            + "\"created_at\":\"2026-12-15T00:10:00Z\","
            + "\"body\":\"### v1.0.0 에서 바뀐 것\\n\\n- MDIR 동영상 플레이어 그대로\\n- \\uD55C\\uAE00 \\uC774\\uC2A4\\uCF00\\uC774\\uD504\\n\\n## 내려받기\\n`myvideo-player-1.0.0.apk`\\n\","
            + "\"assets\":["
            + "{\"url\":\"https://api.github.com/repos/x/releases/assets/1\","
            + "\"name\":\"myvideo-player-1.0.0.apk\",\"content_type\":\"application/vnd.android.package-archive\","
            + "\"size\":476007,\"download_count\":3,"
            + "\"browser_download_url\":\"https://github.com/HSH88888/myvideo-player/releases/download/v1.0.0/myvideo-player-1.0.0.apk\"}"
            + "]}";

    public static void main(String[] args) {
        System.out.println("[AppUpdate — 릴리스 JSON 읽기]");

        AppUpdate.Release r = AppUpdate.parse(REAL);
        eq("parse null 아님", true, r != null);
        eq("tag", "v1.0.0", r == null ? null : r.tag);
        eq("name", "MyVideo Player v1.0.0 — 첫 릴리스", r == null ? null : r.name);
        eq("apk 주소", "https://github.com/HSH88888/myvideo-player/releases/download/v1.0.0/myvideo-player-1.0.0.apk",
                r == null ? null : r.apkUrl);
        eq("본문 이스케이프 풀기(첫 줄)", "### v1.0.0 에서 바뀐 것",
                r == null ? null : r.notes.split("\n")[0]);
        eq("본문 \\u 이스케이프", true, r != null && r.notes.contains("한글 이스케이프"));
        eq("tagV", "v1.0.0", r == null ? null : r.tagV());

        eq("JSON 아님 → null", null, AppUpdate.parse("릴리스가 없습니다"));
        eq("null → null", null, AppUpdate.parse(null));
        eq("tag_name 없음 → null", null, AppUpdate.parse("{\"name\":\"MyVideo\"}"));
        eq("빈 태그 → null", null, AppUpdate.parse("{\"tag_name\":\"  \"}"));

        AppUpdate.Release noV = AppUpdate.parse("{\"tag_name\":\"1.0.1\",\"name\":\"MyVideo\"}");
        eq("v 없는 태그 그대로", "1.0.1", noV == null ? null : noV.tag);
        eq("v 없는 태그에 v 붙이기", "v1.0.1", noV == null ? null : noV.tagV());
        eq("name 없으면 빈 문자열", "", AppUpdate.parse("{\"tag_name\":\"1.0.1\"}").name);
        eq("name 그대로", "MyVideo", noV == null ? null : noV.name);
        eq("assets 없으면 apk 주소 null", null, noV == null ? null : noV.apkUrl);

        System.out.println("[AppUpdate — 자산 고르기 (.apk 만)]");
        String twoAssets = "{\"tag_name\":\"v1.0.1\",\"assets\":["
                + "{\"name\":\"source.zip\",\"browser_download_url\":\"https://x/source.zip\"},"
                + "{\"name\":\"myvideo-player-1.0.1.apk\",\"browser_download_url\":\"https://x/myvideo-player-1.0.1.apk\"},"
                + "{\"name\":\"notes.txt\",\"browser_download_url\":\"https://x/notes.txt\"}]}";
        eq(".apk 자산 고르기", "https://x/myvideo-player-1.0.1.apk", AppUpdate.parse(twoAssets).apkUrl);
        eq("질의 문자열 붙은 .apk", "https://x/a.apk?download=1",
                AppUpdate.parse("{\"tag_name\":\"v1\",\"assets\":[{\"browser_download_url\":\"https://x/a.apk?download=1\"}]}").apkUrl);
        eq("apk 자산 없으면 null", null,
                AppUpdate.parse("{\"tag_name\":\"v1\",\"assets\":[{\"browser_download_url\":\"https://x/a.zip\"}]}").apkUrl);
        eq("isApk 대문자", true, AppUpdate.isApk("https://x/A.APK"));
        eq("isApk zip", false, AppUpdate.isApk("https://x/a.zip"));
        eq("isApk null", false, AppUpdate.isApk(null));

        System.out.println("[AppUpdate — 파일 이름]");
        eq("파일 이름", "myvideo-player-1.0.0.apk",
                AppUpdate.fileName("https://github.com/x/releases/download/v1.0.0/myvideo-player-1.0.0.apk"));
        eq("질의 문자열 떼기", "a.apk", AppUpdate.fileName("https://x/a.apk?token=1"));
        eq("이상한 글자 걸러 내기", "a2Fb.apk", AppUpdate.fileName("https://x/a%2Fb.apk"));
        eq("이름 없음 → update.apk", "update.apk", AppUpdate.fileName(null));
        eq("확장자 없으면 .apk 붙이기", "apk.apk", AppUpdate.fileName("https://x/apk"));

        System.out.println("[AppUpdate — 버전 견주기]");
        eq("v1.0.1 > 1.0.0", true, AppUpdate.compare("v1.0.1", "1.0.0") > 0);
        eq("1.0.0 < v1.0.1", true, AppUpdate.compare("1.0.0", "v1.0.1") < 0);
        eq("같은 버전(접두사 무시)", 0, AppUpdate.compare("1.0.0", "v1.0.0"));
        eq("1.0.10 > 1.0.9 (숫자 비교)", true, AppUpdate.compare("1.0.10", "1.0.9") > 0);
        eq("1.1.0 > 1.0.99", true, AppUpdate.compare("1.1.0", "1.0.99") > 0);
        eq("1.0 == 1.0.0", 0, AppUpdate.compare("1.0", "1.0.0"));
        eq("1.0.0.1 > 1.0", true, AppUpdate.compare("1.0.0.1", "1.0") > 0);
        eq("꼬리표 버리기(1.0.0-beta == 1.0.0)", 0, AppUpdate.compare("1.0.0-beta", "v1.0.0"));
        eq("빈 문자열 → 0", 0, AppUpdate.compare("", ""));
        eq("null → 0", 0, AppUpdate.compare(null, null));
        eq("parts v1.0.0", 3, AppUpdate.parts("v1.0.0").length);
        eq("parts 첫 값", 1, AppUpdate.parts("v1.0.0")[0]);
        eq("parts 셋째 값", 0, AppUpdate.parts("v1.0.0")[2]);

        eq("isNewer 새 버전", true, AppUpdate.isNewer("v1.0.1", "v1.0.0"));
        eq("isNewer 같은 버전", false, AppUpdate.isNewer("v1.0.0", "v1.0.0"));
        eq("isNewer 옛 버전", false, AppUpdate.isNewer("v0.9.9", "v1.0.0"));
        eq("isNewer null", false, AppUpdate.isNewer(null, "v1.0.0"));
        eq("isNewer 숫자 아님", false, AppUpdate.isNewer("최신", "v1.0.0"));

        eq("withV 붙이기", "v1.0.0", AppUpdate.withV("1.0.0"));
        eq("withV 그대로", "v1.0.0", AppUpdate.withV("v1.0.0"));
        eq("withV 공백", "v1.0.0", AppUpdate.withV("  1.0.0 "));
        eq("withV null", "", AppUpdate.withV(null));

        System.out.println("[AppUpdate — 본문 → 안내 줄]");
        String[] lines = AppUpdate.noteLines(
                "### v1.0.0 에서 바뀐 것\n\n- MDIR 플레이어 그대로\n* **버전 표시** 추가\n\n## 내려받기\n| 파일 | 크기 |",
                3, 40);
        eq("noteLines 줄 수(최대 3)", 3, lines.length);
        eq("머리표 뗀 첫 줄", "v1.0.0 에서 바뀐 것", lines[0]);
        eq("목록 기호 뗀 줄", "MDIR 플레이어 그대로", lines[1]);
        eq("강조 표시 뗀 줄", "버전 표시 추가", lines[2]);
        eq("빈 본문 → 0줄", 0, AppUpdate.noteLines("", 3, 40).length);
        eq("null 본문 → 0줄", 0, AppUpdate.noteLines(null, 3, 40).length);
        eq("maxLines 0 → 0줄", 0, AppUpdate.noteLines("a\nb", 0, 40).length);
        String[] cut = AppUpdate.noteLines("0123456789012345678901234567890123456789ABCDEF", 1, 10);
        eq("긴 줄 자르기", true, cut.length == 1 && cut[0].endsWith("…") && cut[0].length() == 10);

        System.out.println("── 결과: 통과 " + pass + " · 실패 " + fail);
        if (fail > 0) System.exit(1);
    }
}
