//! Java(`com.hsh.myvideo.MyVideoCore`) ↔ Rust(`myvideo-core`) 다리.
//!
//! panic=abort 로 빌드하므로 여기서는 절대 panic 이 나면 안 된다 — 배열 길이·범위는 모두
//! 확인한 뒤에 쓴다. 값이 이상하면 빈 값(null/빈 배열)을 돌려주고, Java 쪽이 자기 계산으로 넘어간다.

use jni::objects::{JClass, JLongArray, JObjectArray, JString};
use jni::sys::{jfloat, jint, jintArray, jlong, jstring};
use jni::JNIEnv;

use myvideo_core::{format, video, version};

/// Java 문자열 하나 읽기 — 실패하면 빈 문자열.
fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    match env.get_string(s) {
        Ok(v) => v.to_string_lossy().into_owned(),
        Err(_) => String::new(),
    }
}

/// 문자열 배열 읽기 — 길이는 Java 가 준 그대로.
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

/// long 배열 읽기.
fn jlongs(env: &mut JNIEnv, a: &JLongArray) -> Vec<i64> {
    let n = env.get_array_length(a).unwrap_or(0).max(0) as usize;
    let mut buf = vec![0i64; n];
    if n > 0 {
        let _ = env.get_long_array_region(a, 0, &mut buf);
    }
    buf
}

/// int 배열로 돌려주기 — 실패하면 null.
fn jints(env: &mut JNIEnv, vals: &[i32]) -> jintArray {
    let arr = match env.new_int_array(vals.len() as i32) {
        Ok(a) => a,
        Err(_) => return std::ptr::null_mut(),
    };
    if !vals.is_empty() {
        if env.set_int_array_region(&arr, 0, vals).is_err() {
            return std::ptr::null_mut();
        }
    }
    arr.into_raw()
}

fn jstring_or_null(env: &mut JNIEnv, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

// ────────────────────────────────────── 글자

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

// ────────────────────────────────────── 목록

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
