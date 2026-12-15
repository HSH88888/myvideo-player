//! Java(`com.hsh.myvideo.RustEngineNative`) ↔ Rust(`myvideo-core` engine) 다리.
//!
//! 두 갈래로 나뉜다.
//!   · 글자·목록 (`MyVideoCore`) — 예전 그대로: 시간·크기 글자, 정렬, 찾기, 이동
//!   · 재생 엔진 (`RustEngineNative`) — v1.1.0: 컨테이너 판별 · 트랙 정보 · 영상 패킷 · 오디오 PCM
//!
//! panic=abort 로 빌드하므로 여기서는 절대 panic 이 나면 안 된다 — 모든 값은 범위를 확인한 뒤
//! 쓰고, 이상하면 null/0/-1 을 돌려준다. 재생 세션은 전역 목록에 담고 손잡이(1부터)로 가리킨다.

use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::os::unix::io::FromRawFd;
use std::sync::{Mutex, OnceLock};

use jni::objects::{JByteArray, JClass, JLongArray, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jintArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use myvideo_core::demux::ReadSeek;
use myvideo_core::detect::{self, Container};
use myvideo_core::engine::Session;
use myvideo_core::{format, video, version};

// ────────────────────────────────────── 공통 도우미

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    match env.get_string(s) {
        Ok(v) => v.to_string_lossy().into_owned(),
        Err(_) => String::new(),
    }
}

fn jstrs(env: &mut JNIEnv, a: &JObjectArray) -> Vec<String> {
    let n = env.get_array_length(a).unwrap_or(0).max(0) as usize;
    let mut out = Vec::with_capacity(n);
    for i in 0..n {
        match env.get_object_array_element(a, i as i32) {
            Ok(o) => {
                let js = JString::from(o);
                out.push(jstr(env, &js));
            }
            Err(_) => out.push(String::new()),
        }
    }
    out
}

fn jlongs(env: &mut JNIEnv, a: &JLongArray) -> Vec<i64> {
    let n = env.get_array_length(a).unwrap_or(0).max(0) as usize;
    let mut buf = vec![0i64; n];
    if n > 0 {
        let _ = env.get_long_array_region(a, 0, &mut buf);
    }
    buf
}

fn jints(env: &mut JNIEnv, vals: &[i32]) -> jintArray {
    let arr = match env.new_int_array(vals.len() as i32) {
        Ok(a) => a,
        Err(_) => return std::ptr::null_mut(),
    };
    if !vals.is_empty() && env.set_int_array_region(&arr, 0, vals).is_err() {
        return std::ptr::null_mut();
    }
    arr.into_raw()
}

