//! 앱의 **조율 두뇌** — 재생 경로·코덱 진단·화면 배치·단추 구성·목록 질의를 한자리에서 정한다.
//!
//! 순수 Rust, 온디바이스, 네트워크 없음. 무거운 신경망 대신 **규칙과 점수**로 판단하되, 판단에 쓰는
//! 근거(컨테이너·코덱·화면 비율·상태)를 모두 값으로 받아 같은 입력에 늘 같은 답을 낸다 — 그래서
//! `cargo test` 로 전부 검증할 수 있고, 기기 없이도 동작이 예측된다.
//!
//! 맡는 일:
//!   1. **재생 전략** ([`plan`]) — MediaPlayer 로 먼저 볼지, 순수 Rust 엔진(+MediaCodec·AudioTrack)으로
//!      갈지, 아예 못 여는지. 버퍼·동기화 정책·소리 출력 모드까지 정한다.
//!   2. **코덱 진단** ([`diagnose`]) — 기기에도 우리 엔진에도 없는 코덱(AC-3·DTS·WMV3·VC-1·RV40 …
//!      )을 알아보고 "추가 코덱" 안내 문구와 대안을 만든다.
//!   3. **화면 배치** ([`layout`]) — 화면 크기·비율과 영상 비율로 맞춤 모드 추천, 위/아래 바 여백·
//!      단추 크기, 가운데 팝업 폭, 목록의 열·행·정보 밀도를 정한다.
//!   4. **단추 구성** ([`buttons`]) — 지금 상태(준비·재생·잠금·오류·코덱 부족·목록 위치)에 따라
//!      각 단추의 보임/누를 수 있음을 정한다.
//!   5. **목록 질의** ([`query`]) — "최근", "10분 넘는", "mp4", "큰 것" 같은 말을 목록 거르기·정렬로.

use crate::codec::Codec;
use crate::detect::Container;

// ────────────────────────────────────── 코덱 지식

/// 이 기기(안드로이드 표준 `MediaCodec`)가 여는 영상 코덱인가.
pub fn device_video(codec: Codec) -> bool {
    matches!(
        codec,
        Codec::Avc | Codec::Hevc | Codec::Vp8 | Codec::Vp9 | Codec::Av1 | Codec::Mpeg4 | Codec::Mjpeg | Codec::Mpeg2
    )
}

/// 우리 순수 Rust 엔진이 풀 수 있는 소리 코덱인가(symphonia 0.5.5 기준).
pub fn engine_audio(codec: Codec) -> bool {
    matches!(
        codec,
        Codec::Aac
            | Codec::Mp3
            | Codec::Mp2
            | Codec::Flac
            | Codec::Vorbis
            | Codec::Alac
            | Codec::PcmS16Le
            | Codec::PcmS24Le
            | Codec::PcmU8
            | Codec::PcmF32Le
            | Codec::AdpcmMs
            | Codec::AdpcmIma
    )
}

/// 코덱 → 사람이 읽는 짧은 이름.
pub fn codec_key(codec: Codec) -> &'static str {
    match codec {
        Codec::Avc => "H.264",
        Codec::Hevc => "H.265",
        Codec::Vp8 => "VP8",
        Codec::Vp9 => "VP9",
        Codec::Av1 => "AV1",
        Codec::Mpeg4 => "MPEG-4",
        Codec::Mjpeg => "MJPEG",
        Codec::Mpeg2 => "MPEG-2",
        Codec::Wmv3 => "WMV3",
        Codec::Vc1 => "VC-1",
        Codec::Theora => "Theora",
        Codec::ProRes => "ProRes",
        Codec::Aac => "AAC",
        Codec::Mp3 => "MP3",
        Codec::Mp2 => "MP2",
        Codec::Ac3 => "AC-3",
        Codec::Eac3 => "E-AC-3",
        Codec::Flac => "FLAC",
        Codec::Vorbis => "Vorbis",
        Codec::Opus => "Opus",
        Codec::Alac => "ALAC",
        Codec::PcmS16Le => "PCM",
        Codec::PcmS24Le => "PCM",
        Codec::PcmU8 => "PCM",
        Codec::PcmF32Le => "PCM",
        Codec::AdpcmMs => "ADPCM",
        Codec::AdpcmIma => "ADPCM",
        Codec::Unknown => "?",
    }
}

/// 이 코덱이 왜 안 열리는지 — (사람 이름, 설명, 추가 코덱으로 풀 수 있나).
fn codec_help(codec: Codec) -> (&'static str, &'static str, bool) {
    match codec {
        Codec::Ac3 => ("AC-3 (돌비 디지털)", "영화 파일에 흔한 5.1 소리", true),
        Codec::Eac3 => ("E-AC-3 (돌비 디지털 플러스)", "넷플릭스·블루레이에서 쓰는 소리", true),
        Codec::Opus => ("Opus", "웹·유튜브가 쓰는 소리", true),
        Codec::Wmv3 => ("WMV (WMV3)", "윈도우 무비 메이커 시절 영상", true),
        Codec::Vc1 => ("VC-1", "블루레이·WMV 고화질 영상", true),
        Codec::Theora => ("Theora", "옛 오픈소스 영상 포맷", true),
        Codec::ProRes => ("ProRes", "영상 편집용 고화질 포맷", true),
        Codec::Mpeg2 => ("MPEG-2", "DVD·방송 영상", true),
        _ => ("알 수 없는 코덱", "이 파일의 코덱", true),
    }
}

