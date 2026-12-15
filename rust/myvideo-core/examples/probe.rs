//! 파일 하나를 열어 무엇이 들었는지 확인하는 손전등.
//!
//! ```sh
//! cd rust && cargo run -p myvideo-core --example probe -- /경로/동영상.mkv
//! ```
//!
//! 기기 없이도 디먹서가 실제 파일에서 트랙·코덱·시각·오디오 PCM 을 제대로 꺼내는지 본다.

use std::env;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};

use myvideo_core::detect;
use myvideo_core::engine::Session;

fn main() {
    let path = match env::args().nth(1) {
        Some(p) => p,
        None => {
            eprintln!("쓰기: probe <파일>");
            return;
        }
    };
    let mut f = match File::open(&path) {
        Ok(f) => f,
        Err(e) => {
            eprintln!("열지 못했습니다: {}", e);
            return;
        }
    };
    let size = f.seek(SeekFrom::End(0)).unwrap_or(0);
    let mut head = vec![0u8; 4096];
    let mut got = 0usize;
    if f.seek(SeekFrom::Start(0)).is_ok() {
        while got < head.len() {
            match f.read(&mut head[got..]) {
                Ok(0) => break,
                Ok(n) => got += n,
                Err(_) => break,
            }
        }
    }
    let container = detect::detect(&head[..got], &path);
    println!("파일: {} ({} 바이트)", path, size);
    println!("컨테이너: {} ({:?})", container.name(), container);

    if f.seek(SeekFrom::Start(0)).is_err() {
        println!("되감기 실패");
        return;
    }
    let second = f.try_clone().ok();
    let mut s = match Session::open(
        Some(Box::new(f)),
        second.map(|x| Box::new(x) as Box<dyn myvideo_core::demux::ReadSeek>),
        size,
        container,
        &path,
    ) {
        Some(s) => s,
        None => {
            println!("열지 못했습니다 (디먹서 없음·트랙 없음)");
            return;
        }
    };
    println!("길이: {} ms", s.info.duration);
    let plan = s.plan(false);
    println!(
        "두뇌: 경로={:?} 버퍼={}ms 소리={:?} 시계={} ({})",
        plan.route, plan.buffer_ms, plan.audio, if plan.audio_clock { "소리" } else { "벽시계" }, plan.reason
    );
    if let Some(g) = plan.gap {
        println!("코덱 부족: {} — {}", g.label, g.message);
    }
    println!(
        "영상: {} {}x{} mime={} 지원={} csd={} 바이트",
        s.info.video_label,
        s.info.width,
        s.info.height,
        s.info.video_mime,
        s.info.video_supported,
        s.info.csd.len()
    );
    println!(
        "소리: {} {}Hz {}ch",
        s.info.audio_label, s.info.audio_rate, s.info.audio_channels
    );

    // 전체 트랙 목록(진단용)
    if let Ok(mut f2) = File::open(&path) {
        if let Some(d) = myvideo_core::demux::open(Box::new(f2.try_clone().unwrap_or(f2)), size, container) {
            for t in d.tracks() {
                println!(
                    "  · 트랙 {} {:?} {:?} {}x{} {}Hz {}ch extra={} csd={}",
                    t.id, t.kind, t.codec, t.width, t.height, t.sample_rate, t.channels, t.extra.len(), t.csd.len()
                );
            }
        }
    }

    let mut buf = Vec::new();
    let mut n = 0;
    let mut last = -1i64;
    let mut backwards = 0;
    let mut key = 0;
    let mut first = -1i64;
    while let Some((pts, k)) = s.read_video(&mut buf) {
        if first < 0 {
            first = pts;
        }
        if pts + 500 < last {
            backwards += 1;
        }
        last = pts;
        if k {
            key += 1;
        }
        n += 1;
        if n > 2_000_000 {
            break;
        }
    }
    println!(
        "영상 패킷: {}개 (첫 {} ms, 끝 {} ms, 키프레임 {}, 시각 역행 {})",
        n, first, last, key, backwards
    );

    // 시크 — 가운데로 옮겨 첫 패킷이 목표 이하의 키프레임인지 본다
    if s.info.duration > 0 {
        let target = s.info.duration / 2;
        if s.seek(target) {
            let mut b2 = Vec::new();
            match s.read_video(&mut b2) {
                Some((pts, k)) => println!(
                    "시크 {} ms → 첫 패킷 {} ms (키프레임 {})",
                    target, pts, k
                ),
                None => println!("시크 {} ms → 패킷 없음", target),
            }
        } else {
            println!("시크 실패");
        }
    }

    let mut pcm = Vec::new();
    let mut total = 0usize;
    let mut rounds = 0;
    loop {
        let got = match s.read_audio(&mut pcm, 64 * 1024) {
            Some(n) => n,
            None => break,
        };
        if got == 0 {
            rounds += 1;
            if rounds > 20 {
                break;
            }
            continue;
        }
        total += got;
        pcm.clear();
        rounds += 1;
        if rounds > 1_000_000 {
            break;
        }
    }
    println!(
        "소리 PCM: {} 바이트 ({} ms @ {}Hz)",
        total,
        if s.info.audio_rate > 0 {
            total as i64 / 2 / (s.info.audio_channels.max(1) as i64) * 1000 / s.info.audio_rate as i64
        } else {
            0
        },
        s.info.audio_rate
    );
}
