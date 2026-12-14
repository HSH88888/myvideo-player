package com.hsh.myvideo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 버전 표시·업데이트 확인 (v1.0.0) — GitHub 최신 릴리스 JSON 을 읽어 지금 버전과 견준다.
 *
 * 안드로이드에 기대지 않는 순수 계산이라 JVM 단위 시험({@code AppUpdateTest})으로 그대로 검사한다.
 * 실제 접속(HttpURLConnection 8초 타임아웃)·내려받기·설치기 실행은 {@link MainActivity} 가 맡는다.
 *
 *   릴리스 JSON  {"tag_name":"v1.0.0","name":"MyVideo Player v1.0.0","body":"### ...","assets":[
 *                   {"name":"myvideo-player-1.0.0.apk","browser_download_url":"https://…/myvideo-player-1.0.0.apk"}]}
 *   견주기        1.0.1 vs 지금 1.0.0 → 새 버전 있음
 *
 * JSON 은 필요한 문자열만 골라 읽는다 — 안드로이드의 org.json 은
 * JVM 단위 시험에서 쓸 수 없고(android.jar 의 것은 Stub), 릴리스 JSON 은 구조가 늘 같기 때문이다.
 * 문자열 값은 이스케이프(따옴표·역슬래시·줄바꿈·탭·유니코드 등)를 모두 풀어서 돌려준다.
 */
final class AppUpdate {

    /** 최신 릴리스를 물어보는 곳 — GitHub REST API. */
    static final String API = "https://api.github.com/repos/HSH88888/myvideo-player/releases/latest";
    /** 릴리스 목록 페이지 (APK 가 없거나 손으로 받고 싶을 때 안내에 쓴다). */
    static final String PAGE = "https://github.com/HSH88888/myvideo-player/releases/latest";

    /** 접속·읽기 타임아웃 (ms) — 없으면 [업데이트] 가 오래 매달린다. */
    static final int TIMEOUT_MS = 8000;

    private static final String KEY_TAG = "tag_name";
    private static final String KEY_NAME = "name";
    private static final String KEY_BODY = "body";
    private static final String KEY_URL = "browser_download_url";

    private AppUpdate() {
    }

    /** 릴리스 하나 — 태그·이름·변경 요약·설치용 APK 주소. */
    static final class Release {
        /** `v1.0.0` — 태그를 그대로 둔다(없는 `v` 는 {@link #withV} 로 붙인다). */
        final String tag;
        /** 릴리스 제목 (`MyVideo v1.0.0 — …`). 없으면 "". */
        final String name;
        /** 변경 요약 본문(마크다운). 없으면 "". */
        final String notes;
        /** `.apk` 자산의 내려받기 주소. 없으면 null. */
        final String apkUrl;

        Release(String tag, String name, String notes, String apkUrl) {
            this.tag = tag;
            this.name = name == null ? "" : name;
            this.notes = notes == null ? "" : notes;
            this.apkUrl = apkUrl;
        }

        /** `v1.0.0` — 앞의 v 를 붙인 태그. */
        String tagV() {
            return withV(tag);
        }
    }

    /**
     * 릴리스 JSON 을 읽는다. `tag_name` 이 없거나 JSON 이 아니면 null —
     * 부르는 쪽이 "릴리스 정보를 읽지 못했습니다" 로 안내한다.
     */
    static Release parse(String json) {
        if (json == null) return null;
        String tag = string(json, KEY_TAG);
        if (tag == null || tag.trim().isEmpty()) return null;
        return new Release(tag.trim(), string(json, KEY_NAME), string(json, KEY_BODY), apkUrl(json));
    }

    // ────────────────────────────────────────── 버전 견주기

    /**
     * 버전 문자열 → 숫자 조각. 앞의 `v`·`V` 와 조각마다 뒤따르는 글자(`1.0.32-beta` 의 `-beta`)는 버린다.
     * 숫자가 하나도 없으면 빈 배열.
     */
    static int[] parts(String version) {
        if (version == null) return new int[0];
        String v = version.trim();
        while (!v.isEmpty() && (v.charAt(0) == 'v' || v.charAt(0) == 'V')) v = v.substring(1);
        if (v.isEmpty()) return new int[0];
        ArrayList<Integer> nums = new ArrayList<Integer>();
        for (String seg : v.split("\\.")) {
            int i = 0;
            while (i < seg.length() && seg.charAt(i) >= '0' && seg.charAt(i) <= '9') i++;
            if (i == 0) {
                nums.add(0);                     // `x` 같은 조각은 0 으로 본다
                continue;
            }
            try {
                nums.add(Integer.parseInt(seg.substring(0, i)));
            } catch (NumberFormatException e) {
                nums.add(0);                     // 너무 긴 숫자
            }
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < out.length; i++) out[i] = nums.get(i);
        return out;
    }