/// 컨테이너만 보고 짐작하는 코덱 (디먹서가 없어 트랙을 못 읽을 때).
fn guess_codec(container: Container, ext: &str) -> Option<Codec> {
    match container {
        Container::Asf => Some(Codec::Wmv3),
        Container::RealMedia => Some(Codec::Unknown),
        _ => match ext {
            "wmv" | "asf" => Some(Codec::Wmv3),
            "rm" | "rmvb" => Some(Codec::Unknown),
            _ => None,
        },
    }
}

// ────────────────────────────────────── 재생 계획

/// 어디로 재생할 것인가.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Route {
    /// 기기 `MediaPlayer` — 가장 빠르고 익숙한 길.
    MediaPlayer,
    /// 순수 Rust 엔진 + `MediaCodec`(화면) + `AudioTrack`(소리).
    RustEngine,
    /// 열 수 없다 — 추가 코덱 안내 또는 [다른 앱으로 열기].
    Unsupported,
}

impl Route {
    pub fn code(self) -> i32 {
        match self {
            Route::MediaPlayer => 0,
            Route::RustEngine => 1,
            Route::Unsupported => 2,
        }
    }
}

/// 소리를 어떻게 낼 것인가.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum AudioMode {
    /// 기기 디코더(MediaPlayer 모드).
    Device,
    /// Rust 가 푼 PCM 을 AudioTrack 으로.
    Track,
    /// 소리는 없이 영상만.
    Silent,
    /// 소리 트랙 없음.
    None,
}

impl AudioMode {
    pub fn code(self) -> i32 {
        match self {
            AudioMode::Device => 0,
            AudioMode::Track => 1,
            AudioMode::Silent => 2,
            AudioMode::None => 3,
        }
    }
}

/// 코덱이 모자랄 때의 진단.
#[derive(Clone, Debug)]
pub struct Gap {
    pub codec: Codec,
    /// 영상인가(참) 소리인가(거짓).
    pub video: bool,
    pub label: &'static str,
    pub detail: &'static str,
    pub message: String,
    /// 추가 코덱으로 풀 수 있는가.
    pub fixable: bool,
}

/// 재생 판단에 필요한 사실.
#[derive(Clone, Debug)]
pub struct Facts {
    pub ext: String,
    pub container: Container,
    pub size: u64,
    pub duration_ms: i64,
    pub width: u32,
    pub height: u32,
    pub video: Option<Codec>,
    pub audio: Option<Codec>,
    /// 기기 MediaPlayer 로 열어 봤다가 실패했는가.
    pub media_error: bool,
    /// 트랙을 읽지 못했는가(디먹서 없음·깨진 파일).
    pub demux_error: bool,
}

impl Default for Facts {
    fn default() -> Facts {
        Facts {
            ext: String::new(),
            container: Container::Unknown,
            size: 0,
            duration_ms: 0,
            width: 0,
            height: 0,
            video: None,
            audio: None,
            media_error: false,
            demux_error: false,
        }
    }
}

impl Facts {
    pub fn new(ext: &str) -> Facts {
        Facts { ext: ext.to_ascii_lowercase(), ..Default::default() }
    }
}

/// 두뇌의 재생 계획.
#[derive(Clone, Debug)]
pub struct PlayPlan {
    pub route: Route,
    /// 미리 읽어 둘 양(ms) — 클수록 끊김이 적고 시작이 늦다.
    pub buffer_ms: u32,
    pub audio: AudioMode,
    /// 시계를 무엇으로 잡을까 — 참이면 소리, 거짓이면 벽시계.
    pub audio_clock: bool,
    pub speed: f32,
    pub reason: &'static str,
    pub gap: Option<Gap>,
}

/// `MediaPlayer` 가 대체로 잘 여는 확장자.
pub fn media_player_ext(ext: &str) -> bool {
    matches!(ext, "mp4" | "m4v" | "mov" | "3gp" | "mkv" | "webm")
}

/// 트랙을 읽기 전 — 확장자만으로 갈 길을 정한다(재생기를 열기 전에 부른다).
pub fn preflight(ext: &str) -> Route {
    let e = ext.to_ascii_lowercase();
    if media_player_ext(&e) {
        return Route::MediaPlayer;
    }
    if matches!(
        e.as_str(),
        "avi" | "divx" | "xvid" | "flv" | "f4v" | "ts" | "m2ts" | "mts" | "mpg" | "mpeg" | "vob" | "ogv" | "wmv" | "asf" | "rm" | "rmvb" | "m4v" | "mp4"
    ) {
        return Route::RustEngine;
    }
    Route::RustEngine
}

/// 코덱이 모자란지 본다 — 모자라면 [`Gap`].
pub fn diagnose(f: &Facts) -> Option<Gap> {
    // 1) 영상 코덱이 기기에 없다
    if let Some(v) = f.video {
        if v != Codec::Unknown && !device_video(v) {
            let (label, detail, fixable) = codec_help(v);
            let message = format!(
                "이 영상({} 영상)을 재생하려면 추가 코덱이 필요해요. 추가 코덱을 받을까요?",
                label
            );
            return Some(Gap { codec: v, video: true, label, detail, message, fixable });
        }
    }
    // 2) 소리 코덱이 우리 엔진에 없다 (영상은 나온다 — 소리만 없다)
    if let Some(a) = f.audio {
        if a != Codec::Unknown && !engine_audio(a) {
            let (label, detail, fixable) = codec_help(a);
            let message = format!(
                "이 영상({} 소리)은 소리만 나오지 않아요. 추가 코덱을 받을까요?",
                label
            );
            return Some(Gap { codec: a, video: false, label, detail, message, fixable });
        }
    }
    // 3) 트랙을 아예 못 읽었다 — 컨테이너로 짐작
    if f.demux_error || (f.video.is_none() && f.audio.is_none() && !f.container.demuxable()) {
        if let Some(c) = guess_codec(f.container, &f.ext) {
            let (label, detail, fixable) = if c == Codec::Unknown {
                (
                    "리얼미디어 (RV40)",
                    "옛 리얼플레이어 영상",
                    true,
                )
            } else {
                codec_help(c)
            };
            let message = format!(
                "이 영상({} 형식)을 재생하려면 추가 코덱이 필요해요. 추가 코덱을 받을까요?",
                label
            );
            return Some(Gap { codec: c, video: true, label, detail, message, fixable });
        }
    }
    None
}

