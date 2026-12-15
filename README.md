# MyVideo Player

**기기 안 동영상을 골라 보는 안드로이드 앱** — MDIR `v1.0.33` 의 자체 동영상 플레이어를
파일 관리자 없이 **독립 앱**으로 옮긴 것입니다. 광고 없음, 외부 SDK 0개, 인터넷은 `[업데이트]` 를
눌렀을 때만 씁니다.

**v1.1.0 — 순수 Rust 재생 엔진 + 조율 두뇌**: 컨테이너 판별·디먹싱(MP4·MKV·AVI·FLV·TS·OGG)·오디오
디코딩을 직접 만든 순수 Rust(`myvideo-core`)가 맡고, 안드로이드는 화면(`MediaCodec` → `Surface`)과
소리 출력(`AudioTrack`)만 연결합니다. 기기 `MediaPlayer` 가 못 여는 형식·코덱도 재생됩니다.
그 위에 **조율 두뇌(`brain.rs`)** 가 앉아 재생 경로·화면 배치·단추 구성·목록 질의를 정하고,
기기에도 앱에도 없는 코덱이면 **"추가 코덱을 받을까요?"** 를 물어봅니다.

| | |
|---|---|
| 버전 | **v1.1.0** (versionCode 2) |
| 패키지 | `com.hsh.myvideo` |
| 지원 | arm64-v8a · Android 11(API 30) 이상 · targetSdk 34 |
| 크기 | 약 473 KB (Rust 재생 엔진 + 두뇌 포함) |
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
- **조율 두뇌 (v1.1.0)** — 순수 Rust `brain.rs` 가 ① 재생 경로(MediaPlayer ↔ Rust 엔진)와 버퍼·동기화,
  ② 코덱 진단(추가 코덱 안내), ③ 화면 배치(맞춤 모드 추천·바 간격·단추 크기·팝업 폭·목록 열/줄),
  ④ 단추 15개의 보임/누를 수 있음, ⑤ 목록 질의("10분", "큰", "mp4", "이번주")를 정한다.
  Java 는 JNI 로 그 결정을 받아 실행하고, 두뇌를 못 쓰면 예전 규칙 그대로 돈다.
- **추가 코덱 안내 (v1.1.0)** — 기기에도 앱에도 없는 코덱(AC-3·DTS·WMV3/VC-1·RV40·Theora·Opus)이면
  도스풍 창으로 `"이 영상(AC-3 소리)을 재생하려면 추가 코덱이 필요해요. 추가 코덱을 받을까요?"` 를
  묻고, `[받기]` → [추가 코덱 안내](docs/codec-pack.md) 열기, `[아니오]` → `[다른 앱으로 열기]` 로 잇는다.
- **전 포맷 재생 (v1.1.0)** — 확장자 22개(`mp4 mkv webm mov avi 3gp m4v ts m2ts mts flv f4v wmv asf
  ogv mpg mpeg vob rm rmvb divx xvid`)를 목록에 넣고, 실제 형식은 **파일 머리(매직바이트)** 로 다시
  확인합니다. `MediaPlayer` 로 열리면 그대로 빠르게, 안 열리면(또는 `onError`) **순수 Rust 엔진 +
  `MediaCodec` + `AudioTrack`** 으로 자동 전환합니다.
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
    RustEngineNative.java 재생 엔진 JNI 다리 (안드로이드 클래스 없음 — 호스트 JVM 시험이 그대로 돈다)
    RustVideoEngine.java 순수 Rust 엔진 재생 — MediaCodec(화면)·AudioTrack(소리) 연결
    (두뇌 결정은 RustEngineNative 를 통해 받는다 — 경로·버퍼·배치·단추·질의)
    AppUpdate.java       GitHub 릴리스 JSON·버전 견주기 (순수 자바)
    UpdateProvider.java  내려받은 업데이트 .apk 하나만 설치기에 내주는 provider
rust/
  myvideo-core/          순수 Rust — 글자·정렬·찾기·목록 + 전 포맷 재생 엔진
    src/detect.rs        매직바이트 컨테이너 판별 (MP4·MKV·AVI·FLV·TS·OGG·ASF·PS·RM)
    src/codec.rs         코덱 이름 → MediaCodec MIME · CSD(avcC/hvcC → Annex-B) · ADTS
    src/demux/           디먹서 6종 (isobmff·matroska·avi·flv·mpegts·ogg)
    src/audio.rs         symphonia 로 오디오 소프트웨어 디코딩 → 16비트 PCM
    src/engine.rs        재생 세션 (열기·패킷·시크·닫기)
    src/brain.rs         조율 두뇌 — 재생 경로·코덱 진단·배치·단추·목록 질의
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
./build.sh              # → dist/myvideo-player-1.1.0.apk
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
cargo test -p myvideo-core     # Rust — 78개 (글자·목록 + 디먹서 6종·CSD·ADTS·오디오 + 두뇌 24)
sh tools/unittest/run.sh       # JVM — 677개 (목록·플레이어 계산·바 자리·업데이트·두 열 배치)
sh tools/jnitest/run.sh        # 호스트 JVM 에서 libmyvideo.so 를 실제로 불러 83개 확인
                               #   (작은 FLV 를 만들어 열고 트랙·CSD·패킷·PCM·시크 + 두뇌 판단까지)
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
