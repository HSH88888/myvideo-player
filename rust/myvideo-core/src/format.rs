//! 재생기·목록에 보여 주는 글자.
//!
//! Java 쪽 `VideoFmt.java` 와 **같은 규칙**이다. 반올림은 양쪽 모두 4사5입(0.5 는 올림)으로
//! 맞춰, 기기에서 Rust 를 쓰든 못 쓰든 같은 글자가 나오게 한다.
//!
//!   `0:07` · `12:34` · `1:02:03`
//!   `812B` · `128K` · `1.4M` · `3.2G` · `1.0T`
//!   `3 / 12` · `50%`

/// `0:07` · `12:34` · `1:02:03` — 음수는 0 으로 본다.
pub fn time(ms: i64) -> String {
    let ms = if ms < 0 { 0 } else { ms };
    let total = ms / 1000;
    let h = total / 3600;
    let m = (total % 3600) / 60;
    let s = total % 60;
    if h > 0 {
        format!("{}:{:02}:{:02}", h, m, s)
    } else {
        format!("{}:{:02}", m, s)
    }
}

/// 재생기 위 글자 — `0:07 / 3:45`.
pub fn clock(pos_ms: i64, duration_ms: i64) -> String {
    format!("{} / {}", time(pos_ms), time(duration_ms))
}

/// 소수 한 자리, 4사5입(0.05 는 올림).
fn one_decimal(v: f64) -> String {
    let n = (v * 10.0 + 0.5).floor() as i64;
    format!("{}.{}", n / 10, (n % 10).abs())
}

/// 1024 단위 크기 — `812B` `128K` `1.4M` `3.2G` `1.0T`.
pub fn size(bytes: i64) -> String {
    let b = if bytes < 0 { 0 } else { bytes };
    if b < 1024 {
        return format!("{}B", b);
    }
    let k = b as f64 / 1024.0;
    if k < 1024.0 {
        let n = (k + 0.5).floor() as i64;
        return format!("{}K", n);
    }
    let m = k / 1024.0;
    if m < 1024.0 {
        return format!("{}M", one_decimal(m));
    }
    let g = m / 1024.0;
    if g < 1024.0 {
        return format!("{}G", one_decimal(g));
    }
    format!("{}T", one_decimal(g / 1024.0))
}

/// `3 / 12` — 범위 밖 번호는 목록 안으로 붙잡는다. 빈 목록은 `0 / 0`.
pub fn count(index: i32, count: i32) -> String {
    if count <= 0 {
        return "0 / 0".to_string();
    }
    let i = if index < 0 {
        0
    } else if index > count - 1 {
        count - 1
    } else {
        index
    };
    format!("{} / {}", i + 1, count)
}

/// `50%` — 0~1 을 반올림해 백분율로.
pub fn percent(f: f32) -> String {
    let v = if f.is_nan() {
        0.0
    } else if f < 0.0 {
        0.0
    } else if f > 1.0 {
        1.0
    } else {
        f
    };
    format!("{}%", (v * 100.0 + 0.5).floor() as i64)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn time_short_and_long() {
        assert_eq!(time(0), "0:00");
        assert_eq!(time(7_000), "0:07");
        assert_eq!(time(754_000), "12:34");
        assert_eq!(time(3_723_000), "1:02:03");
        assert_eq!(time(-500), "0:00");
        assert_eq!(time(59_999), "0:59");
    }

    #[test]
    fn clock_shows_both() {
        assert_eq!(clock(7_000, 225_000), "0:07 / 3:45");
        assert_eq!(clock(0, 0), "0:00 / 0:00");
    }

    #[test]
    fn size_units() {
        assert_eq!(size(0), "0B");
        assert_eq!(size(812), "812B");
        assert_eq!(size(1023), "1023B");
        assert_eq!(size(1024), "1K");
        assert_eq!(size(130_000), "127K");
        assert_eq!(size(1024 * 1024), "1.0M");
        assert_eq!(size(1_468_006), "1.4M");
        assert_eq!(size(3_435_973_837), "3.2G");
        assert_eq!(size(-5), "0B");
    }

    #[test]
    fn count_label() {
        assert_eq!(count(0, 12), "1 / 12");
        assert_eq!(count(11, 12), "12 / 12");
        assert_eq!(count(-3, 12), "1 / 12");
        assert_eq!(count(99, 12), "12 / 12");
        assert_eq!(count(0, 0), "0 / 0");
    }

    #[test]
    fn percent_label() {
        assert_eq!(percent(0.5), "50%");
        assert_eq!(percent(0.0), "0%");
        assert_eq!(percent(1.0), "100%");
        assert_eq!(percent(1.7), "100%");
        assert_eq!(percent(-0.2), "0%");
    }
}