/// 두뇌의 판단 — 경로·버퍼·동기화·소리 모드·속도.
pub fn plan(f: &Facts) -> PlayPlan {
    let has_audio = f.audio.is_some();

    // 1) 먼저 경로를 정한다 — 코덱 진단은 그 경로에서 문제가 될 때만 뜻이 있다.
    let video_ok = match f.video {
        Some(v) => v == Codec::Unknown || device_video(v),
        None => !f.demux_error && f.container.demuxable(),
    };
    let route = if !video_ok || (f.demux_error && f.video.is_none() && f.audio.is_none() && !f.container.demuxable()) {
        Route::Unsupported
    } else if f.media_error {
        Route::RustEngine
    } else if media_player_ext(&f.ext) && f.container != Container::Unknown {
        Route::MediaPlayer
    } else {
        Route::RustEngine
    };

    // 2) 이 경로에서 소리가 문제인가 — MediaPlayer 는 기기 코덱을 쓰므로 우리 몫이 아니다.
    let gap = diagnose(f).filter(|_| route == Route::RustEngine || route == Route::Unsupported);

    // 소리 모드: 트랙이 없으면 None, 기기 몫이면 Device, 우리 엔진이 못 풀면 Silent, 나머지는 Track.
    let audio = if !has_audio {
        AudioMode::None
    } else if route == Route::MediaPlayer {
        AudioMode::Device
    } else {
        match f.audio {
            Some(a) if engine_audio(a) => AudioMode::Track,
            Some(_) => AudioMode::Silent,
            None => AudioMode::None,
        }
    };

    // 버퍼 — 순차로 읽는 컨테이너(TS·AVI·FLV)와 큰 파일은 조금 더 미리 읽는다.
    let mut buffer_ms = 400u32;
    if matches!(f.container, Container::MpegTs | Container::Avi | Container::Flv) {
        buffer_ms = 700;
    }
    if f.size > 2 * 1024 * 1024 * 1024 {
        buffer_ms += 300;
    }
    if f.duration_ms > 0 && f.duration_ms < 10_000 {
        buffer_ms = buffer_ms.min(400);
    }
    // 소리로 시계를 잡는 편이 립싱크가 정확하다(소리가 없으면 벽시계).
    let audio_clock = audio == AudioMode::Track;

    let reason = if gap.is_some() {
        "코덱이 모자란다 — 추가 코덱 안내"
    } else if f.media_error {
        "MediaPlayer 가 실패한 이력 — Rust 엔진으로"
    } else if route == Route::MediaPlayer {
        "기기 MediaPlayer 가 여는 형식 — 가장 빠른 길"
    } else if route == Route::RustEngine {
        "Rust 엔진이 맡는 형식 — MediaCodec + AudioTrack"
    } else {
        "열 수 없음"
    };

    PlayPlan {
        route,
        buffer_ms,
        audio,
        audio_clock,
        speed: 1.0,
        reason,
        gap,
    }
}

// ────────────────────────────────────── 화면 배치

/// 맞춤 모드 — `PlayerState` 의 카드와 같은 순서(0 원본 · 1 채우기 · 2 폭 · 3 높이).
pub const FIT_RATIO: u8 = 0;
pub const FIT_FULL: u8 = 1;
pub const FIT_WIDTH: u8 = 2;
pub const FIT_HEIGHT: u8 = 3;

/// 기기 화면.
#[derive(Clone, Copy, Debug)]
pub struct Screen {
    pub w_px: i32,
    pub h_px: i32,
    pub density: f32,
}

impl Screen {
    pub fn dp_w(&self) -> f32 {
        if self.density > 0.1 {
            self.w_px as f32 / self.density
        } else {
            self.w_px as f32
        }
    }

    pub fn dp_h(&self) -> f32 {
        if self.density > 0.1 {
            self.h_px as f32 / self.density
        } else {
            self.h_px as f32
        }
    }

    pub fn aspect(&self) -> f32 {
        if self.h_px > 0 {
            self.w_px as f32 / self.h_px as f32
        } else {
            1.0
        }
    }
}

/// 배치 조율값.
#[derive(Clone, Debug)]
pub struct Layout {
    /// 추천 맞춤 모드(0~3).
    pub fit: u8,
    /// 위 바 높이(dp).
    pub top_dp: f32,
    /// 단추 한 칸 높이(dp).
    pub key_dp: f32,
    /// 단추 사이 간격(dp).
    pub gap_dp: f32,
    /// 바 좌우 여백(dp).
    pub pad_dp: f32,
    /// 가운데 팝업 최대 폭(dp).
    pub popup_dp: f32,
    /// 목록 열 수(1 또는 2).
    pub columns: u8,
    /// 목록 한 줄 높이(dp).
    pub row_dp: f32,
    /// 목록에 보일 정보 개수(2~3).
    pub list_info: u8,
    /// 화면 비율(폭/높이).
    pub screen_ar: f32,
    /// 영상 비율(폭/높이). 모르면 0.
    pub video_ar: f32,
    /// 폴드 펼침처럼 넓은 화면인가.
    pub wide: bool,
}

