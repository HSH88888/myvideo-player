//! MKV·WebM — EBML 읽기.
//!
//! 구조: `EBML` 머리 → `Segment` → (`SeekHead`, `Info`, `Tracks`, `Cluster`…).
//! `Info` 에서 시간 단위(`TimestampScale`, 기본 1ms)와 길이, `Tracks` 에서 스트림 목록,
//! `Cluster` 에서 실제 패킷(`SimpleBlock`·`BlockGroup`)을 꺼낸다.
//!
//! 시크는 `Cues`(있으면)로 클러스터를 곧장 찾고, 없으면 읽으면서 모은 클러스터 목록을 쓴다.

use super::{Demuxer, Kind, Packet, ReadSeek, Src, Track};
use crate::codec::{self, Codec};
use crate::detect::Container;

// EBML ID
const ID_EBML: u32 = 0x1A45_DFA3;
const ID_SEGMENT: u32 = 0x1853_8067;
const ID_SEEKHEAD: u32 = 0x114D_9B74;
const ID_SEEK: u32 = 0x4DBB;
const ID_SEEK_ID: u32 = 0x53AB;
const ID_SEEK_POS: u32 = 0x53AC;
const ID_INFO: u32 = 0x1549_A966;
const ID_TIMESTAMP_SCALE: u32 = 0x2AD7_B1;
const ID_DURATION: u32 = 0x4489;
const ID_TRACKS: u32 = 0x1654_AE6B;
const ID_TRACK_ENTRY: u32 = 0xAE;
const ID_TRACK_NUMBER: u32 = 0xD7;
const ID_TRACK_TYPE: u32 = 0x83;
const ID_CODEC_ID: u32 = 0x86;
const ID_CODEC_PRIVATE: u32 = 0x63A2;
const ID_DEFAULT_DURATION: u32 = 0x23E3_83;
const ID_VIDEO: u32 = 0xE0;
const ID_PIXEL_WIDTH: u32 = 0xB0;
const ID_PIXEL_HEIGHT: u32 = 0xBA;
const ID_AUDIO: u32 = 0xE1;
const ID_SAMPLING_FREQ: u32 = 0xB5;
const ID_CHANNELS: u32 = 0x9F;
const ID_CLUSTER: u32 = 0x1F43_B675;
const ID_CLUSTER_TS: u32 = 0xE7;
const ID_SIMPLE_BLOCK: u32 = 0xA3;
const ID_BLOCK_GROUP: u32 = 0xA0;
const ID_BLOCK: u32 = 0xA1;
const ID_BLOCK_DURATION: u32 = 0x9B;
const ID_REFERENCE_BLOCK: u32 = 0xFB;
const ID_CUES: u32 = 0x1C53_BB6B;
const ID_CUE_POINT: u32 = 0xBB;
const ID_CUE_TIME: u32 = 0xB3;
const ID_CUE_TRACK_POS: u32 = 0xB7;
const ID_CUE_CLUSTER_POS: u32 = 0xF1;

/// 트랙 번호 → 트랙 자리, 기본 프레임 길이(ms).
struct TrackSlot {
    number: u32,
    index: usize,
    frame_ms: i64,
}

pub struct MkvDemuxer {
    src: Src,
    tracks: Vec<Track>,
    slots: Vec<TrackSlot>,
    duration: i64,
    scale_ns: u64,
    seg_start: u64,
    seg_end: u64,
    pos: u64,
    cluster_ts: i64,
    in_group: bool,
    group_key: bool,
    group_dur: i64,
    pending: Vec<Packet>,
    index: Vec<(i64, u64)>,
    cues: Vec<(i64, u64)>,
    started: bool,
}

