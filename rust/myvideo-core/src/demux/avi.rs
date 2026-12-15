//! AVI(RIFF) — `hdrl` 의 스트림 정보와 `movi` 의 청크 목록.
//!
//! `strh`/`strf` 에서 스트림(영상 `vids`·소리 `auds`)과 코덱(FourCC·WAVE_FORMAT)을 읽고,
//! `idx1`(있으면) 또는 `movi` 를 훑어 만든 청크 목록으로 패킷을 꺼낸다.
//!
//! AVI 는 대개 모든 영상 청크가 독립 프레임이라, 시크는 청크 단위로 곧장 뛴다.

use super::{le16, le32, Demuxer, Kind, Packet, ReadSeek, Src, Track};
use crate::codec::{self, Codec};
use crate::detect::Container;

#[derive(Clone, Copy, Debug)]
struct Chunk {
    off: u64,
    size: u32,
    stream: usize,
    pts: i64,
    key: bool,
}

struct StreamInfo {
    kind: Kind,
    scale: u32,
    rate: u32,
    sample_size: u32,
    avg_bytes: u32,
    index: usize,
}

pub struct AviDemuxer {
    src: Src,
    tracks: Vec<Track>,
    chunks: Vec<Chunk>,
    cursor: usize,
    duration: i64,
}

impl AviDemuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<AviDemuxer> {
        let mut src = Src::new(f, size);
        let mut head = [0u8; 12];
        if !src.read_at(0, &mut head) {
            return None;
        }
        if &head[0..4] != b"RIFF" || &head[8..12] != b"AVI " {
            return None;
        }
        let riff_end = core::cmp::min(size, le32(&head, 4).unwrap_or(0) as u64 + 8);

        let mut tracks: Vec<Track> = Vec::new();
        let mut streams: Vec<StreamInfo> = Vec::new();
        let mut movi_start = 0u64;
        let mut movi_end = 0u64;
        let mut idx1: Option<(u64, u64)> = None;
        let mut total_frames = 0u32;
        let mut usec_per_frame = 0u32;

        // ── 머리 상자들
        let mut p = 12u64;
        while p + 8 <= riff_end {
            let mut h = [0u8; 12];
            if !src.read_at(p, &mut h[..8]) {
                break;
            }
            let size = le32(&h, 4).unwrap_or(0) as u64;
            match &h[0..4] {
                b"LIST" => {
                    if !src.read_at(p + 8, &mut h[8..12]) {
                        break;
                    }
                    match &h[8..12] {
                        b"hdrl" => {
                            parse_hdrl(
                                &mut src,
                                p + 12,
                                core::cmp::min(p + 8 + size, riff_end),
                                &mut tracks,
                                &mut streams,
                                &mut total_frames,
                                &mut usec_per_frame,
                            );
                        }
                        b"movi" => {
                            movi_start = p + 12;
                            movi_end = core::cmp::min(p + 8 + size, riff_end);
                        }
                        _ => {}
                    }
                }
                b"idx1" => {
                    idx1 = Some((p + 8, core::cmp::min(p + 8 + size, riff_end)));
                }
                _ => {}
            }
            let next = p + 8 + size + (size & 1);
            if next <= p {
                break;
            }
            p = next;
        }
        if streams.is_empty() || movi_start == 0 {
            return None;
        }

        // ── 청크 목록 (`idx1` 우선, 이상하면 `movi` 를 직접 훑는다)
        let mut chunks: Vec<Chunk> = Vec::new();
        if let Some((start, end)) = idx1 {
            let (added, missed) = read_idx1(&mut src, start, end, movi_start, &streams, &mut chunks);
            if added == 0 || missed > added {
                chunks.clear();
            }
        }
        if chunks.is_empty() {
            scan_movi(&mut src, movi_start, movi_end, &streams, &mut chunks);
        }
        if chunks.is_empty() {
            return None;
        }

