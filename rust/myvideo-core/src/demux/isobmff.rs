//! MP4·MOV·3GP·M4V — ISOBMFF 상자 읽기.
//!
//! `moov` 안의 **샘플 표**(`stts` 시간·`stsz` 크기·`stsc`/`stco` 위치·`stss` 키프레임)를 읽어
//! 두면, 재생할 때는 파일 어디로든 곧바로 뛰어가 패킷을 꺼낼 수 있다(임의 접근).
//!
//! 코덱 설정값은 `stsd` 의 표본 설명에서 꺼낸다 — `avcC`·`hvcC`·`esds`·`alac`·`dfLa`·`dOps`.
//! 영상은 그대로 `MediaCodec` 에 넘기고(CSD 는 Annex-B 로 바꿔 둔다), 오디오는 순수 Rust
//! `symphonia` 가 풀도록 [`crate::audio`] 에 넘긴다.

use super::{
    be16, be24, be32, be64, to_ms, Demuxer, Kind, Packet, ReadSeek, Src, Track,
};
use crate::codec::{self, Codec};
use crate::detect::Container;

/// 샘플 하나가 파일 어디에 있는가.
#[derive(Clone, Copy, Debug)]
struct Sample {
    off: u64,
    size: u32,
    pts: i64,
    key: bool,
}

pub struct Mp4Demuxer {
    src: Src,
    tracks: Vec<Track>,
    samples: Vec<Vec<Sample>>,
    cursor: Vec<usize>,
    duration: i64,
}

impl Mp4Demuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<Mp4Demuxer> {
        let mut src = Src::new(f, size);
        let moov = read_moov(&mut src)?;
        let (tracks, samples, duration) = parse_moov(&moov)?;
        if tracks.is_empty() {
            return None;
        }
        let cursor = vec![0usize; tracks.len()];
        Some(Mp4Demuxer { src, tracks, samples, cursor, duration })
    }
}

impl Demuxer for Mp4Demuxer {
    fn container(&self) -> Container {
        Container::Mp4
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        loop {
            let mut best: Option<usize> = None;
            for ti in 0..self.tracks.len() {
                let c = self.cursor.get(ti).copied().unwrap_or(0);
                let n = self.samples.get(ti).map(|s| s.len()).unwrap_or(0);
                if c >= n {
                    continue;
                }
                let pts = self.samples[ti][c].pts;
                match best {
                    None => best = Some(ti),
                    Some(b) => {
                        let bp = self.samples[b][self.cursor.get(b).copied().unwrap_or(0)].pts;
                        if pts < bp {
                            best = Some(ti);
                        }
                    }
                }
            }
            let ti = match best {
                Some(t) => t,
                None => return None,
            };
            let ci = self.cursor.get(ti).copied().unwrap_or(0);
            let s = *self.samples.get(ti)?.get(ci)?;
            if let Some(c) = self.cursor.get_mut(ti) {
                *c = ci + 1;
            }
            if s.size == 0 || s.size > 128 * 1024 * 1024 {
                continue;
            }
            let mut data = vec![0u8; s.size as usize];
            if !self.src.read_at(s.off, &mut data) {
                continue;
            }
            let track = self.tracks.get(ti)?;
            let data = normalize_sample(track, data);
            return Some(Packet { track: track.id, pts: s.pts, key: s.key, data });
        }
    }

