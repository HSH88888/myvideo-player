//! 동영상 목록 규칙 — 확장자, 최신순 정렬, 이름 찾기, 목록 이동.
//!
//! Java 쪽 `MediaNames.java`·`MyVideoCore.java`·`VideoCatalog.java` 와 같은 규칙이다.
//!
//!   · 여는 확장자 : `mp4 mkv webm mov avi 3gp m4v ts m2ts mts flv f4v wmv asf ogv
//!                   mpg mpeg vob rm rmvb divx xvid` (v1.1.0 — 전 포맷)
//!   · 최신순      : 수정 시각 내림차순 → 이름(소문자) 오름차순 → 이름 → 경로
//!   · 이름 찾기   : 이름에 그 글자가 들어 있으면(대소문자 무시) 원래 순서대로
//!   · 목록 이동   : `step` 은 목록 밖으로 나가면 -1(끝에서 멈춘다), `clamp` 는 안으로 붙잡는다

/// 앱이 동영상으로 여는 확장자 — `MediaNames.VIDEO_EXTS` 와 같다(v1.1.0 — 22개).
pub const VIDEO_EXTS: [&str; 22] = [
    "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "m2ts", "mts", "flv", "f4v",
    "wmv", "asf", "ogv", "mpg", "mpeg", "vob", "rm", "rmvb", "divx", "xvid",
];

/// 경로·이름의 확장자(점 없이, 소문자). 없으면 "".
pub fn ext_of(path_or_name: &str) -> String {
    let no_query = match path_or_name.find('?') {
        Some(i) => &path_or_name[..i],
        None => path_or_name,
    };
    let base = match no_query.rfind('/') {
        Some(i) => &no_query[i + 1..],
        None => no_query,
    };
    match base.rfind('.') {
        Some(i) if i > 0 && i + 1 < base.len() => base[i + 1..].to_lowercase(),
        _ => String::new(),
    }
}

/// 이 이름이 동영상인가.
pub fn is_video(path_or_name: &str) -> bool {
    let e = ext_of(path_or_name);
    VIDEO_EXTS.iter().any(|x| *x == e)
}

/// 최신순 정렬 — 돌려주는 값은 **원래 목록의 번호**를 새 순서대로 늘어놓은 것이다.
///
/// 세 배열의 길이가 다르면 짧은 쪽에 맞춘다(빠진 값은 빈 문자열·0 으로 본다).
pub fn sort_recent(mtime: &[i64], names: &[&str], paths: &[&str]) -> Vec<usize> {
    let n = mtime.len();
    let mut idx: Vec<usize> = (0..n).collect();
    let name_at = |i: usize| -> &str { names.get(i).copied().unwrap_or("") };
    let path_at = |i: usize| -> &str { paths.get(i).copied().unwrap_or("") };
    idx.sort_by(|&a, &b| {
        let ma = mtime.get(a).copied().unwrap_or(0);
        let mb = mtime.get(b).copied().unwrap_or(0);
        if ma != mb {
            return mb.cmp(&ma); // 시각 내림차순
        }
        let na = name_at(a);
        let nb = name_at(b);
        let la = na.to_lowercase();
        let lb = nb.to_lowercase();
        la.cmp(&lb)
            .then_with(|| na.cmp(nb))
            .then_with(|| path_at(a).cmp(path_at(b)))
    });
    idx
}

/// 이름에 `query` 가 든 번호만, 원래 순서대로. 빈 검색어면 전부.
pub fn filter(names: &[&str], query: &str) -> Vec<usize> {
    let q = query.trim().to_lowercase();
    if q.is_empty() {
        return (0..names.len()).collect();
    }
    names
        .iter()
        .enumerate()
        .filter(|(_, n)| n.to_lowercase().contains(&q))
        .map(|(i, _)| i)
        .collect()
}