        // ── 소리 스트림의 초당 바이트 — `strf` 가 0 으로 적힌 파일(ffmpeg 이 흔히 그렇다)은
        //    전체 소리 바이트와 영상 길이로 어림한다.
        let dur_hint = if usec_per_frame > 0 && total_frames > 0 {
            ((total_frames as i128) * (usec_per_frame as i128) / 1000i128) as i64
        } else {
            0
        };
        let mut audio_bps = vec![0u64; streams.len()];
        for (i, st) in streams.iter().enumerate() {
            if st.kind == Kind::Audio && st.avg_bytes > 0 {
                audio_bps[i] = st.avg_bytes as u64;
            }
        }
        if dur_hint > 0 {
            for i in 0..streams.len() {
                if streams[i].kind != Kind::Audio || audio_bps[i] > 0 {
                    continue;
                }
                let total: u64 = chunks
                    .iter()
                    .filter(|c| c.stream == i)
                    .map(|c| c.size as u64)
                    .sum();
                if total > 0 {
                    audio_bps[i] = (total as i128 * 1000i128 / dur_hint as i128).max(1) as u64;
                }
            }
        }

        // ── 시각 매기기 (영상: scale/rate, 소리: 바이트 누적)
        let mut vid_count = vec![0u32; streams.len()];
        let mut aud_bytes = vec![0u64; streams.len()];
        for c in chunks.iter_mut() {
            let si = c.stream;
            let st = match streams.get(si) {
                Some(s) => s,
                None => continue,
            };
            match st.kind {
                Kind::Video => {
                    let n = vid_count.get(si).copied().unwrap_or(0);
                    vid_count[si] = n.saturating_add(1);
                    c.pts = chunk_ms(n, st.scale, st.rate, usec_per_frame);
                    c.key = true;
                }
                _ => {
                    let before = aud_bytes.get(si).copied().unwrap_or(0);
                    aud_bytes[si] = before.saturating_add(c.size as u64);
                    let bps = audio_bps.get(si).copied().unwrap_or(0);
                    c.pts = if bps > 0 {
                        ((before as i128) * 1000i128 / (bps as i128)) as i64
                    } else if st.scale > 0 && st.rate > 0 && st.sample_size > 0 {
                        // 블록 수 기준 (scale/rate = 초당 블록)
                        let blocks = before / st.sample_size as u64;
                        ((blocks as i128) * (st.scale as i128) * 1000i128 / (st.rate as i128)) as i64
                    } else {
                        0
                    };
                }
            }
        }
        // 시각이 같으면 원래(파일) 순서를 지킨다 — 안정 정렬
        chunks.sort_by(|a, b| a.pts.cmp(&b.pts));

        let mut duration = 0i64;
        if usec_per_frame > 0 && total_frames > 0 {
            duration = ((total_frames as i128) * (usec_per_frame as i128) / 1000i128) as i64;
        }
        if let Some(last) = chunks.iter().rev().find(|c| {
            streams.get(c.stream).map(|s| s.kind == Kind::Video).unwrap_or(false)
        }) {
            if last.pts + 40 > duration {
                duration = last.pts + 40;
            }
        }
        for (i, st) in streams.iter().enumerate() {
            if let Some(t) = tracks.get_mut(st.index) {
                if t.kind == Kind::Video && t.csd.is_empty() && t.codec == Codec::Avc {
                    t.csd = first_params(&mut src, &chunks, i, false);
                }
                if t.kind == Kind::Video && t.codec == Codec::Hevc && t.csd.is_empty() {
                    t.csd = first_params(&mut src, &chunks, i, true);
                }
            }
        }
        Some(AviDemuxer { src, tracks, chunks, cursor: 0, duration })
    }
}

/// 영상 청크 n 의 시각(ms).
fn chunk_ms(n: u32, scale: u32, rate: u32, usec: u32) -> i64 {
    if scale > 0 && rate > 0 {
        ((n as i128) * (scale as i128) * 1000i128 / (rate as i128)) as i64
    } else {
        ((n as i128) * (usec as i128) / 1000i128) as i64
    }
}