    fn seek(&mut self, ms: i64) -> bool {
        if self.tracks.is_empty() {
            return false;
        }
        for ti in 0..self.tracks.len() {
            let list = match self.samples.get(ti) {
                Some(l) => l,
                None => continue,
            };
            if list.is_empty() {
                if let Some(c) = self.cursor.get_mut(ti) {
                    *c = 0;
                }
                continue;
            }
            // pts 기준 첫 샘플을 찾고, 그 앞의 키프레임까지 되돌린다
            let mut lo = 0usize;
            let mut hi = list.len();
            while lo < hi {
                let mid = (lo + hi) / 2;
                if list[mid].pts < ms {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            let mut idx = if lo >= list.len() { list.len() - 1 } else { lo };
            while idx > 0 && !list[idx].key {
                idx -= 1;
            }
            if let Some(c) = self.cursor.get_mut(ti) {
                *c = idx;
            }
        }
        true
    }
}

/// AVCC(길이 앞머리) 샘플은 Annex-B 로 바꿔 넘긴다 — `MediaCodec` 이 그대로 받는다.
fn normalize_sample(track: &Track, data: Vec<u8>) -> Vec<u8> {
    if track.annexb || !track.codec.length_prefixed() || track.nal_len == 0 {
        return data;
    }
    codec::to_annexb(&data, track.nal_len)
}

// ────────────────────────────────────── 상자

/// `moov` 상자의 내용만 (없으면 None).
fn read_moov(src: &mut Src) -> Option<Vec<u8>> {
    let size = src.size();
    let mut p = 0u64;
    while p + 8 <= size {
        let mut h = [0u8; 16];
        if !src.read_at(p, &mut h[..8]) {
            return None;
        }
        let mut boxsize = u32::from_be_bytes([h[0], h[1], h[2], h[3]]) as u64;
        let kind = [h[4], h[5], h[6], h[7]];
        let mut hdr = 8u64;
        if boxsize == 1 {
            if !src.read_at(p + 8, &mut h[8..16]) {
                return None;
            }
            boxsize = u64::from_be_bytes([h[8], h[9], h[10], h[11], h[12], h[13], h[14], h[15]]);
            hdr = 16;
        } else if boxsize == 0 {
            boxsize = size - p; // 끝까지
        }
        if boxsize < hdr {
            return None;
        }
        if &kind == b"moov" {
            let body = boxsize - hdr;
            if body == 0 || body > 64 * 1024 * 1024 {
                return None;
            }
            let mut v = vec![0u8; body as usize];
            if !src.read_at(p + hdr, &mut v) {
                return None;
            }
            return Some(v);
        }
        p += boxsize;
    }
    None
}

/// 상자 하나씩 — (종류, 내용).
struct Boxes<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Boxes<'a> {
    fn new(data: &'a [u8]) -> Boxes<'a> {
        Boxes { data, pos: 0 }
    }

    fn next(&mut self) -> Option<([u8; 4], &'a [u8])> {
        let d = self.data;
        if self.pos + 8 > d.len() {
            return None;
        }
        let p = self.pos;
        let mut size = be32(d, p)? as u64;
        let mut kind = [0u8; 4];
        kind.copy_from_slice(d.get(p + 4..p + 8)?);
        let mut hdr = 8usize;
        if size == 1 {
            size = be64(d, p + 8)?;
            hdr = 16;
        } else if size == 0 {
            size = (d.len() - p) as u64;
        }
        if size < hdr as u64 {
            return None;
        }
        let total = size as usize;
        if p + total > d.len() {
            // 잘린 상자 — 있는 만큼만
            let body = d.get(p + hdr..)?;
            self.pos = d.len();
            return Some((kind, body));
        }
        let body = d.get(p + hdr..p + total)?;
        self.pos = p + total;
        Some((kind, body))
    }
}

fn find_box<'a>(data: &'a [u8], tag: &[u8; 4]) -> Option<&'a [u8]> {
    let mut it = Boxes::new(data);
    while let Some((kind, body)) = it.next() {
        if &kind == tag {
            return Some(body);
        }
    }
    None
}

// ────────────────────────────────────── moov 해석

fn parse_moov(moov: &[u8]) -> Option<(Vec<Track>, Vec<Vec<Sample>>, i64)> {
    let (movie_ts, movie_dur) = match find_box(moov, b"mvhd") {
        Some(mvhd) => {
            let v = mvhd.first().copied().unwrap_or(0);
            if v == 1 {
                (be32(mvhd, 20).unwrap_or(1000), be64(mvhd, 24).unwrap_or(0) as i64)
            } else {
                (be32(mvhd, 12).unwrap_or(1000), be32(mvhd, 16).unwrap_or(0) as i64)
            }
        }
        None => (1000, 0),
    };
    let duration = to_ms(movie_dur, movie_ts);

    let mut tracks: Vec<Track> = Vec::new();
    let mut samples: Vec<Vec<Sample>> = Vec::new();
    let mut it = Boxes::new(moov);
    while let Some((kind, body)) = it.next() {
        if &kind != b"trak" {
            continue;
        }
        if let Some((t, s)) = parse_trak(body) {
            if !s.is_empty() || t.kind != Kind::Other {
                tracks.push(t);
                samples.push(s);
            }
        }
    }
    Some((tracks, samples, duration))
}