impl MkvDemuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<MkvDemuxer> {
        let mut d = MkvDemuxer {
            src: Src::new(f, size),
            tracks: Vec::new(),
            slots: Vec::new(),
            duration: 0,
            scale_ns: 1_000_000,
            seg_start: 0,
            seg_end: size,
            pos: 0,
            cluster_ts: 0,
            in_group: false,
            group_key: true,
            group_dur: 0,
            pending: Vec::new(),
            index: Vec::new(),
            cues: Vec::new(),
            started: false,
        };
        if !d.read_headers() {
            return None;
        }
        Some(d)
    }

    /// 시간 눈금 → ms.
    fn ms(&self, ticks: i64) -> i64 {
        ((ticks as i128) * (self.scale_ns as i128) / 1_000_000i128) as i64
    }

    fn read_headers(&mut self) -> bool {
        // EBML 머리
        let (id, size, body) = match self.header_at(0) {
            Some(v) => v,
            None => return false,
        };
        if id != ID_EBML {
            return false;
        }
        let mut p = match size {
            Some(s2) => body + s2,
            None => body,
        };
        // Segment
        loop {
            if p + 2 > self.src.size() {
                return false;
            }
            let (sid, ssize, sbody) = match self.header_at(p) {
                Some(v) => v,
                None => return false,
            };
            if sid == ID_SEGMENT {
                self.seg_start = sbody;
                self.seg_end = match ssize {
                    Some(s2) => core::cmp::min(sbody + s2, self.src.size()),
                    None => self.src.size(),
                };
                break;
            }
            if sid == ID_CUES {
                let lim = match ssize {
                    Some(s2) => sbody + s2,
                    None => self.src.size(),
                };
                self.parse_cues(sbody, lim);
            }
            p = match ssize {
                Some(s2) => sbody + s2,
                None => return false,
            };
        }

        // Segment 안: SeekHead·Info·Tracks 를 찾고 첫 Cluster 에서 멈춘다
        let mut pos = self.seg_start;
        let mut cue_pos: Option<u64> = None;
        let mut guard = 0;
        while pos + 4 <= self.seg_end && guard < 512 {
            guard += 1;
            let (id, size, body) = match self.header_at(pos) {
                Some(v) => v,
                None => return false,
            };
            let end = match size {
                Some(s2) => body.saturating_add(s2),
                None => self.seg_end,
            };
            match id {
                ID_INFO => self.parse_info(body, end),
                ID_TRACKS => self.parse_tracks(body, end),
                ID_SEEKHEAD => cue_pos = cue_pos.or_else(|| self.parse_seekhead(body, end)),
                ID_CUES => self.parse_cues(body, end),
                ID_CLUSTER => {
                    self.pos = pos;
                    self.started = true;
                    break;
                }
                _ => {}
            }
            if end <= pos {
                break;
            }
            pos = end;
        }
        if let Some(cp) = cue_pos {
            if cp > 0 && cp < self.seg_end {
                self.parse_cues(cp, self.seg_end);
            }
        }
        if !self.started {
            self.pos = self.seg_start;
            self.started = true;
        }
        !self.tracks.is_empty()
    }

    fn parse_info(&mut self, start: u64, end: u64) {
        let mut p = start;
        while p + 2 < end {
            let (id, size, body) = match self.header_at(p) {
                Some(v) => v,
                None => return,
            };
            let bsize = match size {
                Some(s2) => s2,
                None => 0,
            };
            match id {
                ID_TIMESTAMP_SCALE => {
                    if let Some(v) = self.read_uint(body, bsize) {
                        if v > 0 {
                            self.scale_ns = v;
                        }
                    }
                }
                ID_DURATION => {
                    if let Some(f) = self.read_float(body, bsize) {
                        let ticks = f as i64;
                        self.duration = self.ms(ticks);
                    }
                }
                _ => {}
            }
            if body + bsize <= p {
                return;
            }
            p = body + bsize;
        }
    }

    fn parse_seekhead(&mut self, start: u64, end: u64) -> Option<u64> {
        let mut p = start;
        let mut cue: Option<u64> = None;
        while p + 2 < end {
            let (id, size, body) = match self.header_at(p) {
                Some(v) => v,
                None => return cue,
            };
            let bsize = size.unwrap_or(0);
            if id == ID_SEEK {
                let mut q = body;
                let mut seek_id: u32 = 0;
                let mut seek_pos: u64 = 0;
                while q + 2 < body + bsize {
                    let (sid, ssize, sbody) = match self.header_at(q) {
                        Some(v) => v,
                        None => break,
                    };
                    let sl = ssize.unwrap_or(0);
                    match sid {
                        ID_SEEK_ID => seek_id = self.read_uint(sbody, sl).unwrap_or(0) as u32,
                        ID_SEEK_POS => {
                            seek_pos = self.read_uint(sbody, sl).unwrap_or(0);
                        }
                        _ => {}
                    }
                    if sbody + sl <= q {
                        break;
                    }
                    q = sbody + sl;
                }
                if seek_id == ID_CUES && seek_pos > 0 {
                    cue = Some(self.seg_start + seek_pos);
                }
            }
            if body + bsize <= p {
                break;
            }
            p = body + bsize;
        }
        cue
    }

    fn parse_cues(&mut self, start: u64, end: u64) {
        let mut p = start;
        let mut guard = 0;
        while p + 2 < end && guard < 100000 {
            guard += 1;
            let (id, size, body) = match self.header_at(p) {
                Some(v) => v,
                None => return,
            };
            let bsize = size.unwrap_or(0);
            if id == ID_CUE_POINT {
                let mut q = body;
                let mut time: i64 = -1;
                let mut cpos: u64 = 0;
                while q + 2 < body + bsize {
                    let (cid, csize, cbody) = match self.header_at(q) {
                        Some(v) => v,
                        None => break,
                    };
                    let cl = csize.unwrap_or(0);
                    match cid {
                        ID_CUE_TIME => time = self.read_uint(cbody, cl).unwrap_or(0) as i64,
                        ID_CUE_TRACK_POS => {
                            // CueClusterPosition
                            let mut r = cbody;
                            while r + 2 < cbody + cl {
                                let (gid, gsize, gbody) = match self.header_at(r) {
                                    Some(v) => v,
                                    None => break,
                                };
                                let gl = gsize.unwrap_or(0);
                                if gid == ID_CUE_CLUSTER_POS {
                                    cpos = self.read_uint(gbody, gl).unwrap_or(0);
                                }
                                if gbody + gl <= r {
                                    break;
                                }
                                r = gbody + gl;
                            }
                        }
                        _ => {}
                    }
                    if cbody + cl <= q {
                        break;
                    }
                    q = cbody + cl;
                }
                if time >= 0 && cpos > 0 {
                    self.cues.push((self.ms(time), self.seg_start + cpos));
                }
            }
            if body + bsize <= p {
                return;
            }
            p = body + bsize;
        }
        self.cues.sort_by_key(|c| c.0);
    }

    fn parse_tracks(&mut self, start: u64, end: u64) {
        let mut p = start;
        while p + 2 < end {
            let (id, size, body) = match self.header_at(p) {
                Some(v) => v,
                None => return,
            };
            let bsize = size.unwrap_or(0);
            if id == ID_TRACK_ENTRY {
                self.parse_track_entry(body, body + bsize);
            }
            if body + bsize <= p {
                return;
            }
            p = body + bsize;
        }
    }

    fn parse_track_entry(&mut self, start: u64, end: u64) {
        let mut number = 0u32;
        let mut kind = Kind::Other;
        let mut codec_id = String::new();
        let mut private: Vec<u8> = Vec::new();
        let mut width = 0u32;
        let mut height = 0u32;
        let mut rate = 0u32;
        let mut channels = 0u32;
        let mut frame_ms = 0i64;

        let mut p = start;
        while p + 2 < end {
            let (id, size, body) = match self.header_at(p) {
                Some(v) => v,
                None => return,
            };
            let bsize = size.unwrap_or(0);
            match id {
                ID_TRACK_NUMBER => number = self.read_uint(body, bsize).unwrap_or(0) as u32,
                ID_TRACK_TYPE => {
                    kind = match self.read_uint(body, bsize).unwrap_or(0) {
                        1 => Kind::Video,
                        2 => Kind::Audio,
                        _ => Kind::Other,
                    }
                }
                ID_CODEC_ID => {
                    if bsize > 0 && bsize < 128 {
                        if let Some(v) = self.src.bytes_at(body, bsize as usize) {
                            codec_id = String::from_utf8_lossy(&v).trim_end_matches('\0').to_string();
                        }
                    }
                }
                ID_CODEC_PRIVATE => {
                    if bsize > 0 && bsize < 4 * 1024 * 1024 {
                        if let Some(v) = self.src.bytes_at(body, bsize as usize) {
                            private = v;
                        }
                    }
                }
                ID_DEFAULT_DURATION => {
                    if let Some(v) = self.read_uint(body, bsize) {
                        frame_ms = (v as i64) / 1_000_000;
                    }
                }
                ID_VIDEO => {
                    let mut q = body;
                    while q + 2 < body + bsize {
                        let (vid, vsize, vbody) = match self.header_at(q) {
                            Some(v) => v,
                            None => break,
                        };
                        let vl = vsize.unwrap_or(0);
                        match vid {
                            ID_PIXEL_WIDTH => width = self.read_uint(vbody, vl).unwrap_or(0) as u32,
                            ID_PIXEL_HEIGHT => {
                                height = self.read_uint(vbody, vl).unwrap_or(0) as u32
                            }
                            _ => {}
                        }
                        if vbody + vl <= q {
                            break;
                        }
                        q = vbody + vl;
                    }
                }
                ID_AUDIO => {
                    let mut q = body;
                    while q + 2 < body + bsize {
                        let (aid, asize, abody) = match self.header_at(q) {
                            Some(v) => v,
                            None => break,
                        };
                        let al = asize.unwrap_or(0);
                        match aid {
                            ID_SAMPLING_FREQ => {
                                rate = self.read_float(abody, al).unwrap_or(0.0) as u32
                            }
                            ID_CHANNELS => {
                                channels = self.read_uint(abody, al).unwrap_or(0) as u32
                            }
                            _ => {}
                        }
                        if abody + al <= q {
                            break;
                        }
                        q = abody + al;
                    }
                }
                _ => {}
            }
            if body + bsize <= p {
                return;
            }
            p = body + bsize;
        }
        if number == 0 || kind == Kind::Other {
            return;
        }
        let mut codec = codec::from_mkv_id(&codec_id);
        if codec == Codec::Unknown && !private.is_empty() {
            let up = codec_id.to_ascii_uppercase();
            if up == "V_MS/VFW/FOURCC" || up == "A_MS/ACM" {
                codec = codec::from_vfw_private(&private);
            }
        }
        let mut track = Track::new(number, kind, codec);
        track.width = width;
        track.height = height;
        track.sample_rate = rate;
        track.channels = channels;
        track.extra = private;
        if kind == Kind::Video {
            track.csd = codec::csd(codec, &track.extra);
            track.nal_len = codec::avcc_length_size(&track.extra);
        }
        let index = self.tracks.len();
        self.slots.push(TrackSlot { number, index, frame_ms });
        self.tracks.push(track);
    }

    /// 지금 위치의 EBML 원소 머리 — (ID, 크기, 내용 시작).
    fn header_at(&mut self, at: u64) -> Option<(u32, Option<u64>, u64)> {
        self.src.seek(at);
        let (id, idlen) = self.read_id()?;
        let p = at + idlen as u64;
        self.src.seek(p);
        let (size, slen) = self.read_size()?;
        let body = p + slen as u64;
        Some((id, size, body))
    }

    fn read_id(&mut self) -> Option<(u32, u32)> {
        let b = self.src.u8()?;
        let len = if b & 0x80 != 0 {
            1
        } else if b & 0x40 != 0 {
            2
        } else if b & 0x20 != 0 {
            3
        } else if b & 0x10 != 0 {
            4
        } else {
            return None;
        };
        let mut v = b as u32;
        for _ in 1..len {
            v = (v << 8) | self.src.u8()? as u32;
        }
        Some((v, len))
    }

    fn read_size(&mut self) -> Option<(Option<u64>, u32)> {
        let b = self.src.u8()?;
        let mut len = 1u32;
        let mut mask = 0x80u8;
        while len <= 8 && b & mask == 0 {
            mask >>= 1;
            len += 1;
        }
        if len > 8 {
            return None;
        }
        let mut v = (b & (mask - 1)) as u64;
        let mut all_ones = (b & (mask - 1)) == (mask - 1);
        for _ in 1..len {
            let n = self.src.u8()?;
            all_ones &= n == 0xFF;
            v = (v << 8) | n as u64;
        }
        if all_ones {
            Some((None, len))
        } else {
            Some((Some(v), len))
        }
    }

    fn read_uint(&mut self, at: u64, len: u64) -> Option<u64> {
        if len == 0 || len > 8 {
            return None;
        }
        let v = self.src.bytes_at(at, len as usize)?;
        let mut out = 0u64;
        for b in v {
            out = (out << 8) | b as u64;
        }
        Some(out)
    }

    fn read_float(&mut self, at: u64, len: u64) -> Option<f64> {
        let v = self.src.bytes_at(at, len as usize)?;
        match len {
            4 => {
                let mut b = [0u8; 4];
                b.copy_from_slice(&v);
                Some(f32::from_be_bytes(b) as f64)
            }
            8 => {
                let mut b = [0u8; 8];
                b.copy_from_slice(&v);
                Some(f64::from_be_bytes(b))
            }
            _ => None,
        }
    }

    /// 클러스터 안 원소를 차례로 보며 패킷을 모은다.
    fn fill(&mut self) -> bool {
        let mut guard = 0u32;
        while self.pending.is_empty() {
            guard += 1;
            if guard > 200_000 {
                return false;
            }
            if self.pos + 2 > self.seg_end {
                return false;
            }
            let (id, size, body) = match self.header_at(self.pos) {
                Some(v) => v,
                None => return false,
            };
            let bsize = match size {
                Some(s2) => s2 as u64,
                None => 0,
            };
            let end = if size.is_some() { body + bsize } else { self.seg_end };
            match id {
                ID_CLUSTER => {
                    self.cluster_ts = 0;
                    self.in_group = false;
                    if self.index.len() < 200_000 {
                        self.index.push((self.ms(self.cluster_ts), body));
                    }
                    self.pos = body;
                    if size.is_none() {
                        // 크기를 모르는 클러스터(생방송) — 다음 원소부터 그대로 읽는다
                        self.pos = body;
                    }
                }
                ID_CLUSTER_TS => {
                    let v = self.read_uint(body, bsize).unwrap_or(0) as i64;
                    self.cluster_ts = v;
                    let msnow = self.ms(v);
                    if let Some(last) = self.index.last_mut() {
                        if last.1 == self.pos {
                            last.0 = msnow;
                        }
                    }
                    self.pos = end;
                }
                ID_SIMPLE_BLOCK => {
                    if bsize > 0 && bsize < 16 * 1024 * 1024 {
                        if let Some(data) = self.src.bytes_at(body, bsize as usize) {
                            let base = self.ms(self.cluster_ts);
                            self.push_block(&data, base, None, true, true);
                        }
                    }
                    self.pos = end;
                }
                ID_BLOCK_GROUP => {
                    self.in_group = true;
                    self.group_key = true;
                    self.group_dur = 0;
                    self.pos = body;
                }
                ID_BLOCK => {
                    if bsize > 0 && bsize < 16 * 1024 * 1024 {
                        if let Some(data) = self.src.bytes_at(body, bsize as usize) {
                            let base = self.ms(self.cluster_ts);
                            let dur = self.group_dur;
                            self.push_block(&data, base, Some(dur), self.group_key, false);
                        }
                    }
                    self.pos = end;
                }
                ID_REFERENCE_BLOCK => {
                    self.group_key = false;
                    self.pos = end;
                }
                ID_BLOCK_DURATION => {
                    let v = self.read_uint(body, bsize).unwrap_or(0) as i64;
                    self.group_dur = v;
                    self.pos = end;
                }
                ID_CUES => {
                    self.parse_cues(body, end);
                    self.pos = end;
                }
                _ => {
                    if end <= self.pos {
                        return false;
                    }
                    self.pos = end;
                }
            }
            if self.in_group && self.pos >= self.seg_end {
                self.in_group = false;
            }
        }
        !self.pending.is_empty()
    }

    /// 블록(한 덩이, 또는 여러 프레임이 묶인 것)을 패킷으로 나눈다.
    fn push_block(
        &mut self,
        data: &[u8],
        base_ms: i64,
        group_dur: Option<i64>,
        key: bool,
        simple: bool,
    ) {
        let mut p = 0usize;
        let (track_no, n) = match read_vint(data, p) {
            Some(v) => v,
            None => return,
        };
        p += n;
        if p + 3 > data.len() {
            return;
        }
        let rel = i16::from_be_bytes([data[p], data[p + 1]]) as i64;
        p += 2;
        let flags = data[p];
        p += 1;
        let ts = base_ms + self.ms(rel);
        let keyframe = if simple { flags & 0x80 != 0 } else { key };
        let lacing = (flags >> 1) & 0x03;
        let frames = match split_lacing(data, p, lacing) {
            Some(f) => f,
            None => return,
        };
        let idx = match self.slots.iter().find(|s| s.number as u64 == track_no) {
            Some(s) => s.index,
            None => return,
        };
        let track_id = self.tracks.get(idx).map(|t| t.id).unwrap_or(0);
        let step = match group_dur {
            Some(d) if d > 0 && frames.len() > 1 => self.ms(d) / frames.len() as i64,
            _ => {
                let fm = self.slots.iter().find(|s| s.number as u64 == track_no).map(|s| s.frame_ms).unwrap_or(0);
                if fm > 0 {
                    fm
                } else {
                    0
                }
            }
        };
        for (i, f) in frames.iter().enumerate() {
            if f.is_empty() {
                continue;
            }
            self.pending.push(Packet {
                track: track_id,
                pts: ts + step * i as i64,
                key: keyframe && (i == 0 || lacing == 0),
                data: f.to_vec(),
            });
        }
    }
}