fn parse_hdrl(
    src: &mut Src,
    start: u64,
    end: u64,
    tracks: &mut Vec<Track>,
    streams: &mut Vec<StreamInfo>,
    total_frames: &mut u32,
    usec_per_frame: &mut u32,
) {
    let mut p = start;
    while p + 8 <= end {
        let mut h = [0u8; 12];
        if !src.read_at(p, &mut h[..8]) {
            return;
        }
        let size = le32(&h, 4).unwrap_or(0) as u64;
        let next = p + 8 + size + (size & 1);
        match &h[0..4] {
            b"avih" => {
                if size >= 40 {
                    let mut b = vec![0u8; 40];
                    if src.read_at(p + 8, &mut b) {
                        *usec_per_frame = le32(&b, 0).unwrap_or(0);
                        *total_frames = le32(&b, 16).unwrap_or(0);
                    }
                }
            }
            b"LIST" => {
                if !src.read_at(p + 8, &mut h[8..12]) {
                    return;
                }
                if &h[8..12] == b"strl" {
                    parse_strl(src, p + 12, core::cmp::min(p + 8 + size, end), tracks, streams);
                }
            }
            _ => {}
        }
        if next <= p {
            return;
        }
        p = next;
    }
}

fn parse_strl(
    src: &mut Src,
    start: u64,
    end: u64,
    tracks: &mut Vec<Track>,
    streams: &mut Vec<StreamInfo>,
) {
    let mut fcc_type = [0u8; 4];
    let mut handler = [0u8; 4];
    let mut scale = 0u32;
    let mut rate = 0u32;
    let mut sample_size = 0u32;
    let mut strf: Vec<u8> = Vec::new();
    let mut p = start;
    while p + 8 <= end {
        let mut h = [0u8; 8];
        if !src.read_at(p, &mut h) {
            break;
        }
        let size = le32(&h, 4).unwrap_or(0) as usize;
        let next = p + 8 + size as u64 + (size as u64 & 1);
        match &h[0..4] {
            b"strh" if size >= 32 => {
                let mut b = vec![0u8; core::cmp::min(size, 64)];
                if src.read_at(p + 8, &mut b) {
                    fcc_type.copy_from_slice(&b[0..4]);
                    handler.copy_from_slice(&b[4..8]);
                    scale = le32(&b, 20).unwrap_or(0);
                    rate = le32(&b, 24).unwrap_or(0);
                    sample_size = le32(&b, 40).unwrap_or(0);
                }
            }
            b"strf" if size >= 16 && size < 4096 => {
                let mut b = vec![0u8; size];
                if src.read_at(p + 8, &mut b) {
                    strf = b;
                }
            }
            _ => {}
        }
        if next <= p {
            break;
        }
        p = next;
    }

    let kind = if &fcc_type == b"vids" {
        Kind::Video
    } else if &fcc_type == b"auds" {
        Kind::Audio
    } else {
        Kind::Other
    };
    if kind == Kind::Other {
        return;
    }

    let mut track;
    let mut avg_bytes = 0u32;
    if kind == Kind::Video {
        let width = le32(&strf, 4).unwrap_or(0);
        let height = le32(&strf, 8).unwrap_or(0);
        let comp = strf.get(16..20).unwrap_or(&[0, 0, 0, 0]).to_vec();
        let mut codec = codec::from_fourcc(&comp);
        if codec == Codec::Unknown {
            codec = codec::from_fourcc(&handler);
        }
        track = Track::new(0, Kind::Video, codec);
        track.width = width;
        track.height = core::cmp::min(height, 16384);
        track.annexb = codec == Codec::Avc || codec == Codec::Hevc;
        track.nal_len = 0;
    } else {
        let fmt = le16(&strf, 0).unwrap_or(0) as u16;
        let channels = le16(&strf, 2).unwrap_or(0);
        let rate_hz = le32(&strf, 4).unwrap_or(0);
        avg_bytes = le32(&strf, 8).unwrap_or(0);
        let codec = codec::from_wave_format(fmt);
        track = Track::new(0, Kind::Audio, codec);
        track.sample_rate = rate_hz;
        track.channels = channels;
        track.bitrate = avg_bytes.saturating_mul(8);
        // WAVEFORMATEX 의 cbSize 뒤 붙는 코덱 설정값
        if strf.len() > 18 {
            let cb = le16(&strf, 16).unwrap_or(0) as usize;
            if cb > 0 && strf.len() >= 18 + cb {
                track.extra = strf[18..18 + cb].to_vec();
            }
        }
    }
    let id = (streams.len() as u32) + 1;
    track.id = id;
    let index = tracks.len();
    streams.push(StreamInfo { kind, scale, rate, sample_size, avg_bytes, index });
    tracks.push(track);
    let _ = sample_size;
}