fn parse_trak(trak: &[u8]) -> Option<(Track, Vec<Sample>)> {
    let tkhd = find_box(trak, b"tkhd")?;
    let ver = tkhd.first().copied().unwrap_or(0);
    let track_id = if ver == 1 { be32(tkhd, 20)? } else { be32(tkhd, 12)? };
    let (tw, th) = if ver == 1 {
        (be32(tkhd, 88).unwrap_or(0) >> 16, be32(tkhd, 92).unwrap_or(0) >> 16)
    } else {
        (be32(tkhd, 76).unwrap_or(0) >> 16, be32(tkhd, 80).unwrap_or(0) >> 16)
    };

    let mdia = find_box(trak, b"mdia")?;
    let mdhd = find_box(mdia, b"mdhd")?;
    let (md_ts, md_dur) = {
        let v = mdhd.first().copied().unwrap_or(0);
        if v == 1 {
            (be32(mdhd, 20).unwrap_or(1000), be64(mdhd, 24).unwrap_or(0) as i64)
        } else {
            (be32(mdhd, 12).unwrap_or(1000), be32(mdhd, 16).unwrap_or(0) as i64)
        }
    };
    let hdlr = find_box(mdia, b"hdlr")?;
    let handler: &[u8] = hdlr.get(8..12)?;
    let kind = match handler {
        b"vide" => Kind::Video,
        b"soun" => Kind::Audio,
        _ => return None,
    };

    let stbl = find_box(find_box(mdia, b"minf")?, b"stbl")?;
    let stsd = find_box(stbl, b"stsd")?;
    let (codec, width, height, rate, channels, extra) = parse_stsd(stsd, kind)?;

    let mut track = Track::new(track_id, kind, codec);
    track.width = if kind == Kind::Video && width > 0 { width } else { tw };
    track.height = if kind == Kind::Video && height > 0 { height } else { th };
    track.sample_rate = rate;
    track.channels = channels;
    track.extra = extra;
    if kind == Kind::Video {
        track.csd = codec::csd(codec, &track.extra);
        track.nal_len = codec::avcc_length_size(&track.extra);
    }

    let samples = build_samples(stbl, md_ts);
    let _ = md_dur;
    Some((track, samples))
}

/// `stsd` 첫 표본 설명 — (코덱, 폭, 높이, 샘플레이트, 채널, 설정값).
fn parse_stsd(stsd: &[u8], kind: Kind) -> Option<(Codec, u32, u32, u32, u32, Vec<u8>)> {
    let count = be32(stsd, 4).unwrap_or(0);
    if count == 0 || stsd.len() < 16 {
        return None;
    }
    let entry = stsd.get(8..)?;
    let fmt = entry.get(4..8)?;
    let mut tag = [0u8; 4];
    tag.copy_from_slice(fmt);
    if &tag == b"encv" || &tag == b"enca" {
        return None; // 암호화된 트랙은 열지 않는다
    }
    let mut codec = codec::from_mp4_entry(&tag);

    if kind == Kind::Video {
        let w = be16(entry, 32).unwrap_or(0);
        let h = be16(entry, 34).unwrap_or(0);
        let children = entry.get(86..).unwrap_or(&[]);
        let extra = codec_extra(children, codec, kind);
        if codec == Codec::Unknown {
            // 표본 설명 안 FourCC 로 한 번 더
            codec = Codec::Unknown;
        }
        Some((codec, w, h, 0, 0, extra))
    } else {
        let ch = be16(entry, 24).unwrap_or(0);
        let rate = be32(entry, 32).unwrap_or(0) >> 16;
        let children = entry.get(36..).unwrap_or(&[]);
        let mut obj = 0u8;
        let mut asc = Vec::new();
        if let Some(esds) = find_box(children, b"esds") {
            parse_esds(esds, &mut asc, &mut obj);
        }
        if codec == Codec::Aac || codec == Codec::Unknown || codec == Codec::Mp3 {
            match obj {
                0x69 | 0x6B => codec = Codec::Mp3,
                0x40 | 0x66 | 0x67 | 0x68 => codec = Codec::Aac,
                0xA5 => codec = Codec::Ac3,
                0xA6 => codec = Codec::Eac3,
                0 => {}
                _ => {}
            }
        }
        let extra = if !asc.is_empty() { asc } else { codec_extra(children, codec, kind) };
        Some((codec, 0, 0, rate, ch, extra))
    }
}