    /** `a` 가 `b` 보다 새 버전이면 양수, 같으면 0, 옛 버전이면 음수. 짧은 쪽은 0 으로 채운다(`1.0` == `1.0.0`). */
    static int compare(String a, String b) {
        int[] x = parts(a);
        int[] y = parts(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? x[i] : 0;
            int q = i < y.length ? y[i] : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    /** 최신 태그가 지금 버전보다 높은가 — 같거나 낮으면 false(업데이트 없음). */
    static boolean isNewer(String latest, String current) {
        if (latest == null || current == null) return false;
        if (parts(latest).length == 0 || parts(current).length == 0) return false;
        return compare(latest, current) > 0;
    }

    /** `1.0.32` → `v1.0.0` (`v` 가 이미 있으면 그대로). */
    static String withV(String version) {
        if (version == null) return "";
        String v = version.trim();
        if (v.isEmpty()) return "";
        if (v.charAt(0) == 'v' || v.charAt(0) == 'V') return v;
        return "v" + v;
    }

    // ────────────────────────────────────────── 릴리스 본문 → 안내 줄

    /**
     * 변경 요약 본문을 창에 넣을 몇 줄로 줄인다 — 빈 줄은 버리고, 마크다운 머리표(`#`)·
     * 목록 기호(`-`, `*`, `>`)는 떼고, 줄마다 `maxChars` 자를 넘으면 `…` 로 자른다.
     */
    static String[] noteLines(String body, int maxLines, int maxChars) {
        if (body == null || maxLines <= 0) return new String[0];
        List<String> out = new ArrayList<String>();
        for (String raw : body.split("\r?\n")) {
            if (out.size() >= maxLines) break;
            String s = clean(raw);
            if (s.isEmpty()) continue;
            if (maxChars > 0 && s.length() > maxChars) s = s.substring(0, maxChars - 1).trim() + "…";
            out.add(s);
        }
        return out.toArray(new String[0]);
    }

    /** 마크다운 한 줄 → 글자만. 머리표·목록 기호·강조 표시(`**`·`` ` ``)를 뗀다. */
    static String clean(String line) {
        if (line == null) return "";
        String s = line.trim();
        while (!s.isEmpty() && (s.charAt(0) == '#' || s.charAt(0) == '>' || s.charAt(0) == '-'
                || s.charAt(0) == '*' || s.charAt(0) == '+' || s.charAt(0) == '|')) {
            s = s.substring(1).trim();
        }
        s = s.replace("**", "").replace("`", "").replace("<br>", " ");
        return s.trim();
    }

    // ────────────────────────────────────────── JSON 읽기 (필요한 문자열만)

    /** `"key":"값"` 의 첫 문자열 값 (이스케이프를 푼 것). 없거나 문자열이 아니면 null. */
    static String string(String json, String key) {
        int v = topValue(json, key);
        if (v < 0 || v >= json.length() || json.charAt(v) != '"') return null;
        return stringAt(json, v);
    }

    /**
     * **최상위 객체**에서 `"key"` 의 값이 시작하는 위치 — 없으면 -1.
     * 릴리스 JSON 의 `author`·`assets` 안에도 `name` 이 있어서, 안쪽 값을 잘못 집지 않으려면
     * 깊이 1 의 열쇠만 봐야 한다(이 함수가 객체·배열·문자열을 건너뛰며 그렇게 한다).
     */
    static int topValue(String json, String key) {
        if (json == null || key == null || key.isEmpty()) return -1;
        int i = skipSpace(json, 0);
        if (i >= json.length() || json.charAt(i) != '{') return -1;
        i = skipSpace(json, i + 1);
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '}') return -1;
            if (c != '"') return -1;
            int kEnd = stringEnd(json, i);
            if (kEnd < 0) return -1;
            String k = stringAt(json, i);
            i = skipSpace(json, kEnd);
            if (i >= json.length() || json.charAt(i) != ':') return -1;
            i = skipSpace(json, i + 1);
            if (key.equals(k)) return i;
            i = skipValue(json, i);
            if (i < 0) return -1;
            i = skipSpace(json, i);
            if (i < json.length() && json.charAt(i) == ',') i = skipSpace(json, i + 1);
            else return -1;
        }
        return -1;
    }