/// `idx1` 로 청크 목록을 만든다 — (넣은 수, 못 찾은 수).
///
/// 오프셋 기준이 만든 프로그램마다 다르다: `movi` 데이터 시작, `movi` 네 글자 위치, 또는 절대 위치.
/// 세 가지를 모두 확인해 **청크 ID 가 맞는 자리**만 쓴다.
fn read_idx1(
    src: &mut Src,
    start: u64,
    end: u64,
    movi_start: u64,
    streams: &[StreamInfo],
    out: &mut Vec<Chunk>,
) -> (usize, usize) {
    let n = ((end.saturating_sub(start)) / 16) as usize;
    let total = src.size();
    let mut added = 0usize;
    let mut missed = 0usize;
    let bases: [u64; 2] = [movi_start, movi_start.saturating_sub(4)];
    let mut buf = vec![0u8; 16 * core::cmp::min(n, 4096)];
    let mut i = 0usize;
    while i < n {
        let take = core::cmp::min(n - i, 4096);
        let at = start + (i as u64) * 16;
        if !src.read_at(at, &mut buf[..take * 16]) {
            return (added, missed);
        }
        for k in 0..take {
            let b = &buf[k * 16..k * 16 + 16];
            let id = &b[0..4];
            let off = le32(b, 8).unwrap_or(0) as u64;
            let size = le32(b, 12).unwrap_or(0);
            let si = match stream_of(id, streams.len()) {
                Some(s) => s,
                None => continue,
            };
            let mut pos = 0u64;
            let mut found = false;
            for base in bases.iter() {
                let cand = base + off;
                if cand + 8 <= total && chunk_id_matches(src, cand, id) {
                    pos = cand;
                    found = true;
                    break;
                }
            }
            if !found && off + 8 <= total && chunk_id_matches(src, off, id) {
                pos = off;
                found = true;
            }
            if !found {
                missed += 1;
                continue;
            }
            // 크기는 **청크 머리에 적힌 값**을 믿는다 (idx1 의 크기가 반쪽짜리인 파일이 있다)
            let mut hdr_size = 0u32;
            let mut sz_buf = [0u8; 8];
            if src.read_at(pos, &mut sz_buf) {
                hdr_size = le32(&sz_buf, 4).unwrap_or(0);
            }
            let size = if hdr_size > 0 && hdr_size < 64 * 1024 * 1024 {
                hdr_size
            } else {
                size
            };
            if size == 0 {
                continue;
            }
            added += 1;
            out.push(Chunk { off: pos + 8, size, stream: si, pts: 0, key: true });
        }
        i += take;
    }
    (added, missed)
}

/// `movi` 를 훑어 청크 목록을 만든다(idx1 이 없을 때).
fn scan_movi(src: &mut Src, start: u64, end: u64, streams: &[StreamInfo], out: &mut Vec<Chunk>) {
    let mut p = start;
    while p + 8 <= end {
        let mut h = [0u8; 12];
        if !src.read_at(p, &mut h[..8]) {
            return;
        }
        let id = [h[0], h[1], h[2], h[3]];
        let size = le32(&h, 4).unwrap_or(0);
        let next = p + 8 + size as u64 + (size as u64 & 1);
        if &id == b"LIST" {
            // rec 리스트 — 4바이트 종류를 건너뛴다
            p += 12;
            continue;
        }
        if let Some(si) = stream_of(&id, streams.len()) {
            if size > 0 {
                out.push(Chunk { off: p + 8, size, stream: si, pts: 0, key: true });
            }
        }
        if next <= p {
            return;
        }
        p = next;
    }
}