/// 표본 설명의 자식 상자에서 코덱 설정값을 꺼낸다.
fn codec_extra(children: &[u8], codec: Codec, _kind: Kind) -> Vec<u8> {
    let mut it = Boxes::new(children);
    while let Some((kind, body)) = it.next() {
        match &kind {
            b"avcC" | b"hvcC" | b"vpcC" | b"av1C" | b"dOps" | b"dfLa" | b"alac" | b"esds" => {
                let mut v = body.to_vec();
                if &kind == b"dfLa" {
                    // FLAC 메타데이터 블록 머리(4바이트)를 떼고 34바이트 STREAMINFO 만
                    if v.len() >= 4 {
                        let block_len = be24(&v, 1).unwrap_or(0) as usize;
                        let start = 4;
                        if block_len >= 34 && v.len() >= start + 34 {
                            return v[start..start + 34].to_vec();
                        }
                    }
                }
                if &kind == b"wave" {
                    // QuickTime 사운드 설명이 wave 상자 안에 또 있다
                    let inner = codec_extra(v.as_slice(), codec, _kind);
                    if !inner.is_empty() {
                        return inner;
                    }
                    continue;
                }
                if &kind == b"alac" {
                    // alac 상자는 4바이트 version/flags 뒤가 magic cookie
                    if v.len() > 4 {
                        return v[4..].to_vec();
                    }
                }
                return v;
            }
            b"wave" => {
                let inner = codec_extra(body, codec, _kind);
                if !inner.is_empty() {
                    return inner;
                }
            }
            _ => {}
        }
    }
    Vec::new()
}

fn read_desc_len(d: &[u8], p: usize) -> (usize, usize) {
    let mut len = 0usize;
    let mut used = 0usize;
    for i in 0..4 {
        let b = match d.get(p + i) {
            Some(v) => *v,
            None => return (usize::MAX, 0),
        };
        len = (len << 7) | (b & 0x7F) as usize;
        used += 1;
        if b & 0x80 == 0 {
            break;
        }
    }
    (len, used)
}

/// `esds` 안의 기술자(descriptor) 사슬 — 객체 종류(objectTypeIndication)와 DecoderSpecificInfo.
fn parse_esds(data: &[u8], out: &mut Vec<u8>, obj: &mut u8) {
    // esds 상자 앞 4바이트는 version/flags
    let body = data.get(4..).unwrap_or(&[]);
    walk_desc(body, out, obj, 0);
}

fn walk_desc(d: &[u8], out: &mut Vec<u8>, obj: &mut u8, depth: u32) {
    if depth > 8 {
        return;
    }
    let mut p = 0usize;
    while p + 2 <= d.len() {
        let tag = d[p];
        let (len, hl) = read_desc_len(d, p + 1);
        if len == usize::MAX {
            return;
        }
        let start = p + 1 + hl;
        if start + len > d.len() {
            return;
        }
        let body = &d[start..start + len];
        match tag {
            0x03 => {
                if body.len() >= 3 {
                    let flags = body[2];
                    let mut off = 3usize;
                    if flags & 0x80 != 0 {
                        off += 2;
                    }
                    if flags & 0x40 != 0 {
                        if let Some(l) = body.get(off) {
                            off += 1 + *l as usize;
                        }
                    }
                    if flags & 0x20 != 0 {
                        off += 2;
                    }
                    if off < body.len() {
                        walk_desc(&body[off..], out, obj, depth + 1);
                    }
                }
            }
            0x04 => {
                if let Some(b) = body.first() {
                    *obj = *b;
                }
                if body.len() >= 13 {
                    walk_desc(&body[13..], out, obj, depth + 1);
                }
            }
            0x05 => out.extend_from_slice(body),
            _ => {}
        }
        p = start + len;
    }
}

// ────────────────────────────────────── 샘플 표