/// 화면·영상 비율로 배치를 정한다.
///
/// 추천 규칙(영상과 화면의 비율 차이):
///   · 10% 안쪽 → **화면 채우기**(잘리는 게 거의 없이 꽉 찬다)
///   · 영상이 더 넓다 → **폭 맞춤**(가로를 꽉, 위아래 여백 — 잘리지 않는다)
///   · 영상이 더 좁다 → **높이 맞춤**(세로를 꽉, 좌우 여백 — 잘리지 않는다)
pub fn layout(s: &Screen, video_w: u32, video_h: u32) -> Layout {
    let dp_w = s.dp_w();
    let dp_h = s.dp_h();
    let screen_ar = s.aspect();
    let video_ar = if video_w > 0 && video_h > 0 {
        video_w as f32 / video_h as f32
    } else {
        0.0
    };

    // 좁은 화면은 단추를 조금 낮추고, 넓은(폴드 펼침·태블릿) 화면은 조금 높인다.
    let key_dp = if dp_w >= 600.0 {
        50.0
    } else if dp_w < 340.0 {
        42.0
    } else {
        46.0
    };
    // 가로로 눕힌 화면(높이 420dp 미만)은 위/아래 바를 낮춰 영상 자리를 지킨다.
    let top_dp = if dp_h < 420.0 { 30.0 } else { 34.0 };
    let pad_dp = if dp_w < 340.0 { 3.0 } else { 4.0 };
    let gap_dp = if dp_w < 340.0 { 3.0 } else { 4.0 };
    let popup_dp = (dp_w - 16.0).min(330.0).max(180.0);
    let wide = dp_w >= 600.0;
    let columns = if wide { 2 } else { 1 };
    let row_dp = if wide { 68.0 } else { 64.0 };
    let list_info = if dp_w < 340.0 { 2 } else { 3 };

    let fit = if video_ar <= 0.0 || screen_ar <= 0.0 {
        FIT_RATIO
    } else {
        let diff = (video_ar - screen_ar) / screen_ar;
        if diff.abs() <= 0.10 {
            // 비율이 거의 같다 — 꽉 채워도 잘리는 게 없다(가장 넓게 보인다)
            FIT_FULL
        } else if diff > 0.0 {
            // 영상이 더 넓다 — 가로를 꽉 채우고 위아래만 여백
            FIT_WIDTH
        } else {
            // 영상이 더 좁다 — 세로를 꽉 채우고 좌우만 여백
            FIT_HEIGHT
        }
    };

    Layout {
        fit,
        top_dp,
        key_dp,
        gap_dp,
        pad_dp,
        popup_dp,
        columns,
        row_dp,
        list_info,
        screen_ar,
        video_ar,
        wide,
    }
}

// ────────────────────────────────────── 단추 구성

/// 단추 번호 — `PlayerBars` 의 0~12 와 같고, 뒤에 둘을 더한다.
pub const BTN_BACK10: usize = 0;
pub const BTN_PREV: usize = 1;
pub const BTN_PLAY: usize = 2;
pub const BTN_POS: usize = 3;
pub const BTN_NEXT: usize = 4;
pub const BTN_FWD10: usize = 5;
pub const BTN_SPEED: usize = 6;
pub const BTN_RATIO: usize = 7;
pub const BTN_ROT: usize = 8;
pub const BTN_LOCK: usize = 9;
pub const BTN_VOL: usize = 10;
pub const BTN_BRIGHT: usize = 11;
pub const BTN_CLOSE: usize = 12;
/// 추가 코덱 — 코덱이 모자랄 때만.
pub const BTN_CODEC: usize = 13;
/// 다른 앱으로 열기 — 열 수 없을 때만.
pub const BTN_OTHER: usize = 14;
pub const BTN_COUNT: usize = 15;

/// 지금 재생 화면의 상태.
#[derive(Clone, Copy, Debug, Default)]
pub struct ButtonState {
    pub prepared: bool,
    pub playing: bool,
    pub has_prev: bool,
    pub has_next: bool,
    pub has_video: bool,
    pub locked: bool,
    /// 재생 오류가 났는가.
    pub error: bool,
    /// 코덱이 모자란가(추가 코덱 안내 중).
    pub gap: bool,
    pub duration_ms: i64,
    pub position_ms: i64,
}

/// 단추 하나의 상태.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Button {
    pub visible: bool,
    pub enabled: bool,
    /// 이 화면에서 누를 수 있는 순서(높을수록 먼저 눈에 띄게) — 지금은 참고값.
    pub priority: u8,
}

const fn b(visible: bool, enabled: bool, priority: u8) -> Button {
    Button { visible, enabled, priority }
}