/// 목록에서 `delta` 칸 — 목록 밖이면 -1.
pub fn step(index: i32, count: i32, delta: i32) -> i32 {
    if count <= 0 || index < 0 {
        return -1;
    }
    let i = index + delta;
    if i < 0 || i >= count {
        -1
    } else {
        i
    }
}

/// 0 ~ count-1 로 붙잡기 (빈 목록이면 0).
pub fn clamp(index: i32, count: i32) -> i32 {
    if count <= 0 {
        return 0;
    }
    if index < 0 {
        return 0;
    }
    if index > count - 1 {
        return count - 1;
    }
    index
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extensions() {
        assert!(is_video("a.mp4"));
        assert!(is_video("/storage/emulated/0/DCIM/Camera/VID_20261214.MP4"));
        assert!(is_video("b.mkv"));
        assert!(is_video("c.webm"));
        assert!(is_video("d.mov"));
        assert!(is_video("e.3gp"));
        assert!(is_video("f.m4v"));
        assert!(is_video("g.ts"));
        assert!(is_video("h.m2ts"));
        assert!(is_video("i.mts"));
        assert!(is_video("j.flv"));
        assert!(is_video("k.f4v"));
        assert!(is_video("l.wmv"));
        assert!(is_video("m.asf"));
        assert!(is_video("n.ogv"));
        assert!(is_video("o.mpg"));
        assert!(is_video("p.mpeg"));
        assert!(is_video("q.vob"));
        assert!(is_video("r.rm"));
        assert!(is_video("s.rmvb"));
        assert!(is_video("t.divx"));
        assert!(is_video("u.xvid"));
        assert!(is_video("/storage/emulated/0/Movies/OLD_VHS.MPEG"));
        assert!(!is_video("g.jpg"));
        assert!(!is_video("v.txt"));
        assert!(!is_video("w.mp3"));
        assert!(!is_video("h"));
        assert!(!is_video(".mp4"));
        assert_eq!(ext_of("/a/b/c.MP4"), "mp4");
        assert_eq!(ext_of("content://media/external/video/media/42"), "");
    }

    #[test]
    fn newest_first_then_name() {
        let mtime = [100, 300, 300, 50];
        let names = ["c.mp4", "b.mp4", "a.mp4", "d.mp4"];
        let paths = ["/x/c.mp4", "/x/b.mp4", "/x/a.mp4", "/x/d.mp4"];
        // 300 두 개는 이름순(a, b), 그다음 100(c), 50(d)
        assert_eq!(sort_recent(&mtime, &names, &paths), vec![2, 1, 0, 3]);
    }

    #[test]
    fn same_name_falls_back_to_path() {
        let mtime = [10, 10];
        let names = ["a.mp4", "a.mp4"];
        let paths = ["/b/a.mp4", "/a/a.mp4"];
        assert_eq!(sort_recent(&mtime, &names, &paths), vec![1, 0]);
    }

    #[test]
    fn search_by_name() {
        let names = ["IMG_0421.mp4", "VID_20261214.mp4", "Trip.MP4"];
        assert_eq!(filter(&names, "vid"), vec![1]);
        assert_eq!(filter(&names, "mp4"), vec![0, 1, 2]);
        assert_eq!(filter(&names, "  "), vec![0, 1, 2]);
        assert_eq!(filter(&names, "없는이름"), Vec::<usize>::new());
    }

    #[test]
    fn playlist_navigation() {
        assert_eq!(step(0, 3, 1), 1);
        assert_eq!(step(2, 3, 1), -1); // 끝에서 멈춘다
        assert_eq!(step(0, 3, -1), -1);
        assert_eq!(step(-1, 3, 1), -1);
        assert_eq!(step(0, 0, 1), -1);
        assert_eq!(clamp(-5, 3), 0);
        assert_eq!(clamp(9, 3), 2);
        assert_eq!(clamp(1, 3), 1);
        assert_eq!(clamp(0, 0), 0);
    }
}