/// 청크 ID(`00dc`·`01wb`) → 스트림 번호.
fn stream_of(id: &[u8], count: usize) -> Option<usize> {
    if id.len() < 4 {
        return None;
    }
    let suffix = &id[2..4];
    if suffix != b"dc" && suffix != b"db" && suffix != b"wb" && suffix != b"pc" {
        return None;
    }
    let a = id[0];
    let b = id[1];
    if !a.is_ascii_digit() || !b.is_ascii_digit() {
        return None;
    }
    let n = ((a - b'0') as usize) * 10 + (b - b'0') as usize;
    if n < count {
        Some(n)
    } else {
        None
    }
}

fn chunk_id_matches(src: &mut Src, pos: u64, id: &[u8]) -> bool {
    let mut h = [0u8; 4];
    if !src.read_at(pos, &mut h) {
        return false;
    }
    &h == id
}

/// 스트림의 첫 영상 청크에서 SPS/PPS(또는 VPS/SPS/PPS)를 뽑는다 — AVI 는 설정값이 따로 없다.
fn first_params(src: &mut Src, chunks: &[Chunk], stream: usize, hevc: bool) -> Vec<u8> {
    let mut tried = 0;
    for c in chunks.iter() {
        if c.stream != stream || c.size < 8 || c.size > 4 * 1024 * 1024 {
            continue;
        }
        let mut data = vec![0u8; c.size as usize];
        if !src.read_at(c.off, &mut data) {
            continue;
        }
        let p = codec::annexb_params(&data, hevc);
        if !p.is_empty() {
            return p;
        }
        tried += 1;
        if tried > 12 {
            break;
        }
    }
    Vec::new()
}

impl Demuxer for AviDemuxer {
    fn container(&self) -> Container {
        Container::Avi
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        while self.cursor < self.chunks.len() {
            let c = self.chunks[self.cursor];
            self.cursor += 1;
            if c.size == 0 || c.size > 128 * 1024 * 1024 {
                continue;
            }
            let track = match self.tracks.get(c.stream) {
                Some(t) => t,
                None => continue,
            };
            let mut data = vec![0u8; c.size as usize];
            if !self.src.read_at(c.off, &mut data) {
                continue;
            }
            return Some(Packet { track: track.id, pts: c.pts, key: c.key, data });
        }
        None
    }