    /** 값 하나(문자열·숫자·true/false/null·객체·배열)를 건너뛴 위치. 모양이 틀리면 -1. */
    static int skipValue(String json, int i) {
        if (json == null || i < 0 || i >= json.length()) return -1;
        char c = json.charAt(i);
        if (c == '"') return stringEnd(json, i);
        if (c == '{' || c == '[') {
            char open = c;
            char close = c == '{' ? '}' : ']';
            int depth = 0;
            while (i < json.length()) {
                char d = json.charAt(i);
                if (d == '"') {
                    int e = stringEnd(json, i);
                    if (e < 0) return -1;
                    i = e;
                    continue;
                }
                if (d == open) depth++;
                else if (d == close) {
                    depth--;
                    if (depth == 0) return i + 1;
                }
                i++;
            }
            return -1;
        }
        while (i < json.length()) {
            char d = json.charAt(i);
            if (d == ',' || d == '}' || d == ']') return i;
            i++;
        }
        return i;
    }

    /** 여는 따옴표에서 닫는 따옴표 **다음** 위치. 못 찾으면 -1. */
    static int stringEnd(String json, int quote) {
        if (json == null || quote < 0 || quote >= json.length() || json.charAt(quote) != '"') return -1;
        int i = quote + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '"') return i + 1;
            i++;
        }
        return -1;
    }

    /**
     * `assets` 안에서 이름이 `.apk` 로 끝나는 내려받기 주소 하나 — 없으면 null.
     * 주소 끝이 곧 파일 이름이라(`…/myvideo-player-1.0.0.apk`) `.apk` 로 걸러 낸다(질의 문자열은 뗀다).
     */
    static String apkUrl(String json) {
        if (json == null) return null;
        String pat = "\"" + KEY_URL + "\"";
        int i = 0;
        while ((i = json.indexOf(pat, i)) >= 0) {
            int c = skipSpace(json, i + pat.length());
            if (c < json.length() && json.charAt(c) == ':') {
                int v = skipSpace(json, c + 1);
                if (v < json.length() && json.charAt(v) == '"') {
                    String url = stringAt(json, v);
                    if (url != null && isApk(url)) return url;
                }
            }
            i += pat.length();
        }
        return null;
    }

    /** 내려받기 주소가 `.apk` 파일을 가리키는가 (질의·조각은 무시). */
    static boolean isApk(String url) {
        if (url == null) return false;
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int h = u.indexOf('#');
        if (h >= 0) u = u.substring(0, h);
        return u.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    /** 주소의 파일 이름 (`…/myvideo-player-1.0.0.apk` → `myvideo-player-1.0.0.apk`). 없으면 `update.apk`. */
    static String fileName(String url) {
        if (url == null) return "update.apk";
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int i = u.lastIndexOf('/');
        String name = i < 0 ? u : u.substring(i + 1);
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < name.length(); k++) {
            char ch = name.charAt(k);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '.' || ch == '-' || ch == '_';
            if (ok) sb.append(ch);
        }
        String safe = sb.toString();
        if (safe.isEmpty() || safe.equals(".") || safe.equals("..")) return "update.apk";
        if (!safe.toLowerCase(Locale.ROOT).endsWith(".apk")) safe = safe + ".apk";
        return safe;
    }

    private static int skipSpace(String s, int i) {
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
            else break;
        }
        return i;
    }

    /**
     * 여는 따옴표 위치에서 문자열 하나를 읽어 이스케이프를 풀어 돌려준다.
     * 닫는 따옴표를 못 찾거나 모르는 이스케이프면 null.
     */
    static String stringAt(String json, int quote) {
        if (json == null || quote < 0 || quote >= json.length() || json.charAt(quote) != '"') return null;
        StringBuilder sb = new StringBuilder();
        int i = quote + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (i + 1 >= json.length()) return null;
                char e = json.charAt(i + 1);
                switch (e) {
                    case '"': sb.append('"'); i += 2; break;
                    case '\\': sb.append('\\'); i += 2; break;
                    case '/': sb.append('/'); i += 2; break;
                    case 'b': sb.append('\b'); i += 2; break;
                    case 'f': sb.append('\f'); i += 2; break;
                    case 'n': sb.append('\n'); i += 2; break;
                    case 'r': sb.append('\r'); i += 2; break;
                    case 't': sb.append('\t'); i += 2; break;
                    case 'u':
                        if (i + 6 > json.length()) return null;
                        try {
                            sb.append((char) Integer.parseInt(json.substring(i + 2, i + 6), 16));
                        } catch (NumberFormatException ex) {
                            return null;
                        }
                        i += 6;
                        break;
                    default:
                        return null;             // 모르는 이스케이프 — JSON 이 아니다
                }
                continue;
            }
            sb.append(c);
            i++;
        }
        return null;
    }
}