fn build_samples(stbl: &[u8], md_ts: u32) -> Vec<Sample> {
    let mut out: Vec<Sample> = Vec::new();
    let stsz = match find_box(stbl, b"stsz") {
        Some(v) => v,
        None => return out,
    };
    let fixed = be32(stsz, 4).unwrap_or(0);
    let count = be32(stsz, 8).unwrap_or(0) as usize;
    if count == 0 {
        return out;
    }

    let chunks = match chunk_offsets(stbl) {
        Some(v) => v,
        None => return out,
    };
    let stsc = match find_box(stbl, b"stsc") {
        Some(v) => v,
        None => return out,
    };
    let stsc_n = be32(stsc, 4).unwrap_or(0) as usize;
    let mut runs: Vec<(u32, u32)> = Vec::with_capacity(stsc_n.min(4096));
    for i in 0..stsc_n {
        let p = 8 + i * 12;
        let first = be32(stsc, p).unwrap_or(0);
        let spc = be32(stsc, p + 4).unwrap_or(0);
        if first == 0 {
            continue;
        }
        runs.push((first, spc));
    }
    if runs.is_empty() {
        return out;
    }

    // 표본 시간 — stts (샘플별 델타로 펼친다)
    let mut deltas: Vec<u32> = Vec::new();
    if let Some(stts) = find_box(stbl, b"stts") {
        let n = be32(stts, 4).unwrap_or(0) as usize;
        for i in 0..n {
            let p = 8 + i * 8;
            let c = be32(stts, p).unwrap_or(0) as usize;
            let d = be32(stts, p + 4).unwrap_or(0);
            if c > 1_000_000 {
                break;
            }
            for _ in 0..c {
                if deltas.len() >= count {
                    break;
                }
                deltas.push(d);
            }
        }
    }
    // 합성 시각 오프셋 — ctts
    let mut ctts: Vec<i32> = Vec::new();
    if let Some(b) = find_box(stbl, b"ctts") {
        let ver = b.first().copied().unwrap_or(0);
        let n = be32(b, 4).unwrap_or(0) as usize;
        for i in 0..n {
            let p = 8 + i * 8;
            let c = be32(b, p).unwrap_or(0) as usize;
            let raw = be32(b, p + 4).unwrap_or(0);
            let off = if ver == 1 { raw as i32 } else { raw as i32 };
            if c > 1_000_000 {
                break;
            }
            for _ in 0..c {
                if ctts.len() >= count {
                    break;
                }
                ctts.push(off);
            }
        }
    }
    // 키프레임 — stss (없으면 전부 키프레임)
    let mut keys: Option<Vec<u32>> = None;
    if let Some(b) = find_box(stbl, b"stss") {
        let n = be32(b, 4).unwrap_or(0) as usize;
        let mut v = Vec::with_capacity(n.min(1_000_000));
        for i in 0..n {
            if let Some(x) = be32(b, 8 + i * 4) {
                v.push(x);
            }
        }
        keys = Some(v);
    }
    let sizes: Option<&[u8]> = if fixed == 0 { Some(stsz.get(12..).unwrap_or(&[])) } else { None };

    let mut si = 0usize;
    let mut dts = 0i64;
    let mut run_i = 0usize;
    for (ci, &base) in chunks.iter().enumerate() {
        let chunk_no = (ci + 1) as u32;
        while run_i + 1 < runs.len() && runs[run_i + 1].0 <= chunk_no {
            run_i += 1;
        }
        let spc = runs.get(run_i).map(|r| r.1).unwrap_or(1);
        let mut off = base;
        for _ in 0..spc {
            if si >= count {
                break;
            }
            let size = match sizes {
                Some(sz) => be32(sz, si * 4).unwrap_or(0),
                None => fixed,
            };
            if size == 0 {
                si += 1;
                continue;
            }
            let coff = ctts.get(si).copied().unwrap_or(0) as i64;
            let pts = to_ms(dts + coff, md_ts);
            let key = match &keys {
                Some(k) => k.binary_search(&(si as u32 + 1)).is_ok(),
                None => true,
            };
            out.push(Sample { off, size, pts, key });
            off = off.saturating_add(size as u64);
            dts += deltas.get(si).copied().unwrap_or(0) as i64;
            si += 1;
        }
        if si >= count {
            break;
        }
    }
    out
}

fn chunk_offsets(stbl: &[u8]) -> Option<Vec<u64>> {
    if let Some(b) = find_box(stbl, b"stco") {
        let n = be32(b, 4).unwrap_or(0) as usize;
        let mut v = Vec::with_capacity(n.min(1_000_000));
        for i in 0..n {
            v.push(be32(b, 8 + i * 4)? as u64);
        }
        return Some(v);
    }
    if let Some(b) = find_box(stbl, b"co64") {
        let n = be32(b, 4).unwrap_or(0) as usize;
        let mut v = Vec::with_capacity(n.min(1_000_000));
        for i in 0..n {
            v.push(be64(b, 8 + i * 8)?);
        }
        return Some(v);
    }
    None
}

/// 시험에서 쓰는 작은 MP4 생성기 — 실제 파일 없이 디먹서를 검증한다.
#[cfg(test)]
pub(crate) mod tests_support {
    pub fn boxed(kind: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let mut v = Vec::with_capacity(body.len() + 8);
        v.extend_from_slice(&((body.len() + 8) as u32).to_be_bytes());
        v.extend_from_slice(kind);
        v.extend_from_slice(body);
        v
    }

