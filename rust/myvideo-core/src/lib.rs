//! MyVideo Player 의 두뇌 — 동영상 목록과 재생기에 필요한 계산만 담은 순수 Rust.
//!
//! 외부 crate 를 쓰지 않는다(안드로이드 JNI 다리 `myvideo-jni` 만 `jni` crate 하나).
//!
//!   · [`format`] — `0:07`·`1:02:03`, `812B`·`1.4G`, `3 / 12`, `50%`
//!   · [`video`]  — 동영상 확장자, 최신순 정렬, 이름 찾기, 목록 이동(이전/다음)
//!
//! 같은 규칙이 Java 쪽(`VideoFmt.java`·`MyVideoCore.java`)에도 있다. Rust 를 못 읽는 자리에서는
//! Java 가 같은 값을 내야 하므로, 두 쪽의 시험(`cargo test` · JVM 단위 시험)이 같은 값을 확인한다.

pub mod format;
pub mod video;

/// 엔진 이름 — 화면 상태줄·시험에서 쓴다.
pub const CORE_NAME: &str = "myvideo-core 1.0.0";

/// 엔진 버전 글자.
pub fn version() -> String {
    CORE_NAME.to_string()
}