/// EBML 가변 정수(부호 없음) — (값, 바이트 수).
fn read_vint(data: &[u8], p: usize) -> Option<(u64, usize)> {
    let b = *data.get(p)?;
    if b == 0 {
        return None;
    }
    let mut len = 1usize;
    let mut mask = 0x80u8;
    while len <= 8 && b & mask == 0 {
        mask >>= 1;
        len += 1;
    }
    if len > 8 || p + len > data.len() {
        return None;
    }
    let mut v = (b & (mask - 1)) as u64;
    for i in 1..len {
        v = (v << 8) | data[p + i] as u64;
    }
    Some((v, len))
}

/// EBML 가변 정수(부호 있음).
fn read_vint_signed(data: &[u8], p: usize) -> Option<(i64, usize)> {
    let (raw, n) = read_vint(data, p)?;
    let bits = n * 8;
    if bits == 0 || bits > 63 {
        return Some((raw as i64, n));
    }
    let bias = 1i64 << (bits - 1);
    Some(((raw as i64) - bias, n))
}

/// 레이싱(lacing)으로 묶인 프레임을 나눈다 — (프레임들, 시작 위치).
fn split_lacing<'a>(data: &'a [u8], start: usize, lacing: u8) -> Option<Vec<&'a [u8]>> {
    if start >= data.len() {
        return None;
    }
    if lacing == 0 {
        return Some(vec![&data[start..]]);
    }
    let count = data[start] as usize + 1;
    let mut p = start + 1;
    if count < 1 || count > 256 {
        return None;
    }
    if lacing == 2 {
        // 고정 크기
        let total = data.len() - p;
        if total % count != 0 {
            return None;
        }
        let each = total / count;
        let mut out = Vec::with_capacity(count);
        for i in 0..count {
            out.push(&data[p + i * each..p + (i + 1) * each]);
        }
        return Some(out);
    }
    let mut sizes: Vec<usize> = Vec::with_capacity(count);
    if lacing == 1 {
        // Xiph
        for i in 0..count {
            if i + 1 == count {
                sizes.push(0);
                break;
            }
            let mut s = 0usize;
            loop {
                let b = *data.get(p)?;
                p += 1;
                s += b as usize;
                if b != 255 {
                    break;
                }
            }
            sizes.push(s);
        }
    } else {
        // EBML
        for i in 0..count {
            if i + 1 == count {
                sizes.push(0);
                break;
            }
            let (v, n) = read_vint_signed(data, p)?;
            p += n;
            if v < 0 {
                return None;
            }
            sizes.push(v as usize);
        }
    }
    let mut out = Vec::with_capacity(count);
    let mut used = 0usize;
    for (i, s) in sizes.iter().enumerate() {
        if i + 1 == count {
            let rest = data.get(p + used..)?;
            out.push(rest);
            break;
        }
        let e = p + used + *s;
        if e > data.len() {
            return None;
        }
        out.push(&data[p + used..e]);
        used += *s;
    }
    Some(out)
}