    /// H.264 한 편 — 30fps 3초, 90 프레임, 1초마다 키프레임, 오디오 없음.
    pub fn sample_mp4() -> Vec<u8> {
        let timescale = 30000u32;
        let frame_delta = 1000u32; // 30fps
        let n = 90u32;
        let sample_size = 12u32;
        let mdat_data_len = (n * sample_size) as usize;

        // avcC — SPS/PPS 한 벌
        let avcc = {
            let mut v = vec![0x01u8, 0x42, 0xC0, 0x1F, 0xFF, 0xE1, 0x00, 0x04, 0x67, 0x42, 0xC0, 0x1F, 0x01, 0x00, 0x02, 0x68, 0xCE];
            v.truncate(18);
            v
        };
        // avc1 표본 설명
        let mut avc1 = Vec::new();
        avc1.extend_from_slice(&[0u8; 6]); // reserved
        avc1.extend_from_slice(&1u16.to_be_bytes()); // data_ref_index
        avc1.extend_from_slice(&[0u8; 16]); // pre_defined/reserved
        avc1.extend_from_slice(&16u16.to_be_bytes()); // width
        avc1.extend_from_slice(&16u16.to_be_bytes()); // height
        avc1.extend_from_slice(&0x0048_0000u32.to_be_bytes()); // hres
        avc1.extend_from_slice(&0x0048_0000u32.to_be_bytes()); // vres
        avc1.extend_from_slice(&[0u8; 4]);
        avc1.extend_from_slice(&1u16.to_be_bytes()); // frame_count
        avc1.extend_from_slice(&[0u8; 32]); // compressorname
        avc1.extend_from_slice(&24u16.to_be_bytes()); // depth
        avc1.extend_from_slice(&0xFFFFu16.to_be_bytes());
        avc1.extend_from_slice(&boxed(b"avcC", &avcc));
        let avc1 = boxed(b"avc1", &avc1);

        let mut stsd_body = Vec::new();
        stsd_body.extend_from_slice(&[0u8; 4]);
        stsd_body.extend_from_slice(&1u32.to_be_bytes());
        stsd_body.extend_from_slice(&avc1);
        let stsd = boxed(b"stsd", &stsd_body);

        let mut stts_body = Vec::new();
        stts_body.extend_from_slice(&[0u8; 4]);
        stts_body.extend_from_slice(&1u32.to_be_bytes());
        stts_body.extend_from_slice(&n.to_be_bytes());
        stts_body.extend_from_slice(&frame_delta.to_be_bytes());
        let stts = boxed(b"stts", &stts_body);

        let mut stss_body = Vec::new();
        let keys: Vec<u32> = (0..n).filter(|i| i % 30 == 0).map(|i| i + 1).collect();
        stss_body.extend_from_slice(&[0u8; 4]);
        stss_body.extend_from_slice(&(keys.len() as u32).to_be_bytes());
        for k in &keys {
            stss_body.extend_from_slice(&k.to_be_bytes());
        }
        let stss = boxed(b"stss", &stss_body);

        let mut stsz_body = Vec::new();
        stsz_body.extend_from_slice(&[0u8; 4]);
        stsz_body.extend_from_slice(&0u32.to_be_bytes());
        stsz_body.extend_from_slice(&n.to_be_bytes());
        for _ in 0..n {
            stsz_body.extend_from_slice(&sample_size.to_be_bytes());
        }
        let stsz = boxed(b"stsz", &stsz_body);

        let mut stsc_body = Vec::new();
        stsc_body.extend_from_slice(&[0u8; 4]);
        stsc_body.extend_from_slice(&1u32.to_be_bytes());
        stsc_body.extend_from_slice(&1u32.to_be_bytes()); // 첫 청크
        stsc_body.extend_from_slice(&n.to_be_bytes()); // 청크당 표본
        stsc_body.extend_from_slice(&1u32.to_be_bytes());
        let stsc = boxed(b"stsc", &stsc_body);

        // mdat 위치: ftyp(24) + moov(나중에) + 8
        let ftyp = {
            let mut b = Vec::new();
            b.extend_from_slice(b"isom");
            b.extend_from_slice(&0x200u32.to_be_bytes());
            b.extend_from_slice(b"isomiso2avc1mp41");
            boxed(b"ftyp", &b)
        };

        let mut stco_body = Vec::new();
        stco_body.extend_from_slice(&[0u8; 4]);
        stco_body.extend_from_slice(&1u32.to_be_bytes());
        stco_body.extend_from_slice(&0u32.to_be_bytes()); // 나중에 채운다
        let stco = boxed(b"stco", &stco_body);

        let mut stbl_body = Vec::new();
        stbl_body.extend_from_slice(&stsd);
        stbl_body.extend_from_slice(&stts);
        stbl_body.extend_from_slice(&stss);
        stbl_body.extend_from_slice(&stsz);
        stbl_body.extend_from_slice(&stsc);
        stbl_body.extend_from_slice(&stco);
        let stbl = boxed(b"stbl", &stbl_body);
        // minf 안에 stbl — 실제 구조와 같은 순서
        let minf = boxed(b"minf", &stbl);

        let mut mdhd_body = Vec::new();
        mdhd_body.extend_from_slice(&[0u8; 4]);
        mdhd_body.extend_from_slice(&[0u8; 4]);
        mdhd_body.extend_from_slice(&[0u8; 4]);
        mdhd_body.extend_from_slice(&timescale.to_be_bytes());
        mdhd_body.extend_from_slice(&(n * frame_delta).to_be_bytes());
        mdhd_body.extend_from_slice(&[0u8; 4]);
        let mdhd = boxed(b"mdhd", &mdhd_body);

        let mut hdlr_body = Vec::new();
        hdlr_body.extend_from_slice(&[0u8; 4]);
        hdlr_body.extend_from_slice(&[0u8; 4]);
        hdlr_body.extend_from_slice(b"vide");
        hdlr_body.extend_from_slice(&[0u8; 12]);
        hdlr_body.push(0);
        let hdlr = boxed(b"hdlr", &hdlr_body);

        let mut mdia_body = Vec::new();
        mdia_body.extend_from_slice(&mdhd);
        mdia_body.extend_from_slice(&hdlr);
        mdia_body.extend_from_slice(&minf);
        let mdia = boxed(b"mdia", &mdia_body);

        let mut tkhd_body = Vec::new();
        tkhd_body.extend_from_slice(&[0u8; 4]); // version/flags
        tkhd_body.extend_from_slice(&[0u8; 4]); // creation
        tkhd_body.extend_from_slice(&[0u8; 4]); // modification
        tkhd_body.extend_from_slice(&1u32.to_be_bytes()); // track id
        tkhd_body.extend_from_slice(&[0u8; 4]);
        tkhd_body.extend_from_slice(&(n * frame_delta / 3).to_be_bytes()); // duration (movie ts)
        tkhd_body.extend_from_slice(&[0u8; 8]);
        tkhd_body.extend_from_slice(&[0u8; 8]); // layer/alt/volume/reserved
        tkhd_body.extend_from_slice(&[0u8; 36]); // matrix
        tkhd_body.extend_from_slice(&(16u32 << 16).to_be_bytes());
        tkhd_body.extend_from_slice(&(16u32 << 16).to_be_bytes());
        let tkhd = boxed(b"tkhd", &tkhd_body);

        let mut trak_body = Vec::new();
        trak_body.extend_from_slice(&tkhd);
        trak_body.extend_from_slice(&mdia);
        let trak = boxed(b"trak", &trak_body);

        let mut mvhd_body = Vec::new();
        mvhd_body.extend_from_slice(&[0u8; 4]);
        mvhd_body.extend_from_slice(&[0u8; 4]);
        mvhd_body.extend_from_slice(&[0u8; 4]);
        mvhd_body.extend_from_slice(&1000u32.to_be_bytes()); // movie timescale
        mvhd_body.extend_from_slice(&((n * frame_delta / 30) as u32).to_be_bytes());
        mvhd_body.extend_from_slice(&[0u8; 76]);
        let mvhd = boxed(b"mvhd", &mvhd_body);

        let mut moov_body = Vec::new();
        moov_body.extend_from_slice(&mvhd);
        moov_body.extend_from_slice(&trak);
        let moov = boxed(b"moov", &moov_body);

        let mdat_off = (ftyp.len() + moov.len() + 8) as u32;
        // stco 를 실제 위치로 고쳐 다시 만든다
        let moov = rebuild_with_mdat_offset(&ftyp, &moov, mdat_off);

        let mut out = Vec::new();
        out.extend_from_slice(&ftyp);
        out.extend_from_slice(&moov);
        let mut mdat_body = vec![0u8; mdat_data_len];
        for i in 0..mandat_samples(n) {
            let p = i * sample_size as usize;
            // 첫 4바이트 = NAL 길이, 그 뒤 = NAL
            mdat_body[p..p + 4].copy_from_slice(&(8u32).to_be_bytes());
            mdat_body[p + 4] = if i % 30 == 0 { 0x65 } else { 0x41 };
        }
        out.extend_from_slice(&boxed(b"mdat", &mdat_body));
        out
    }