    fn seek(&mut self, ms: i64) -> bool {
        if self.chunks.is_empty() {
            return false;
        }
        let target = if ms < 0 { 0 } else { ms };
        let mut lo = 0usize;
        let mut hi = self.chunks.len();
        while lo < hi {
            let mid = (lo + hi) / 2;
            if self.chunks[mid].pts < target {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        // 영상 키프레임 쪽으로 조금 되돌린다
        let mut idx = if lo >= self.chunks.len() { self.chunks.len() - 1 } else { lo };
        while idx > 0 && !self.chunks[idx].key {
            idx -= 1;
        }
        self.cursor = idx;
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn chunk(id: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let mut v = Vec::new();
        v.extend_from_slice(id);
        v.extend_from_slice(&(body.len() as u32).to_le_bytes());
        v.extend_from_slice(body);
        if body.len() % 2 == 1 {
            v.push(0);
        }
        v
    }

    fn list(kind: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let mut inner = Vec::new();
        inner.extend_from_slice(kind);
        inner.extend_from_slice(body);
        chunk(b"LIST", &inner)
    }

    fn strh(kind: &[u8; 4], handler: &[u8; 4], scale: u32, rate: u32) -> Vec<u8> {
        let mut b = vec![0u8; 56];
        b[0..4].copy_from_slice(kind);
        b[4..8].copy_from_slice(handler);
        b[20..24].copy_from_slice(&scale.to_le_bytes());
        b[24..28].copy_from_slice(&rate.to_le_bytes());
        b[32..36].copy_from_slice(&0u32.to_le_bytes()); // length
        b
    }

    /// XVID 영상 3프레임 — idx1 포함/미포함.
    pub fn avi_bytes(with_idx: bool) -> Vec<u8> {
        let mut strf = vec![0u8; 40];
        strf[0..4].copy_from_slice(&40u32.to_le_bytes());
        strf[4..8].copy_from_slice(&320u32.to_le_bytes());
        strf[8..12].copy_from_slice(&240u32.to_le_bytes());
        strf[12..14].copy_from_slice(&1u16.to_le_bytes());
        strf[14..16].copy_from_slice(&24u16.to_le_bytes());
        strf[16..20].copy_from_slice(b"XVID");
        let strl = list(
            b"strl",
            &[chunk(b"strh", &strh(b"vids", b"XVID", 1, 25)), chunk(b"strf", &strf)].concat(),
        );

        let mut avih = vec![0u8; 40];
        avih[0..4].copy_from_slice(&40000u32.to_le_bytes()); // 25fps
        avih[16..20].copy_from_slice(&3u32.to_le_bytes()); // total frames
        avih[32..36].copy_from_slice(&320u32.to_le_bytes());
        avih[36..40].copy_from_slice(&240u32.to_le_bytes());
        let hdrl = list(b"hdrl", &[chunk(b"avih", &avih), strl].concat());

        let frames: Vec<Vec<u8>> = (0..3u32)
            .map(|i| {
                let mut d = vec![0u8, 0, 1, 0xB6];
                d.extend_from_slice(&[i as u8; 8]);
                d
            })
            .collect();
        let mut movi_body = Vec::new();
        let mut idx = Vec::new();
        for f in &frames {
            let at = movi_body.len() as u32; // movi 데이터 시작부터
            movi_body.extend_from_slice(&chunk(b"00dc", f));
            idx.push((at, f.len() as u32));
        }
        let movi = list(b"movi", &movi_body);

        let mut idx_body = Vec::new();
        for (off, size) in &idx {
            idx_body.extend_from_slice(b"00dc");
            idx_body.extend_from_slice(&0x10u32.to_le_bytes());
            idx_body.extend_from_slice(&off.to_le_bytes());
            idx_body.extend_from_slice(&size.to_le_bytes());
        }

        let mut body = Vec::new();
        body.extend_from_slice(&hdrl);
        body.extend_from_slice(&movi);
        if with_idx {
            body.extend_from_slice(&chunk(b"idx1", &idx_body));
        }
        let mut out = Vec::new();
        out.extend_from_slice(b"RIFF");
        out.extend_from_slice(&((body.len() + 4) as u32).to_le_bytes());
        out.extend_from_slice(b"AVI ");
        out.extend_from_slice(&body);
        out
    }

    #[test]
    fn reads_avi_track_and_frames() {
        let bytes = avi_bytes(false);
        let size = bytes.len() as u64;
        let mut d = AviDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("AVI");
        assert_eq!(d.tracks().len(), 1);
        let t = &d.tracks()[0];
        assert_eq!(t.kind, Kind::Video);
        assert_eq!(t.codec, Codec::Mpeg4);
        assert_eq!((t.width, t.height), (320, 240));
        assert_eq!(d.duration(), 120); // 3프레임 × 40ms
        let mut pts = Vec::new();
        while let Some(p) = d.read() {
            pts.push(p.pts);
        }
        assert_eq!(pts, vec![0, 40, 80]);
    }

    #[test]
    fn avi_with_idx1() {
        let bytes = avi_bytes(true);
        let size = bytes.len() as u64;
        let mut d = AviDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("AVI + idx1");
        let mut n = 0;
        while let Some(p) = d.read() {
            assert_eq!(p.pts, n * 40);
            assert!(p.data.starts_with(&[0, 0, 1, 0xB6]));
            n += 1;
        }
        assert_eq!(n, 3);
    }

    #[test]
    fn avi_seek() {
        let bytes = avi_bytes(false);
        let size = bytes.len() as u64;
        let mut d = AviDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("AVI");
        assert!(d.seek(70));
        let p = d.read().expect("패킷");
        assert_eq!(p.pts, 80);
    }

    #[test]
    fn not_avi() {
        let junk = b"RIFF\x00\x00\x00\x00WAVEfmt ".to_vec();
        let size = junk.len() as u64;
        assert!(AviDemuxer::open(Box::new(Cursor::new(junk)), size).is_none());
    }
}