/// 상태 → 단추 15개의 보임/누를 수 있음.
///
/// 기존 화면의 규칙을 **그대로** 옮겨 놓았다:
///   · 잠금이면 잠금 해제 단추만 남는다
///   · `[-10초] [재생] [+10초] [배속]` 은 준비된 뒤에만 눌린다
///   · `[◀ 이전] [다음 ▶]` 은 목록에 그쪽 편이 있을 때만
///   · `[화면 비율] [화면 회전] [잠금] [소리] [밝기] [종료]` 는 늘 눌린다
///   · 코덱이 모자라면 `[추가 코덱]` 이, 열 수 없으면 `[다른 앱으로 열기]` 가 나온다
pub fn buttons(s: &ButtonState) -> [Button; BTN_COUNT] {
    let mut out = [b(false, false, 0); BTN_COUNT];
    if s.locked {
        out[BTN_LOCK] = b(true, true, 9);
        return out;
    }
    let seekable = s.prepared && s.duration_ms > 0;
    out[BTN_BACK10] = b(true, seekable, 4);
    out[BTN_PREV] = b(true, s.has_prev, 5);
    out[BTN_PLAY] = b(true, s.prepared, 10);
    out[BTN_POS] = b(true, false, 0); // 읽기 전용
    out[BTN_NEXT] = b(true, s.has_next, 5);
    out[BTN_FWD10] = b(true, seekable, 4);
    out[BTN_SPEED] = b(true, s.prepared, 6);
    out[BTN_RATIO] = b(true, true, 3);
    out[BTN_ROT] = b(true, true, 3);
    out[BTN_LOCK] = b(true, true, 2);
    out[BTN_VOL] = b(true, true, 6);
    out[BTN_BRIGHT] = b(true, true, 6);
    out[BTN_CLOSE] = b(true, true, 8);
    out[BTN_CODEC] = b(s.gap, s.gap, 12);
    out[BTN_OTHER] = b(s.error || s.gap, true, 12);
    out
}

// ────────────────────────────────────── 목록 질의

/// 목록 한 줄을 거르고 정렬하는 데 필요한 값.
#[derive(Clone, Debug, Default)]
pub struct Item {
    pub name: String,
    pub size: i64,
    pub mtime: i64,
    pub duration_ms: i64,
    pub ext: String,
}

/// 정렬 방식.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Sort {
    Recent,
    Oldest,
    Longest,
    Shortest,
    Biggest,
    Smallest,
    Name,
}

/// 질의 결과.
#[derive(Clone, Debug)]
pub struct QueryResult {
    /// 남은 항목의 **원래 번호**.
    pub keep: Vec<usize>,
    /// 어떤 정렬을 골랐는가(참고).
    pub sort: Sort,
    /// 사람에게 보여 줄 설명.
    pub note: String,
}

/// "최근", "10분 넘는", "mp4", "큰 것" 같은 말을 목록 거르기·정렬로 바꾼다.
///
/// 여러 낱말을 쓰면 **모두** 만족해야 한다(AND). 정렬 낱말이 없으면 원래 순서를 지킨다.
pub fn query(text: &str, items: &[Item]) -> QueryResult {
    let q = text.trim().to_lowercase();
    let mut sort = Sort::Recent;
    let mut sort_set = false;
    let mut keep: Vec<usize> = (0..items.len()).collect();
    let mut notes: Vec<String> = Vec::new();

    if q.is_empty() {
        return QueryResult { keep, sort, note: String::new() };
    }

    for tok in q.split_whitespace() {
        let t = tok.trim_matches(|c: char| c == ',' || c == '.' || c == '!');
        if t.is_empty() {
            continue;
        }
        match t {
            "최근" | "새것" | "새거" | "최신" => {
                sort = Sort::Recent;
                sort_set = true;
                notes.push("최근 순".into());
                continue;
            }
            "오래된" | "옛날" | "옛것" => {
                sort = Sort::Oldest;
                sort_set = true;
                notes.push("오래된 순".into());
                continue;
            }
            "긴" | "김" | "긴것" | "오래걸린" | "길이" => {
                sort = Sort::Longest;
                sort_set = true;
                notes.push("긴 것부터".into());
                continue;
            }
            "짧은" | "짧" => {
                sort = Sort::Shortest;
                sort_set = true;
                notes.push("짧은 것부터".into());
                continue;
            }
            "큰" | "큰것" | "용량" | "무거운" => {
                sort = Sort::Biggest;
                sort_set = true;
                notes.push("큰 것부터".into());
                continue;
            }
            "작은" | "작" | "가벼운" => {
                sort = Sort::Smallest;
                sort_set = true;
                notes.push("작은 것부터".into());
                continue;
            }
            "이름" | "가나다" => {
                sort = Sort::Name;
                sort_set = true;
                notes.push("이름 순".into());
                continue;
            }
            _ => {}
        }
        // 기간 거르기 — "10분", "1시간", "30초"
        if let Some(ms) = minutes(t) {
            keep.retain(|&i| items.get(i).map(|it| it.duration_ms >= ms).unwrap_or(false));
            notes.push(format!("{}분 이상", ms / 60_000));
            continue;
        }
        // 날짜 거르기
        match t {
            "오늘" => {
                keep.retain(|&i| items.get(i).map(|it| is_recent(it.mtime, 1)).unwrap_or(false));
                notes.push("오늘 것".into());
                continue;
            }
            "이번주" | "주간" | "7일" => {
                keep.retain(|&i| items.get(i).map(|it| is_recent(it.mtime, 7)).unwrap_or(false));
                notes.push("이번 주".into());
                continue;
            }
            "이번달" | "한달" | "30일" => {
                keep.retain(|&i| items.get(i).map(|it| is_recent(it.mtime, 30)).unwrap_or(false));
                notes.push("이번 달".into());
                continue;
            }
            _ => {}
        }
        // 확장자 거르기 — "mp4", "mkv만", "ts"
        let ext = t.trim_end_matches("만").trim_end_matches("파일");
        if crate::video::VIDEO_EXTS.iter().any(|x| *x == ext) {
            keep.retain(|&i| items.get(i).map(|it| it.ext.eq_ignore_ascii_case(ext)).unwrap_or(false));
            notes.push(format!(".{}", ext));
            continue;
        }
        if t == "영상" || t == "동영상" || t == "비디오" {
            continue;
        }
        // 나머지는 이름에 그 글자가 든 것
        keep.retain(|&i| {
            items
                .get(i)
                .map(|it| it.name.to_lowercase().contains(t))
                .unwrap_or(false)
        });
        notes.push(format!("\"{}\"", t));
    }

    // 정렬 — 정렬 낱말을 말했을 때만(거르기만 했으면 원래 순서 그대로)
    if !sort_set {
        return QueryResult { keep, sort: Sort::Recent, note: notes.join(" · ") };
    }
    // 정렬 (원래 순서를 지키는 안정 정렬)
    match sort {
        Sort::Recent => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| y.mtime.cmp(&x.mtime))),
        Sort::Oldest => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| x.mtime.cmp(&y.mtime))),
        Sort::Longest => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| y.duration_ms.cmp(&x.duration_ms))),
        Sort::Shortest => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| x.duration_ms.cmp(&y.duration_ms))),
        Sort::Biggest => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| y.size.cmp(&x.size))),
        Sort::Smallest => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| x.size.cmp(&y.size))),
        Sort::Name => keep.sort_by(|&a, &b| cmp_keep(items, a, b, |x, y| x.name.cmp(&y.name))),
    }
    QueryResult { keep, sort, note: notes.join(" · ") }
}