    fn mandat_samples(n: u32) -> usize {
        n as usize
    }

    /// `stco` 의 청크 위치만 바꿔 `moov` 를 다시 만든다(간단한 바이트 치환).
    fn rebuild_with_mdat_offset(ftyp: &[u8], moov: &[u8], mdat_off: u32) -> Vec<u8> {
        // stco 상자: 'stco' 뒤 4바이트 version/flags, 4바이트 개수, 4바이트 오프셋(0)
        let mut m = moov.to_vec();
        let mut i = 0usize;
        while i + 12 < m.len() {
            if &m[i..i + 4] == b"stco" {
                let p = i + 4 + 4 + 4;
                if p + 4 <= m.len() {
                    m[p..p + 4].copy_from_slice(&mdat_off.to_be_bytes());
                }
                break;
            }
            i += 1;
        }
        let _ = ftyp;
        m
    }
}

#[cfg(test)]
mod tests {
    use super::tests_support::sample_mp4;
    use super::*;
    use std::io::Cursor;

    fn open_mem(bytes: Vec<u8>) -> Mp4Demuxer {
        let size = bytes.len() as u64;
        Mp4Demuxer::open(Box::new(Cursor::new(bytes)), size).expect("MP4 를 열지 못했다")
    }

    #[test]
    fn reads_tracks_and_samples() {
        let d = open_mem(sample_mp4());
        assert_eq!(d.tracks().len(), 1);
        let t = &d.tracks()[0];
        assert_eq!(t.kind, Kind::Video);
        assert_eq!(t.codec, Codec::Avc);
        assert_eq!((t.width, t.height), (16, 16));
        assert_eq!(t.nal_len, 4);
        assert!(!t.csd.is_empty(), "avcC 에서 SPS/PPS 를 뽑아야 한다");
        assert_eq!(d.duration(), 3000);
    }