impl Demuxer for MkvDemuxer {
    fn container(&self) -> Container {
        Container::Matroska
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        if self.pending.is_empty() && !self.fill() {
            return None;
        }
        if self.pending.is_empty() {
            return None;
        }
        Some(self.pending.remove(0))
    }

    fn seek(&mut self, ms: i64) -> bool {
        if self.tracks.is_empty() {
            return false;
        }
        let target = if ms < 0 { 0 } else { ms };
        // Cues 우선, 없으면 읽으면서 모은 클러스터 목록
        let list: &Vec<(i64, u64)> = if !self.cues.is_empty() { &self.cues } else { &self.index };
        let mut pos: Option<u64> = None;
        for (t, p) in list.iter() {
            if *t <= target {
                pos = Some(*p);
            } else {
                break;
            }
        }
        let at = match pos {
            Some(p) => p,
            None => self.seg_start,
        };
        self.pos = at;
        self.pending.clear();
        self.cluster_ts = 0;
        self.in_group = false;
        // 목표 시각 근처까지 클러스터를 넘긴다
        let mut guard = 0u32;
        while guard < 200_000 {
            guard += 1;
            match self.fill() {
                true => {}
                false => return true,
            }
            let last = self.pending.last().map(|p| p.pts).unwrap_or(0);
            if last >= target {
                break;
            }
            self.pending.clear();
        }
        // 목표보다 앞선 프레임은 버린다 — 첫 프레임은 키프레임이어야 한다
        let mut keep_from = 0usize;
        for (i, p) in self.pending.iter().enumerate() {
            if p.key && p.pts <= target {
                keep_from = i;
            }
            if p.pts > target {
                break;
            }
        }
        if keep_from > 0 {
            self.pending.drain(0..keep_from);
        }
        true
    }
}