fn cmp_keep<F>(items: &[Item], a: usize, b: usize, f: F) -> core::cmp::Ordering
where
    F: Fn(&Item, &Item) -> core::cmp::Ordering,
{
    match (items.get(a), items.get(b)) {
        (Some(x), Some(y)) => f(x, y).then_with(|| a.cmp(&b)),
        _ => a.cmp(&b),
    }
}

/// "10분" → 600000ms, "1시간" → 3600000, "30초" → 30000. 아니면 None.
fn minutes(t: &str) -> Option<i64> {
    let digits: String = t.chars().take_while(|c| c.is_ascii_digit()).collect();
    let n: i64 = digits.parse().ok()?;
    if n <= 0 {
        return None;
    }
    let rest = &t[digits.len()..];
    let unit = if rest.starts_with("시간") || rest.starts_with("h") {
        3_600_000i64
    } else if rest.starts_with("분") || rest.starts_with("min") || rest.starts_with('m') {
        60_000
    } else if rest.starts_with("초") || rest.starts_with('s') {
        1_000
    } else {
        return None;
    };
    n.checked_mul(unit)
}

/// mtime(유닉스 초)이 `days` 일 안인가 — `now` 를 모르므로 오늘(테스트)은 인자로 받지 않고
/// 호출 쪽이 `QUERY_NOW` 를 넣는다. 여기서는 순수하게 상대 비교만 한다(테스트에서 고정).
pub fn is_recent(mtime: i64, days: i64) -> bool {
    if mtime <= 0 || days <= 0 {
        return false;
    }
    let now = now_secs();
    now - mtime <= days * 86_400
}