    #[test]
    fn packets_are_annexb_and_timed() {
        let mut d = open_mem(sample_mp4());
        let mut n = 0;
        let mut first_pts = -1;
        while let Some(p) = d.read() {
            if n == 0 {
                first_pts = p.pts;
                assert!(p.key, "첫 패킷은 키프레임");
                // 길이 앞머리(00 00 00 08)가 시작코드(00 00 00 01)로 바뀌어야 한다
                assert_eq!(&p.data[..4], &[0, 0, 0, 1]);
                assert_eq!(p.data.len(), 4 + 8);
            }
            n += 1;
        }
        assert_eq!(n, 90, "샘플 90개를 모두 꺼내야 한다");
        assert_eq!(first_pts, 0);
    }

    #[test]
    fn seek_lands_on_keyframe() {
        let mut d = open_mem(sample_mp4());
        assert!(d.seek(2000));
        let p = d.read().expect("시크 뒤 패킷");
        assert!(p.key);
        assert!(p.pts <= 2000, "키프레임은 목표보다 뒤면 안 된다: {}", p.pts);
        assert!(p.pts >= 1000, "2초로 시크했으면 1초 키프레임: {}", p.pts);
    }

    #[test]
    fn broken_file_is_none() {
        let junk = vec![0u8; 64];
        let size = junk.len() as u64;
        assert!(Mp4Demuxer::open(Box::new(Cursor::new(junk)), size).is_none());
        assert!(Mp4Demuxer::open(Box::new(Cursor::new(Vec::new())), 0).is_none());
    }

    #[test]
    fn moov_after_mdat() {
        // `mdat` 이 먼저 와도 그 상자를 건너뛰고 `moov` 를 찾아야 한다
        let mut f = Vec::new();
        f.extend_from_slice(&[0, 0, 0, 16]);
        f.extend_from_slice(b"mdat");
        f.extend_from_slice(&[0u8; 8]);
        let moov_body = {
            let mut b = Vec::new();
            b.extend_from_slice(&[0u8; 4]); // mvhd(빈 상자)
            b
        };
        f.extend_from_slice(&((moov_body.len() + 8) as u32).to_be_bytes());
        f.extend_from_slice(b"moov");
        f.extend_from_slice(&moov_body);
        let size = f.len() as u64;
        let mut src = Src::new(Box::new(Cursor::new(f)), size);
        assert_eq!(read_moov(&mut src).map(|m| m.len()), Some(moov_body.len()));
    }
}
