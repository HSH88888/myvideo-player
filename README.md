# MyVideo Player

**기기 안 동영상을 골라 보는 안드로이드 앱** — MDIR `v1.0.33` 의 자체 동영상 플레이어를
파일 관리자 없이 **독립 앱**으로 옮긴 것입니다. 광고 없음, 외부 SDK 0개, 인터넷은 `[업데이트]` 를
눌렀을 때만 씁니다.

| | |
|---|---|
| 버전 | **v1.0.0** (versionCode 1) |
| 패키지 | `com.hsh.myvideo` |
| 지원 | arm64-v8a · Android 11(API 30) 이상 · targetSdk 34 |
| 크기 | 약 233 KB |
| 서명 | 인증서 SHA-256 `faf7d7dcd641863ada3479d456dac972f8abbe4e35546273d628fec53e46c0fc` |

## 무엇을 하는 앱인가

```
┌────────────────────────────────────────────┐
│ ▶ MyVideo v1.0.0                [업데이트]  │  ← 제목줄 (버전 표시)
├────────────────────────────────────────────┤
│ [최근 동영상] [폴더별] [찾기]      128개     │
├────────────────────────────────────────────┤
│ [썸네일] VID_20261214_210355.mp4           │  ← 탭하면 플레이어 (그 목록의 3 / 128)
│          00:34 · 128M · 12-14 21:03        │
├────────────────────────────────────────────┤
│ 동영상 128개 · 12.4G · myvideo-core (Rust)  │
└────────────────────────────────────────────┘
```

- **단독 실행** — 기기 동영상 목록(최근 동영상 / 폴더별 / 이름 찾기). 탭하면 그 목록 순번(`3 / 128`)
  그대로 플레이어로 들어가고, `[◀ 이전]` `[다음 ▶]` 로 같은 목록을 이어 봅니다.
- **다른 앱에서 열기** — 파일 관리자·메신저가 `ACTION_VIEW`(`video/*`)로 넘기면 목록 없이 바로
  재생되고, `[종료]` 를 누르면 앱이 닫힙니다.
- **플레이어는 MDIR v1.0.33 그대로**
  - 1줄 `[-10초] [◀ 이전] [▶ 재생 / ⏸ 일시정지] [3 / 128] [다음 ▶] [+10초]`
  - 2줄 `[배속 1.0x] [화면 비율] [화면 회전] [잠금] [소리 6/15] [밝기 50%] [종료]`
  - `[배속]`·`[화면 비율]` — 영상 가운데 도스풍 팝업에서 한 번에 고릅니다(아래 제어 바를 가리지 않음).
  - 화면 왼쪽 절반 위아래 = 소리, 오른쪽 절반 위아래 = 밝기. 좌우 넘김 제스처 없음.
  - 두 손가락 핀치로 확대·축소, 두 손가락(또는 확대 상태의 한 손가락)으로 위치 이동.
    민 위치·배율은 **다른 화면 비율을 새로 고르기 전까지** 유지됩니다.

### 화면 비율 (2026-12-15 확정)

| 카드 | 뜻 |
|---|---|
| **원본 비율** | 영상 비율 그대로 화면 안에 맞춤(여백 = 레터박스) |
| **화면 채우기** | 화면을 가득 채우고 넘치는 쪽은 잘림 |
| **폭 맞춤** | 가로 폭을 화면 폭에 (세로가 넘치면 잘림) |
| **높이 맞춤** | 세로 높이를 화면 높이에 (가로가 넘치면 잘림) |
| **위치 조정** | 지금 비율·크기를 그대로 둔 채 손가락 이동·확대를 켜고 끄는 토글 |

## 구조

```
app/                     안드로이드 껍데기 (Java, AndroidX 없음)
  src/com/hsh/myvideo/
    MainActivity.java    목록 화면 + 플레이어 얹기 + 업데이트 확인
    VideoListView.java   도스풍 목록 (직접 그리기, 썸네일·재생시간·크기·날짜)
    MediaQuery.java      MediaStore.Video 조회 (SIZE > 0 · content:// 재생 주소)
    Thumbs.java          썸네일 캐시 (LruCache + 실 2개)
    VideoPlayer.java     플레이어 (MDIR v1.0.33 그대로 + 가운데 팝업 + 핀치·이동)
    PlayerBars.java      아래 바 두 줄 자리 계산 (순수 자바)
    PlayerState.java     배속·화면 비율·확대·이동·회전 (순수 자바)
    PlayerGesture.java   화면 좌/우 절반 끌기 (순수 자바)
    VideoFit.java        영상이 놓일 자리 (순수 자바)
    VideoCatalog.java    최신순 정렬·찾기·폴더 묶기 (순수 자바)
    MyVideoCore.java     Rust(JNI) ↔ Java 다리 + 자바 폴백
    AppUpdate.java       GitHub 릴리스 JSON·버전 견주기 (순수 자바)
    UpdateProvider.java  내려받은 업데이트 .apk 하나만 설치기에 내주는 provider
rust/
  myvideo-core/          순수 Rust (외부 crate 없음) — 글자·정렬·찾기·목록 이동
  myvideo-jni/           libmyvideo.so (jni crate 하나)
tools/
  unittest/              JVM 단위 시험 (안드로이드 없이)
  jnitest/               호스트 JVM ↔ libmyvideo.so 통합 시험
  pack_apk.py            aapt2 산출물 + dex + .so 묶기
  make_icon.py           앱 아이콘 생성
  new-keystore.sh        키스토어 만들기 (비밀번호는 app/.kspass, git 제외)
```

## 빌드

Gradle 을 쓰지 않습니다 — `aapt2 → javac → d8 → pack_apk → zipalign → apksigner`.

```sh
./build.sh              # → dist/myvideo-player-1.0.0.apk
./build.sh --no-rust    # Rust 는 그대로 두고 앱만
```

필요한 것: Android SDK 34(build-tools 34.0.0, NDK), JDK 17, Rust(arm64-linux-android 타깃).

### 서명 키

`app/myvideo.keystore` 는 **저장소에 함께 둡니다** — 업데이트가 같은 키로 덮어 설치되도록.
비밀번호는 저장소에 적지 않습니다:

```sh
MYVIDEO_KS_PASS=... ./build.sh
# 또는 app/.kspass 파일 (git 제외)
```

키스토어를 잃으면 이후 버전을 같은 앱으로 덮어 설치할 수 없습니다.

## 시험

```sh
cargo test -p myvideo-core     # Rust — 글자·정렬·찾기·목록 이동
sh tools/unittest/run.sh       # JVM — 목록·플레이어 계산·바 자리·업데이트 (419개)
sh tools/jnitest/run.sh        # 호스트 JVM 에서 libmyvideo.so 를 실제로 불러 Rust == Java 확인
```

## 권한

| 권한 | 쓰는 곳 |
|---|---|
| `READ_MEDIA_VIDEO` / `READ_MEDIA_VISUAL_USER_SELECTED` / `READ_EXTERNAL_STORAGE`(≤32) | 기기 동영상 목록 |
| `INTERNET` | `[업데이트]` 로 GitHub 최신 릴리스에 물어볼 때만 |
| `REQUEST_INSTALL_PACKAGES` | 내려받은 업데이트 `.apk` 설치 |
| `MODIFY_AUDIO_SETTINGS` | `[소리]` 게이지·왼쪽 절반 끌기 |

광고·분석·추적은 없습니다.

## 라이선스

MIT — 원본 MDIR 과 같습니다.
