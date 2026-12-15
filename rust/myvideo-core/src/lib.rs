//! MyVideo Player 의 두뇌 — 목록 계산과 **전 포맷 재생 엔진**을 담은 순수 Rust.
//!
//!   · [`format`] — `0:07`·`1:02:03`, `812B`·`1.4G`, `3 / 12`, `50%`
//!   · [`video`]  — 동영상 확장자(22개), 최신순 정렬, 이름 찾기, 목록 이동
//!   · [`detect`] — 매직바이트로 컨테이너 판별 (MP4·MKV·AVI·FLV·TS·OGG·ASF·PS·RM)
//!   · [`codec`]  — 코덱 이름 → `MediaCodec` MIME · CSD(avcC/hvcC → Annex-B)
//!   · [`demux`]  — 순수 Rust 디먹서 6종 (ISOBMFF·Matroska·RIFF·FLV·MPEG-TS·OGG)
//!   · [`audio`]  — 순수 Rust 오디오 디코딩(symphonia) → 16비트 PCM
//!   · [`engine`] — 영상/소리 두 갈래 재생 세션(열기·패킷·시크·닫기)
//!   · [`brain`]  — 조율 두뇌: 재생 경로·코덱 진단·화면 배치·단추 구성·목록 질의
//!
//! 안드로이드에 기대는 것은 화면 쪽 `MediaCodec`(하드웨어 디코딩 → Surface)과 소리 출력
//! `AudioTrack` 뿐이고, 파일 해석·패킷·시각·코덱 설정은 모두 여기서 끝난다.
//!
//! 같은 규칙이 Java 쪽(`VideoFmt.java`·`MyVideoCore.java`·`MediaNames.java`)에도 있다.
//! Rust 를 못 읽는 자리에서는 Java 가 같은 값을 내야 하므로, 두 쪽의 시험(`cargo test` ·
//! JVM 단위 시험)이 같은 값을 확인한다.

pub mod audio;
pub mod brain;
pub mod codec;
pub mod demux;
pub mod detect;
pub mod engine;
pub mod format;
pub mod video;

/// 엔진 이름 — 화면 상태줄·시험에서 쓴다.
pub const CORE_NAME: &str = "myvideo-core 1.1.0";

/// 엔진 버전 글자.
pub fn version() -> String {
    CORE_NAME.to_string()
}