fn jbytes(env: &mut JNIEnv, vals: &[u8]) -> jbyteArray {
    match env.byte_array_from_slice(vals) {
        Ok(a) => a.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

fn jstring_or_null(env: &mut JNIEnv, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// 긴 배열(meta)에 값을 채운다 — 실패해도 조용히 넘어간다.
fn set_longs(env: &mut JNIEnv, a: &JLongArray, vals: &[i64]) {
    if vals.is_empty() {
        return;
    }
    let _ = env.set_long_array_region(a, 0, vals);
}

// ────────────────────────────────────── 재생 세션 목록

static SESSIONS: OnceLock<Mutex<Vec<Option<Session>>>> = OnceLock::new();

fn sessions() -> &'static Mutex<Vec<Option<Session>>> {
    SESSIONS.get_or_init(|| Mutex::new(Vec::new()))
}

/// 손잡이(1부터) → 세션. 잘못된 손잡이면 None.
fn with_session<R>(h: jlong, f: impl FnOnce(&mut Session) -> R) -> Option<R> {
    if h <= 0 {
        return None;
    }
    let mut list = sessions().lock().ok()?;
    let idx = (h - 1) as usize;
    let slot = list.get_mut(idx)?;
    match slot {
        Some(s) => Some(f(s)),
        None => None,
    }
}

fn store(s: Session) -> jlong {
    let mut list = match sessions().lock() {
        Ok(l) => l,
        Err(_) => return 0,
    };
    // 빈 자리를 먼저 쓴다
    for (i, slot) in list.iter_mut().enumerate() {
        if slot.is_none() {
            *slot = Some(s);
            return (i as jlong) + 1;
        }
    }
    list.push(Some(s));
    list.len() as jlong
}

/// 파일을 열어 세션을 만든다 — 크기·머리를 여기서 직접 잰다.
fn open_file(mut f: File, name: &str) -> jlong {
    let size = match f.seek(SeekFrom::End(0)) {
        Ok(n) => n,
        Err(_) => return 0,
    };
    if size < 8 {
        return 0;
    }
    let mut head = vec![0u8; 4096];
    let n = if f.seek(SeekFrom::Start(0)).is_ok() {
        let mut got = 0usize;
        while got < head.len() {
            match f.read(&mut head[got..]) {
                Ok(0) => break,
                Ok(k) => got += k,
                Err(_) => break,
            }
        }
        got
    } else {
        0
    };
    let container = detect::detect(&head[..n], name);
    let second = match f.try_clone() {
        Ok(s2) => Some(Box::new(s2) as Box<dyn ReadSeek>),
        Err(_) => None,
    };
    let session = match Session::open(Some(Box::new(f) as Box<dyn ReadSeek>), second, size, container, name) {
        Some(s) => s,
        None => return 0,
    };
    store(session)
}

// ────────────────────────────────────── 글자 (MyVideoCore)

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jstring_or_null(&mut env, &version())
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeTime(
    mut env: JNIEnv,
    _class: JClass,
    ms: jlong,
) -> jstring {
    jstring_or_null(&mut env, &format::time(ms))
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeSize(
    mut env: JNIEnv,
    _class: JClass,
    bytes: jlong,
) -> jstring {
    jstring_or_null(&mut env, &format::size(bytes))
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeCount(
    mut env: JNIEnv,
    _class: JClass,
    index: jint,
    count: jint,
) -> jstring {
    jstring_or_null(&mut env, &format::count(index, count))
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativePercent(
    mut env: JNIEnv,
    _class: JClass,
    f: jfloat,
) -> jstring {
    jstring_or_null(&mut env, &format::percent(f))
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeSortRecent(
    mut env: JNIEnv,
    _class: JClass,
    mtime: JLongArray,
    names: JObjectArray,
    paths: JObjectArray,
) -> jintArray {
    let t = jlongs(&mut env, &mtime);
    let n = jstrs(&mut env, &names);
    let p = jstrs(&mut env, &paths);
    let nr: Vec<&str> = n.iter().map(|s| s.as_str()).collect();
    let pr: Vec<&str> = p.iter().map(|s| s.as_str()).collect();
    let order = video::sort_recent(&t, &nr, &pr);
    let out: Vec<i32> = order.iter().map(|&i| i as i32).collect();
    jints(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeFilter(
    mut env: JNIEnv,
    _class: JClass,
    names: JObjectArray,
    query: JString,
) -> jintArray {
    let n = jstrs(&mut env, &names);
    let q = jstr(&mut env, &query);
    let nr: Vec<&str> = n.iter().map(|s| s.as_str()).collect();
    let keep = video::filter(&nr, &q);
    let out: Vec<i32> = keep.iter().map(|&i| i as i32).collect();
    jints(&mut env, &out)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeStep(
    _env: JNIEnv,
    _class: JClass,
    index: jint,
    count: jint,
    delta: jint,
) -> jint {
    video::step(index, count, delta)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_MyVideoCore_nativeClamp(
    _env: JNIEnv,
    _class: JClass,
    index: jint,
    count: jint,
) -> jint {
    video::clamp(index, count)
}

// ────────────────────────────────────── 재생 엔진 (RustEngineNative)

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeEngineVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jstring_or_null(&mut env, &version())
}

/// 머리 바이트로 컨테이너 이름 (`MP4`·`MKV`·`AVI`·`FLV`·`TS`·`OGG`·`ASF`·`MPG`·`RM`·"").
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeDetectFormat(
    mut env: JNIEnv,
    _class: JClass,
    head: JByteArray,
    name: JString,
) -> jstring {
    let len = env.get_array_length(&head).unwrap_or(0).max(0) as usize;
    let mut buf = vec![0i8; len];
    if len > 0 && env.get_byte_array_region(&head, 0, &mut buf).is_err() {
        return std::ptr::null_mut();
    }
    let bytes: Vec<u8> = buf.iter().map(|b| *b as u8).collect();
    let n = jstr(&mut env, &name);
    let c = detect::detect(&bytes, &n);
    jstring_or_null(&mut env, c.name())
}

/// 경로로 연다 — 호스트 시험·파일 경로 재생.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeOpenPath(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    name: JString,
) -> jlong {
    let p = jstr(&mut env, &path);
    if p.is_empty() {
        return 0;
    }
    let name = {
        let n = jstr(&mut env, &name);
        if n.is_empty() {
            p.clone()
        } else {
            n
        }
    };
    let f = match File::open(&p) {
        Ok(f) => f,
        Err(_) => return 0,
    };
    open_file(f, &name)
}

/// 파일 서술자로 연다 — `content://` 처럼 경로가 없는 파일. 서술자는 여기서 닫는다.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeOpenFd(
    mut env: JNIEnv,
    _class: JClass,
    fd: jint,
    name: JString,
) -> jlong {
    if fd < 0 {
        return 0;
    }
    let n = jstr(&mut env, &name);
    let f = unsafe { File::from_raw_fd(fd) };
    open_file(f, &n)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeClose(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) {
    if h <= 0 {
        return;
    }
    if let Ok(mut list) = sessions().lock() {
        let idx = (h - 1) as usize;
        if let Some(slot) = list.get_mut(idx) {
            *slot = None; // Session 이 떨어지며 파일도 닫힌다
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeContainer(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    let name = with_session(h, |s| s.info.container).unwrap_or("");
    jstring_or_null(&mut env, name)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeDuration(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jlong {
    with_session(h, |s| s.info.duration).unwrap_or(0)
}

/// `{width, height}` 또는 null.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeVideoSize(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jintArray {
    match with_session(h, |s| {
        if s.info.has_video {
            Some((s.info.width as i32, s.info.height as i32))
        } else {
            None
        }
    }) {
        Some(Some((w, hgt))) => jints(&mut env, &[w, hgt]),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeVideoMime(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    let mime = with_session(h, |s| s.info.video_mime.clone()).unwrap_or_default();
    jstring_or_null(&mut env, &mime)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeVideoLabel(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    let label = with_session(h, |s| s.info.video_label.to_string()).unwrap_or_default();
    jstring_or_null(&mut env, &label)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeAudioLabel(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    let label = with_session(h, |s| s.info.audio_label.to_string()).unwrap_or_default();
    jstring_or_null(&mut env, &label)
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeVideoSupported(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jboolean {
    match with_session(h, |s| {
        (s.info.has_video && s.info.video_supported) || (!s.info.has_video && s.info.has_audio)
    }) {
        Some(true) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}

/// `{sampleRate, channels}` 또는 null.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeAudioInfo(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jintArray {
    match with_session(h, |s| {
        if s.info.has_audio {
            Some((s.info.audio_rate as i32, s.info.audio_channels as i32))
        } else {
            None
        }
    }) {
        Some(Some((r, c))) => jints(&mut env, &[r, c]),
        _ => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeVideoCsd(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jbyteArray {
    let csd = with_session(h, |s| s.info.csd.clone()).unwrap_or_default();
    jbytes(&mut env, &csd)
}

/// 다음 영상 패킷 — `meta[0] = pts(ms)`, `meta[1] = 키프레임(1/0)`. 끝이면 null.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeReadVideo(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    meta: JLongArray,
) -> jbyteArray {
    let mut buf: Vec<u8> = Vec::new();
    let got = with_session(h, |s| s.read_video(&mut buf));
    match got {
        Some(Some((pts, key))) => {
            set_longs(&mut env, &meta, &[pts, if key { 1 } else { 0 }]);
            jbytes(&mut env, &buf)
        }
        _ => std::ptr::null_mut(),
    }
}

/// 소리 PCM(16비트 LE) 을 `out` 에 채운다 — 채운 바이트 수, `-1` 이면 소리 끝(더 없음).
/// `0` 은 "아직 없다"(시크 직후처럼 반쪽 패킷이라 풀리지 않았을 때) — 잠깐 뒤 다시 부른다.
/// `meta[0] = 지금 시각(ms)`.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeReadAudio(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    out: JByteArray,
    meta: JLongArray,
) -> jint {
    let cap = env.get_array_length(&out).unwrap_or(0).max(0) as usize;
    if cap == 0 {
        return 0;
    }
    let mut buf: Vec<u8> = Vec::with_capacity(cap);
    let got = with_session(h, |s| s.read_audio(&mut buf, cap));
    let n = match got {
        Some(Some(n)) => core::cmp::min(n, cap),
        Some(None) => return -1, // 소리 끝
        None => return -1,       // 세션이 없다
    };
    if n == 0 {
        return 0;
    }
    let pcm: Vec<i8> = buf[..n].iter().map(|b| *b as i8).collect();
    if env.set_byte_array_region(&out, 0, &pcm).is_err() {
        return 0;
    }
    let pts = with_session(h, |s| s.audio_pts()).unwrap_or(0);
    set_longs(&mut env, &meta, &[pts]);
    n as jint
}

/// 시크 — 목표(ms) 이하의 키프레임으로.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeSeek(
    _env: JNIEnv,
    _class: JClass,
    h: jlong,
    ms: jlong,
) -> jboolean {
    match with_session(h, |s| s.seek(ms)) {
        Some(true) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}

/// 영상/소리 코덱 이름 — `{"H.264", "AAC"}`.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeLabels(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
) -> jstring {
    let s = with_session(h, |s| {
        let (v, a) = s.labels();
        if a.is_empty() {
            v
        } else if v.is_empty() {
            a
        } else {
            format!("{} + {}", v, a)
        }
    })
    .unwrap_or_default();
    jstring_or_null(&mut env, &s)
}

/// 컨테이너 이름 → 번호(시험·기록용). 모르면 -1.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeContainerId(
    mut env: JNIEnv,
    _class: JClass,
    name: JString,
) -> jint {
    let n = jstr(&mut env, &name);
    let c = detect::by_ext(&n);
    match c {
        Container::Unknown => -1,
        _ => c as jint,
    }
}

/// 남은 글자 상수 — Java 시험이 컨테이너 이름을 그대로 견줄 수 있게.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeLibraryReady(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    JNI_TRUE
}

// ────────────────────────────────────── 두뇌 (brain)

use myvideo_core::brain::{self, ButtonState, Facts, Item, Screen};

fn fmt_plan(p: &brain::PlayPlan) -> String {
    let (gl, gv, gm) = match &p.gap {
        Some(g) => (g.label.to_string(), if g.video { "1" } else { "0" }, g.message.clone()),
        None => (String::new(), "0", String::new()),
    };
    format!(
        "route={};buffer={};audio={};clock={};speed={:.2};reason={};gap={};gapVideo={};gapMsg={}",
        p.route.code(),
        p.buffer_ms,
        p.audio.code(),
        if p.audio_clock { 1 } else { 0 },
        p.speed,
        p.reason,
        gl,
        gv,
        gm
    )
}

/// 확장자만으로 갈 길 — 재생기를 열기 전에.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainPreflight(
    mut env: JNIEnv,
    _class: JClass,
    ext: JString,
) -> jint {
    let e = jstr(&mut env, &ext);
    brain::preflight(&e).code()
}

/// 재생 계획 — `route`(0 MediaPlayer·1 Rust·2 불가), `buffer`(ms), `audio`(0 기기·1 PCM·2 무음·3 없음).
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainPlan(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    media_error: jboolean,
) -> jstring {
    let plan = with_session(h, |s| s.plan(media_error != JNI_FALSE));
    match plan {
        Some(p) => jstring_or_null(&mut env, &fmt_plan(&p)),
        _ => jstring_or_null(&mut env, ""),
    }
}

/// 두뇌의 재생 계획(이름·확장자만으로 · 세션이 없을 때).
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainPlanFor(
    mut env: JNIEnv,
    _class: JClass,
    name: JString,
) -> jstring {
    let n = jstr(&mut env, &name);
    let mut f = Facts::new(&video::ext_of(&n));
    f.container = detect::by_ext(&n);
    let p = brain::plan(&f);
    jstring_or_null(&mut env, &fmt_plan(&p))
}

/// 코덱 진단 — 세션 없이(파일을 못 열었을 때) 확장자·컨테이너로 짐작.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainGap(
    mut env: JNIEnv,
    _class: JClass,
    name: JString,
) -> jstring {
    let n = jstr(&mut env, &name);
    let mut f = Facts::new(&video::ext_of(&n));
    f.container = detect::by_ext(&n);
    f.demux_error = !f.container.demuxable();
    match brain::diagnose(&f) {
        Some(g) => {
            let s = format!("codec={};video={};label={};detail={};msg={}", g.codec.label(), if g.video { 1 } else { 0 }, g.label, g.detail, g.message);
            jstring_or_null(&mut env, &s)
        }
        None => jstring_or_null(&mut env, ""),
    }
}

/// 화면·영상 비율 → 배치 조율값.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainLayout(
    mut env: JNIEnv,
    _class: JClass,
    h: jlong,
    w_px: jint,
    h_px: jint,
    density: jfloat,
) -> jstring {
    let (vw, vh) = with_session(h, |s| (s.info.width, s.info.height)).unwrap_or((0, 0));
    let s = Screen { w_px, h_px, density };
    let l = brain::layout(&s, vw, vh);
    let out = format!(
        "fit={};top={};key={};gap={};pad={};popup={};cols={};row={};info={};wide={};screenAr={:.3};videoAr={:.3}",
        l.fit, l.top_dp, l.key_dp, l.gap_dp, l.pad_dp, l.popup_dp, l.columns, l.row_dp, l.list_info,
        if l.wide { 1 } else { 0 }, l.screen_ar, l.video_ar
    );
    jstring_or_null(&mut env, &out)
}

/// 지금 상태 → 단추 15개의 (보임<<1 | 누를 수 있음).
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainButtons(
    _env: JNIEnv,
    _class: JClass,
    prepared: jboolean,
    playing: jboolean,
    has_prev: jboolean,
    has_next: jboolean,
    has_video: jboolean,
    locked: jboolean,
    error: jboolean,
    gap: jboolean,
    duration_ms: jlong,
    position_ms: jlong,
) -> jintArray {
    let st = ButtonState {
        prepared: prepared != JNI_FALSE,
        playing: playing != JNI_FALSE,
        has_prev: has_prev != JNI_FALSE,
        has_next: has_next != JNI_FALSE,
        has_video: has_video != JNI_FALSE,
        locked: locked != JNI_FALSE,
        error: error != JNI_FALSE,
        gap: gap != JNI_FALSE,
        duration_ms,
        position_ms,
    };
    let btns = brain::buttons(&st);
    let mut out = [0i32; brain::BTN_COUNT];
    for i in 0..brain::BTN_COUNT {
        out[i] = ((btns[i].visible as i32) << 1) | (btns[i].enabled as i32);
    }
    let mut env = _env;
    jints(&mut env, &out)
}

fn items_from(env: &mut JNIEnv, names: JObjectArray, sizes: JLongArray, times: JLongArray, durs: JLongArray, exts: JObjectArray) -> Vec<Item> {
    let ns = jstrs(env, &names);
    let ss = jlongs(env, &sizes);
    let ts = jlongs(env, &times);
    let ds = jlongs(env, &durs);
    let es = jstrs(env, &exts);
    let n = ns.len();
    let mut out = Vec::with_capacity(n);
    for i in 0..n {
        out.push(Item {
            name: ns.get(i).cloned().unwrap_or_default(),
            size: ss.get(i).copied().unwrap_or(0),
            mtime: ts.get(i).copied().unwrap_or(0),
            duration_ms: ds.get(i).copied().unwrap_or(0),
            ext: es.get(i).cloned().unwrap_or_default(),
        });
    }
    out
}

/// "10분", "mp4", "큰" 같은 말 → 목록에서 남길 번호.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainQuery(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    names: JObjectArray,
    sizes: JLongArray,
    times: JLongArray,
    durs: JLongArray,
    exts: JObjectArray,
) -> jintArray {
    let q = jstr(&mut env, &text);
    let items = items_from(&mut env, names, sizes, times, durs, exts);
    let r = brain::query(&q, &items);
    let out: Vec<i32> = r.keep.iter().map(|&i| i as i32).collect();
    jints(&mut env, &out)
}

/// 질의 설명 — "10분 이상 · 큰 것부터".
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainQueryNote(
    mut env: JNIEnv,
    _class: JClass,
    text: JString,
    names: JObjectArray,
    sizes: JLongArray,
    times: JLongArray,
    durs: JLongArray,
    exts: JObjectArray,
) -> jstring {
    let q = jstr(&mut env, &text);
    let items = items_from(&mut env, names, sizes, times, durs, exts);
    let r = brain::query(&q, &items);
    jstring_or_null(&mut env, &r.note)
}

/// 두뇌 버전 — 상태줄·시험.
#[no_mangle]
pub extern "system" fn Java_com_hsh_myvideo_RustEngineNative_nativeBrainVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    jstring_or_null(&mut env, "myvideo-brain 1.1.0")
}