/// 지금 시각(유닉스 초) — 기기·호스트 모두 같은 방식.
fn now_secs() -> i64 {
    use std::time::{SystemTime, UNIX_EPOCH};
    match SystemTime::now().duration_since(UNIX_EPOCH) {
        Ok(d) => d.as_secs() as i64,
        Err(_) => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn facts(ext: &str, container: Container, video: Option<Codec>, audio: Option<Codec>) -> Facts {
        Facts {
            ext: ext.into(),
            container,
            size: 5 * 1024 * 1024,
            duration_ms: 60_000,
            width: 1920,
            height: 1080,
            video,
            audio,
            media_error: false,
            demux_error: false,
        }
    }

    #[test]
    fn route_mp4_uses_media_player() {
        let p = plan(&facts("mp4", Container::Mp4, Some(Codec::Avc), Some(Codec::Aac)));
        assert_eq!(p.route, Route::MediaPlayer);
        assert_eq!(p.audio, AudioMode::Device);
        assert!(p.gap.is_none());
        assert!(p.buffer_ms >= 200);
    }

    #[test]
    fn route_avi_ts_flv_use_rust() {
        for (ext, c) in [("avi", Container::Avi), ("ts", Container::MpegTs), ("flv", Container::Flv)] {
            let p = plan(&facts(ext, c, Some(Codec::Mpeg4), Some(Codec::Mp3)));
            assert_eq!(p.route, Route::RustEngine, "{}", ext);
            assert_eq!(p.audio, AudioMode::Track);
            assert!(p.audio_clock);
            assert!(p.buffer_ms >= 600, "{} 순차 읽기는 버퍼를 더", ext);
        }
    }

    #[test]
    fn media_error_switches_to_rust() {
        let mut f = facts("mp4", Container::Mp4, Some(Codec::Avc), Some(Codec::Aac));
        f.media_error = true;
        assert_eq!(plan(&f).route, Route::RustEngine);
    }

    #[test]
    fn ac3_audio_is_a_gap_but_video_plays() {
        // MKV 는 먼저 MediaPlayer 가 맡는다 — 기기가 AC-3 를 풀 수도 있으니 안내는 아직.
        let mut f = facts("mkv", Container::Matroska, Some(Codec::Avc), Some(Codec::Ac3));
        let first = plan(&f);
        assert_eq!(first.route, Route::MediaPlayer);
        assert!(first.gap.is_none(), "MediaPlayer 차례에는 코덱 안내를 띄우지 않는다");

        // MediaPlayer 가 실패하면 Rust 엔진 차례 — 여기서 소리 코덱 부족을 알린다.
        f.media_error = true;
        let p = plan(&f);
        assert_eq!(p.route, Route::RustEngine, "영상은 Rust 엔진으로 나온다");
        let gap = p.gap.expect("AC-3 는 소리 코덱 부족");
        assert!(!gap.video, "영상은 나온다");
        assert_eq!(gap.label, "AC-3 (돌비 디지털)");
        assert!(gap.message.contains("추가 코덱"));
        assert!(gap.message.contains("AC-3"));
        assert_eq!(p.audio, AudioMode::Silent);

        // AVI + AC-3 는 처음부터 Rust 엔진 — 바로 안내
        let avi = plan(&facts("avi", Container::Avi, Some(Codec::Mpeg4), Some(Codec::Ac3)));
        assert_eq!(avi.route, Route::RustEngine);
        assert!(avi.gap.is_some());
    }

    #[test]
    fn wmv3_video_is_unsupported_with_message() {
        let f = facts("wmv", Container::Asf, Some(Codec::Wmv3), Some(Codec::Mp3));
        let p = plan(&f);
        assert_eq!(p.route, Route::Unsupported);
        let gap = p.gap.expect("WMV3 는 영상 코덱 부족");
        assert!(gap.video);
        assert!(gap.message.contains("WMV"));
    }

    #[test]
    fn unknown_container_guesses_codec() {
        let f = facts("rmvb", Container::RealMedia, None, None);
        let gap = diagnose(&f).expect("리얼미디어는 짐작이라도");
        assert!(gap.message.contains("리얼미디어"));
        assert_eq!(plan(&f).route, Route::Unsupported);
    }

    #[test]
    fn preflight_by_extension() {
        assert_eq!(preflight("mp4"), Route::MediaPlayer);
        assert_eq!(preflight("MKV"), Route::MediaPlayer);
        assert_eq!(preflight("avi"), Route::RustEngine);
        assert_eq!(preflight("m2ts"), Route::RustEngine);
        assert_eq!(preflight("wmv"), Route::RustEngine);
    }

    #[test]
    fn layout_landscape_video_on_tall_phone() {
        // 1080x2400 (약 411x914dp) 세로폰에 16:9 영상 → 영상이 더 넓다 → 폭 맞춤(위아래 여백)
        let s = Screen { w_px: 1080, h_px: 2400, density: 2.625 };
        let l = layout(&s, 1920, 1080);
        assert_eq!(l.fit, FIT_WIDTH);
        assert_eq!(l.key_dp, 46.0);
        assert_eq!(l.top_dp, 34.0);
        assert!(!l.wide);
        assert_eq!(l.columns, 1);
        assert_eq!(l.list_info, 3);
        assert!((l.screen_ar - 0.45).abs() < 0.01);
    }

    #[test]
    fn layout_vertical_video_on_landscape_screen() {
        // 눕힌 폰(2400x1080)에 9:16 영상 → 높이 맞춤이 자연스럽다
        let s = Screen { w_px: 2400, h_px: 1080, density: 2.625 };
        let l = layout(&s, 1080, 1920);
        assert_eq!(l.fit, FIT_HEIGHT);
        assert_eq!(l.top_dp, 30.0, "가로 화면은 위 바를 낮춘다");
    }

    #[test]
    fn layout_wide_fold_gets_two_columns() {
        let s = Screen { w_px: 2208, h_px: 1840, density: 2.0 }; // 폴드 펼침(1104x920dp)
        let l = layout(&s, 1920, 1080);
        assert!(l.wide);
        assert_eq!(l.columns, 2);
        assert_eq!(l.row_dp, 68.0);
        assert_eq!(l.key_dp, 50.0);
        assert_eq!(l.fit, FIT_WIDTH, "16:9 영상은 펼친 화면(1.2)보다 넓다");
        assert!((l.popup_dp - 330.0).abs() < 0.01);
    }

    #[test]
    fn layout_narrow_screen_shrinks() {
        let s = Screen { w_px: 720, h_px: 1280, density: 2.0 }; // 360x640dp
        let l = layout(&s, 640, 480); // 4:3 — 폰(0.5625)보다 넓다
        assert_eq!(l.key_dp, 46.0);
        assert_eq!(l.fit, FIT_WIDTH, "영상이 더 넓다");
        let s2 = Screen { w_px: 640, h_px: 1280, density: 2.0 }; // 320dp 폭
        let l2 = layout(&s2, 640, 480);
        assert_eq!(l2.key_dp, 42.0);
        assert_eq!(l2.list_info, 2);
        assert!((l2.pad_dp - 3.0).abs() < 0.01);
    }

    #[test]
    fn fit_when_ratio_close_fills_screen() {
        // 화면 1.78(16:9), 영상 2.0 → 12% 넓다 → 폭 맞춤
        let s = Screen { w_px: 1920, h_px: 1080, density: 2.0 };
        let l = layout(&s, 2000, 1000);
        assert_eq!(l.fit, FIT_WIDTH);
        // 화면 1.78, 영상 1.85 → 4% 차이 → 꽉 채우기(잘리는 게 거의 없다)
        let l2 = layout(&s, 1850, 1000);
        assert_eq!(l2.fit, FIT_FULL);
        // 화면 1.78, 영상 1.33 → 좁다 → 높이 맞춤
        let l3 = layout(&s, 640, 480);
        assert_eq!(l3.fit, FIT_HEIGHT);
    }

    #[test]
    fn buttons_ready_state() {
        let s = ButtonState {
            prepared: true,
            playing: true,
            has_prev: true,
            has_next: false,
            has_video: true,
            locked: false,
            error: false,
            gap: false,
            duration_ms: 60_000,
            position_ms: 1000,
        };
        let b = buttons(&s);
        assert!(b[BTN_PLAY].enabled);
        assert!(b[BTN_BACK10].enabled);
        assert!(b[BTN_PREV].enabled);
        assert!(!b[BTN_NEXT].enabled, "다음 편이 없으면 못 누른다");
        assert!(b[BTN_RATIO].enabled && b[BTN_ROT].enabled && b[BTN_LOCK].enabled);
        assert!(b[BTN_VOL].enabled && b[BTN_BRIGHT].enabled && b[BTN_CLOSE].enabled);
        assert!(!b[BTN_POS].enabled, "위치 칸은 읽기 전용");
        assert!(!b[BTN_CODEC].visible);
        assert!(!b[BTN_OTHER].visible);
    }

    #[test]
    fn buttons_before_ready() {
        let s = ButtonState::default();
        let b = buttons(&s);
        assert!(!b[BTN_PLAY].enabled);
        assert!(!b[BTN_BACK10].enabled);
        assert!(!b[BTN_SPEED].enabled);
        assert!(b[BTN_RATIO].enabled);
    }

    #[test]
    fn buttons_locked_only_unlock() {
        let s = ButtonState { locked: true, prepared: true, ..Default::default() };
        let b = buttons(&s);
        let visible: Vec<usize> = (0..BTN_COUNT).filter(|i| b[*i].visible).collect();
        assert_eq!(visible, vec![BTN_LOCK]);
    }

    #[test]
    fn buttons_gap_and_error() {
        let s = ButtonState { prepared: false, error: true, gap: true, ..Default::default() };
        let b = buttons(&s);
        assert!(b[BTN_CODEC].visible && b[BTN_CODEC].enabled);
        assert!(b[BTN_OTHER].visible && b[BTN_OTHER].enabled);
        let s2 = ButtonState { prepared: true, error: false, gap: false, duration_ms: 1000, ..Default::default() };
        let b2 = buttons(&s2);
        assert!(!b2[BTN_CODEC].visible && !b2[BTN_OTHER].visible);
    }

    fn items() -> Vec<Item> {
        let now = now_secs();
        vec![
            Item { name: "Trip.mp4".into(), size: 900_000_000, mtime: now - 3600, duration_ms: 20 * 60_000, ext: "mp4".into() },
            Item { name: "VID_0001.mkv".into(), size: 90_000_000, mtime: now - 86_400 * 3, duration_ms: 3 * 60_000, ext: "mkv".into() },
            Item { name: "old.avi".into(), size: 1_500_000_000, mtime: now - 86_400 * 40, duration_ms: 120 * 60_000, ext: "avi".into() },
            Item { name: "clip.ts".into(), size: 12_000_000, mtime: now - 600, duration_ms: 40_000, ext: "ts".into() },
        ]
    }

    #[test]
    fn query_empty_keeps_all() {
        let r = query("", &items());
        assert_eq!(r.keep.len(), 4);
    }

    #[test]
    fn query_by_name_and_ext() {
        let it = items();
        let r = query("trip", &it);
        assert_eq!(r.keep, vec![0]);
        let r2 = query("mp4", &it);
        assert_eq!(r2.keep, vec![0]);
        let r3 = query("ts", &it);
        assert_eq!(r3.keep, vec![3]);
    }

    #[test]
    fn query_duration_filter() {
        let it = items();
        let r = query("10분", &it);
        assert_eq!(r.keep, vec![0, 2], "20분·120분만");
        let r2 = query("1시간", &it);
        assert_eq!(r2.keep, vec![2]);
        let r3 = query("30초", &it);
        assert_eq!(r3.keep.len(), 4, "모두 30초보다 길다");
    }

    #[test]
    fn query_sort_longest_biggest() {
        let it = items();
        let r = query("긴", &it);
        assert_eq!(r.keep[0], 2, "가장 긴 것부터");
        let r2 = query("큰", &it);
        assert_eq!(r2.keep[0], 2, "가장 큰 것부터");
        assert_eq!(r2.keep[3], 3, "가장 작은 것이 마지막");
        let r3 = query("짧은", &it);
        assert_eq!(r3.keep[0], 3);
    }

    #[test]
    fn query_recent_and_week() {
        let it = items();
        let r = query("이번주", &it);
        assert_eq!(r.keep, vec![0, 1, 3], "40일 전 것은 빠진다");
        let r2 = query("오늘", &it);
        assert_eq!(r2.keep, vec![0, 3]);
        let r3 = query("최근", &it);
        assert_eq!(r3.keep[0], 3, "가장 최근이 먼저");
    }

    #[test]
    fn query_no_match() {
        let it = items();
        assert!(query("없는이름", &it).keep.is_empty());
        assert!(query("4k", &it).keep.is_empty());
    }

    #[test]
    fn minutes_parser() {
        assert_eq!(minutes("10분"), Some(600_000));
        assert_eq!(minutes("1시간"), Some(3_600_000));
        assert_eq!(minutes("30초"), Some(30_000));
        assert_eq!(minutes("분"), None);
        assert_eq!(minutes("0분"), None);
        assert_eq!(minutes("abc"), None);
    }

    #[test]
    fn codec_tables() {
        assert!(device_video(Codec::Avc));
        assert!(device_video(Codec::Mpeg2));
        assert!(!device_video(Codec::Wmv3));
        assert!(!device_video(Codec::Theora));
        assert!(engine_audio(Codec::Aac));
        assert!(engine_audio(Codec::Vorbis));
        assert!(!engine_audio(Codec::Ac3));
        assert!(!engine_audio(Codec::Opus));
        assert_eq!(codec_key(Codec::Eac3), "E-AC-3");
    }
}
