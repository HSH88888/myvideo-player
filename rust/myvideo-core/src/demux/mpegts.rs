//! MPEG-TS·M2TS·MTS — 188바이트 패킷에서 PES 를 모아 패킷을 만든다.
//!
//! 1) `PAT`(PID 0) → 프로그램의 `PMT` PID
//! 2) `PMT` → 프로그램을 이루는 스트림(PID + stream_type)
//! 3) 각 PID 의 PES 를 모아 PTS 와 함께 한 패킷으로
//!
//! 광고·방송 녹화처럼 파일이 커도, 끝부분에서 마지막 PTS 를 찾아 길이를 어림한다.

use super::{be16, Demuxer, Kind, Packet, ReadSeek, Src, Track};
use crate::codec::{self, Codec};
use crate::detect::Container;

/// PES 하나를 모으는 자리.
struct Es {
    pid: u16,
    track: usize,
    buf: Vec<u8>,
    pts: i64,
    target: usize,
    active: bool,
}

pub struct TsDemuxer {
    src: Src,
    tracks: Vec<Track>,
    streams: Vec<Es>,
    ins: Vec<Es>,
    size: u64,
    pkt: usize,
    base: usize,
    pos: u64,
    pmt_pid: u16,
    ready: Vec<Packet>,
    duration: i64,
    index: Vec<(i64, u64)>,
    tail_scanned: bool,
    /// 첫 PTS(ms) — 방송 녹화는 0 이 아닌 값에서 시작한다. 모든 시각에서 이 값을 뺀다.
    base_ms: i64,
    /// 끝부분에서 찾은 가장 큰 PTS(ms).
    tail_max_ms: i64,
}

impl TsDemuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<TsDemuxer> {
        let mut src = Src::new(f, size);
        let (pkt, base) = detect_packet(&mut src, size)?;
        let mut d = TsDemuxer {
            src,
            tracks: Vec::new(),
            streams: Vec::new(),
            ins: Vec::new(),
            size,
            pkt,
            base,
            pos: 0,
            pmt_pid: 0,
            ready: Vec::new(),
            duration: 0,
            index: Vec::new(),
            tail_scanned: false,
            base_ms: -1,
            tail_max_ms: 0,
        };
        // 앞쪽에서 PAT·PMT 를 찾는다(없으면 첫 PUSI 로 트랙을 어림한다)
        let mut tries = 0;
        while d.tracks.is_empty() && tries < 20000 {
            tries += 1;
            if !d.step() {
                break;
            }
        }
        if d.tracks.is_empty() {
            return None;
        }
        d.pos = 0;
        d.ins.clear();
        d.ready.clear();
        // 길이·첫 PTS — 열 때 한 번 (실패해도 재생은 된다)
        d.scan_tail();
        d.pos = 0;
        Some(d)
    }

    /// TS 패킷 하나를 읽어 처리한다.
    fn step(&mut self) -> bool {
        if self.pos + (self.base + self.pkt) as u64 > self.size {
            return false;
        }
        let mut head = [0u8; 4];
        if !self.src.read_at(self.pos + self.base as u64, &mut head) {
            return false;
        }
        if head[0] != 0x47 {
            // 동기를 잃었다 — 다음 0x47 을 찾아 본다
            if !self.resync() {
                return false;
            }
            return true;
        }
        let pusi = head[1] & 0x40 != 0;
        let pid = (((head[1] & 0x1F) as u16) << 8) | head[2] as u16;
        let afc = (head[3] >> 4) & 0x03;
        let mut off = self.pos + (self.base + 4) as u64;
        let pkt_end = self.pos + (self.base + self.pkt) as u64;
        let mut payload_at = off;
        if afc == 2 || afc == 3 {
            let mut al = [0u8; 1];
            if !self.src.read_at(off, &mut al) {
                return false;
            }
            let alen = al[0] as u64;
            payload_at = off + 1 + alen;
            off = payload_at;
        }
        self.pos = pkt_end;
        if afc == 0 || afc == 2 {
            return true; // 페이로드 없음
        }
        if payload_at >= pkt_end {
            return true;
        }
        let plen = (pkt_end - payload_at) as usize;
        if plen == 0 || plen > 184 {
            return true;
        }
        let payload = match self.src.bytes_at(payload_at, plen) {
            Some(v) => v,
            None => return false,
        };

        if pid == 0 {
            self.parse_pat(&payload);
            return true;
        }
        if self.pmt_pid != 0 && pid == self.pmt_pid {
            self.parse_pmt(&payload);
            return true;
        }
        if self.streams.is_empty() {
            return true;
        }
        let idx = match self.streams.iter().position(|s| s.pid == pid) {
            Some(i) => i,
            None => return true,
        };
        if pusi {
            self.flush(idx);
            // PES 머리
            if payload.len() < 9 || payload[0] != 0 || payload[1] != 0 || payload[2] != 1 {
                return true;
            }
            let mut p = 6usize;
            let flags = payload.get(7).copied().unwrap_or(0);
            if payload.len() > 8 {
                p = 9;
            }
            let pts = if flags & 0x80 != 0 && payload.len() >= 14 {
                read_pts(&payload[9..14])
            } else {
                -1
            };
            let pes_len = be16(&payload, 4).unwrap_or(0) as usize;
            let body_start = if flags & 0xC0 != 0 {
                p + (payload.get(8).copied().unwrap_or(0) as usize)
            } else {
                p
            };
            let body_start = core::cmp::min(body_start, payload.len());
            if let Some(es) = self.streams.get_mut(idx) {
                es.buf.clear();
                es.buf.extend_from_slice(&payload[body_start..]);
                es.pts = pts;
                // PES_packet_length 는 6바이트 머리 뒤 길이 — 그중 이미 읽은 머리 부분을 뺀다
                es.target = if pes_len > 6 && body_start >= 6 {
                    pes_len.saturating_sub(body_start - 6)
                } else {
                    0
                };
                es.active = true;
                if self.index.len() < 200_000 {
                    self.index.push((pts.max(0), self.pos));
                }
                if pts >= 0 && self.base_ms < 0 {
                    self.base_ms = pts_ms(pts);
                }
            }
        } else if let Some(es) = self.streams.get_mut(idx) {
            if es.active && es.buf.len() < 4 * 1024 * 1024 {
                es.buf.extend_from_slice(&payload);
            }
        }
        // 길이를 아는 PES(주로 소리)는 다 찼으면 바로 내보낸다
        if let Some(es) = self.streams.get(idx) {
            if es.active && es.target > 0 && es.buf.len() >= es.target {
                self.flush(idx);
            }
        }
        true
    }

    fn resync(&mut self) -> bool {
        let step = (self.base + self.pkt) as u64;
        let mut p = self.pos + 1;
        let limit = core::cmp::min(self.size, self.pos + 4 * 1024 * 1024);
        while p + 1 < limit {
            let mut b = [0u8; 1];
            if !self.src.read_at(p, &mut b) {
                return false;
            }
            if b[0] == 0x47 {
                let mut b2 = [0u8; 1];
                if !self.src.read_at(p + step, &mut b2) {
                    // 마지막 근처면 그것으로 끝
                    self.pos = p;
                    return true;
                }
                if b2[0] == 0x47 {
                    self.pos = p;
                    return true;
                }
            }
            p += 1;
        }
        false
    }

    fn flush(&mut self, idx: usize) {
        let base = self.base_ms;
        let (track_id, codec, data, pts) = match self.streams.get_mut(idx) {
            Some(es) => {
                if !es.active || es.buf.is_empty() {
                    es.active = false;
                    return;
                }
                es.active = false;
                let track_id = self.tracks.get(es.track).map(|t| t.id).unwrap_or(0);
                let codec = self.tracks.get(es.track).map(|t| t.codec).unwrap_or(Codec::Unknown);
                let raw = if es.pts >= 0 { pts_ms(es.pts) } else { 0 };
                let pts = if base > 0 && raw >= base { raw - base } else { raw };
                let data = core::mem::take(&mut es.buf);
                (track_id, codec, data, pts)
            }
            None => return,
        };
        if data.len() < 2 {
            return;
        }
        // AAC 은 ADTS 머리를 떼어 **프레임 하나씩** 내보낸다 — 디코더는 한 패킷에 프레임 하나를 원한다
        if codec == Codec::Aac {
            let frames = codec::adts_frames(&data);
            if frames.is_empty() {
                return;
            }
            let (mut rate, mut ch) = (0u32, 0u32);
            if let Some((_, r, c)) = codec::parse_adts(&data) {
                rate = r;
                ch = c;
            }
            if let Some(ti) = self.streams.get(idx).map(|s| s.track) {
                if let Some(t) = self.tracks.get_mut(ti) {
                    if t.sample_rate == 0 && rate > 0 {
                        t.sample_rate = rate;
                    }
                    if t.channels == 0 && ch > 0 {
                        t.channels = ch;
                    }
                }
            }
            let step = if rate > 0 { 1024 * 1000 / rate as i64 } else { 23 };
            for (i, f) in frames.into_iter().enumerate() {
                if self.ready.len() < 4096 {
                    self.ready.push(Packet {
                        track: track_id,
                        pts: pts + step * i as i64,
                        key: true,
                        data: f,
                    });
                }
            }
            return;
        }
        // 영상이면 스트림 안의 SPS/PPS 로 CSD 를 채운다
        if codec == Codec::Avc || codec == Codec::Hevc {
            let has_csd = self.tracks.get(idx_track(&self.streams, idx)).map(|t| !t.csd.is_empty()).unwrap_or(true);
            if !has_csd {
                let csd = codec::annexb_params(&data, codec == Codec::Hevc);
                if !csd.is_empty() {
                    if let Some(ti) = self.streams.get(idx).map(|s| s.track) {
                        if let Some(t) = self.tracks.get_mut(ti) {
                            t.csd = csd;
                        }
                    }
                }
            }
        }
        let key = match codec {
            Codec::Avc | Codec::Hevc => !data.is_empty() && is_keyframe(&data, codec == Codec::Hevc),
            _ => true,
        };
        if self.ready.len() < 64 {
            self.ready.push(Packet { track: track_id, pts, key, data });
        }
    }

    fn parse_pat(&mut self, payload: &[u8]) {
        // pointer_field
        let mut p = 0usize;
        if let Some(&pf) = payload.first() {
            p = 1 + pf as usize;
        }
        let sec = match payload.get(p..) {
            Some(s) => s,
            None => return,
        };
        if sec.len() < 8 || sec[0] != 0x00 {
            return;
        }
        let seclen = (((sec[1] & 0x0F) as usize) << 8) | sec[2] as usize;
        let end = core::cmp::min(3 + seclen.saturating_sub(4), sec.len());
        let mut q = 8usize;
        while q + 4 <= end {
            let program = be16(sec, q).unwrap_or(0);
            let pid = (((sec[q + 2] & 0x1F) as u16) << 8) | sec[q + 3] as u16;
            if program != 0 && pid != 0x1FFF {
                self.pmt_pid = pid;
                return;
            }
            q += 4;
        }
    }

    fn parse_pmt(&mut self, payload: &[u8]) {
        let mut p = 0usize;
        if let Some(&pf) = payload.first() {
            p = 1 + pf as usize;
        }
        let sec = match payload.get(p..) {
            Some(s) => s,
            None => return,
        };
        if sec.len() < 12 || sec[0] != 0x02 {
            return;
        }
        let seclen = (((sec[1] & 0x0F) as usize) << 8) | sec[2] as usize;
        let end = core::cmp::min(3 + seclen.saturating_sub(4), sec.len());
        let mut q = 12usize;
        while q + 5 <= end {
            let stype = sec[q];
            let pid = (((sec[q + 1] & 0x1F) as u16) << 8) | sec[q + 2] as u16;
            let ei_len = (((sec[q + 3] & 0x0F) as usize) << 8) | sec[q + 4] as usize;
            let es_end = core::cmp::min(q + 5 + ei_len, end);
            if self.streams.iter().any(|s| s.pid == pid) {
                q = es_end;
                continue;
            }
            let mut codec = codec::from_ts_stream_type(stype);
            let mut kind = if codec.is_audio() {
                Kind::Audio
            } else if codec.is_video() {
                Kind::Video
            } else {
                Kind::Other
            };
            // 사설 스트림(0x06)은 기술자를 본다
            if stype == 0x06 {
                let mut d = q + 5;
                while d + 2 <= es_end {
                    let tag = sec[d];
                    let dl = sec[d + 1] as usize;
                    if tag == 0x6A {
                        codec = Codec::Ac3;
                        kind = Kind::Audio;
                    } else if tag == 0x7A {
                        codec = Codec::Eac3;
                        kind = Kind::Audio;
                    } else if tag == 0x7B {
                        codec = Codec::Hevc;
                        kind = Kind::Video;
                    }
                    if d + 2 + dl > es_end {
                        break;
                    }
                    d += 2 + dl;
                }
            }
            q = es_end;
            if kind == Kind::Other || codec == Codec::Unknown {
                continue;
            }
            let mut t = Track::new(0, kind, codec);
            let idx = self.tracks.len();
            t.id = (idx as u32) + 1;
            t.annexb = kind == Kind::Video;
            t.nal_len = 0;
            self.tracks.push(t);
            self.streams.push(Es {
                pid,
                track: idx,
                buf: Vec::new(),
                pts: -1,
                target: 0,
                active: false,
            });
        }
    }

    /// 파일 끝부분에서 마지막 PTS 를 찾아 길이를 어림한다(앞부분에서 첫 PTS 도).
    fn scan_tail(&mut self) {
        if self.tail_scanned {
            return;
        }
        self.tail_scanned = true;
        // 첫 PTS — 방송 녹화는 0 이 아닌 값에서 시작한다
        if self.base_ms < 0 {
            let step0 = (self.base + self.pkt) as u64;
            let mut q = 0u64;
            let mut guard0 = 0;
            while q + step0 < core::cmp::min(self.size, 4 * 1024 * 1024) && guard0 < 200_000 {
                guard0 += 1;
                let mut h0 = [0u8; 1];
                if !self.src.read_at(q + self.base as u64, &mut h0) {
                    break;
                }
                if h0[0] == 0x47 {
                    if let Some(pts) = self.pes_pts_at(q) {
                        if pts >= 0 {
                            self.base_ms = pts_ms(pts);
                            break;
                        }
                    }
                    q += step0;
                } else {
                    q += 1;
                }
            }
        }
        let span = core::cmp::min(self.size, 4 * 1024 * 1024);
        let start = self.size.saturating_sub(span);
        let step = (self.base + self.pkt) as u64;
        let mut p = start;
        // 동기 맞추기
        let mut b = [0u8; 1];
        let mut guard = 0;
        while p + 1 < self.size && guard < 4096 {
            guard += 1;
            if self.src.read_at(p, &mut b) && b[0] == 0x47 {
                break;
            }
            p += 1;
        }
        while p + step < self.size {
            let mut head = [0u8; 14];
            if !self.src.read_at(p + self.base as u64, &mut head) {
                break;
            }
            if head[0] == 0x47 {
                let pusi = head[1] & 0x40 != 0;
                let pid = (((head[1] & 0x1F) as u16) << 8) | head[2] as u16;
                if pusi && self.streams.iter().any(|s| s.pid == pid) {
                    if let Some(off) = self.pes_pts_at(p) {
                        let ms = pts_ms(off);
                        if ms > self.tail_max_ms {
                            self.tail_max_ms = ms;
                        }
                    }
                }
                p += step;
            } else {
                p += 1;
            }
        }
        let base = if self.base_ms > 0 { self.base_ms } else { 0 };
        if self.tail_max_ms > base {
            self.duration = self.tail_max_ms - base + 40;
        }
    }

    fn pes_pts_at(&mut self, packet_at: u64) -> Option<i64> {
        let mut head = [0u8; 64];
        let base = packet_at + self.base as u64;
        if !self.src.read_at(base, &mut head) {
            return None;
        }
        let afc = (head[3] >> 4) & 0x03;
        let mut off = 4usize;
        if afc == 2 || afc == 3 {
            off += 1 + head[4] as usize;
        }
        if off + 14 > head.len() {
            return None;
        }
        if head[off] != 0 || head[off + 1] != 0 || head[off + 2] != 1 {
            return None;
        }
        let flags = head[off + 7];
        if flags & 0x80 == 0 {
            return None;
        }
        Some(read_pts(&head[off + 9..off + 14]))
    }
}

/// `streams[idx].track` — 잠금 없이 꺼내기 위한 작은 도우미.
fn idx_track(streams: &[Es], idx: usize) -> usize {
    streams.get(idx).map(|s| s.track).unwrap_or(0)
}

/// H.264/H.265 키프레임인가 — NAL 종류로 본다(IDR 5, 또는 HEVC 16~21).
fn is_keyframe(data: &[u8], hevc: bool) -> bool {
    let mut i = 0usize;
    while i + 3 < data.len() {
        if data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1 {
            let nal = data[i + 3];
            if hevc {
                let t = (nal >> 1) & 0x3F;
                if t >= 16 && t <= 21 {
                    return true;
                }
            } else if nal & 0x1F == 5 {
                return true;
            }
            i += 3;
        } else {
            i += 1;
        }
    }
    false
}

/// 전체 33bit PTS → 90kHz 눈금.
fn read_pts(b: &[u8]) -> i64 {
    if b.len() < 5 {
        return -1;
    }
    let b0 = b[0] as i64;
    let b1 = b[1] as i64;
    let b2 = b[2] as i64;
    let b3 = b[3] as i64;
    let b4 = b[4] as i64;
    ((b0 & 0x0E) << 29) | ((b1 & 0xFF) << 22) | ((b2 & 0xFE) << 14) | ((b3 & 0xFF) << 7) | ((b4 & 0xFE) >> 1)
}

fn pts_ms(pts: i64) -> i64 {
    if pts <= 0 {
        return 0;
    }
    pts / 90
}

/// 188 / 192 / 204 바이트 중 어느 것인가, 그리고 패킷 앞에 붙은 여분(base).
fn detect_packet(src: &mut Src, size: u64) -> Option<(usize, usize)> {
    let n = core::cmp::min(size, 4096) as usize;
    let head = src.bytes_at(0, n)?;
    for (pkt, base) in [(188usize, 0usize), (192, 4), (204, 0)] {
        let mut hits = 0;
        let mut ok = true;
        let mut start = 0usize;
        // 첫 동기 위치 찾기
        while start + base < head.len() && head[start + base] != 0x47 {
            start += 1;
        }
        let mut p = start;
        while p + base + pkt <= head.len() && hits < 5 {
            if head[p + base] != 0x47 {
                ok = false;
                break;
            }
            hits += 1;
            p += pkt;
        }
        if ok && hits >= 3 {
            return Some((pkt, start + base));
        }
    }
    // 앞이 잘린 파일 — 188 로 보고 첫 동기를 찾는다
    let mut p = 0usize;
    while p + 188 * 2 < head.len() {
        if head[p] == 0x47 && head[p + 188] == 0x47 {
            return Some((188, p));
        }
        p += 1;
    }
    None
}

impl Demuxer for TsDemuxer {
    fn container(&self) -> Container {
        Container::MpegTs
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        if self.duration == 0 {
            let save = self.pos;
            self.scan_tail();
            self.pos = save;
        }
        let mut guard = 0u32;
        loop {
            if let Some(p) = self.ready.first() {
                let p = p.clone();
                self.ready.remove(0);
                return Some(p);
            }
            guard += 1;
            if guard > 400_000 {
                return None;
            }
            if !self.step() {
                // 파일 끝 — 남은 PES 를 모두 내보낸다
                let mut i = 0;
                while i < self.streams.len() {
                    self.flush(i);
                    i += 1;
                }
                if let Some(p) = self.ready.first() {
                    let p = p.clone();
                    self.ready.remove(0);
                    return Some(p);
                }
                return None;
            }
        }
    }

    fn seek(&mut self, ms: i64) -> bool {
        let target = if ms < 0 { 0 } else { ms };
        self.ready.clear();
        for es in self.streams.iter_mut() {
            es.active = false;
            es.buf.clear();
        }
        // 모아 둔 목록 → 목표보다 앞선 마지막 PES
        let mut best: Option<u64> = None;
        for (t, p) in self.index.iter() {
            if *t <= target {
                best = Some(*p);
            } else {
                break;
            }
        }
        if let Some(p) = best {
            self.pos = align(self.base, self.pkt, p);
            return true;
        }
        // 목록이 없으면 길이 비례로 어림하고 동기를 맞춘다
        let dur = if self.duration > 0 { self.duration } else { 1 };
        let frac = (target as f64 / dur as f64).max(0.0).min(1.0);
        let mut p = ((self.size as f64) * frac) as u64;
        p = align(self.base, self.pkt, p);
        let mut b = [0u8; 1];
        let mut guard = 0;
        while p + 1 < self.size && guard < 4 * 1024 * 1024 {
            guard += 1;
            if self.src.read_at(p, &mut b) && b[0] == 0x47 {
                break;
            }
            p += 1;
        }
        self.pos = p;
        true
    }
}

fn align(base: usize, pkt: usize, p: u64) -> u64 {
    let step = (base + pkt) as u64;
    if step == 0 {
        return p;
    }
    p / step * step
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn psi(table_id: u8, body: &[u8]) -> Vec<u8> {
        let mut s = vec![table_id];
        let seclen = (body.len() + 4) as u16;
        s.push(0xB0 | ((seclen >> 8) as u8 & 0x0F));
        s.push((seclen & 0xFF) as u8);
        s.extend_from_slice(body);
        s.extend_from_slice(&[0, 0, 0, 0]); // CRC
        s
    }

    fn ts_packet(pid: u16, pusi: bool, cc: u8, payload: &[u8]) -> Vec<u8> {
        let mut v = Vec::with_capacity(188);
        v.push(0x47);
        v.push((if pusi { 0x40 } else { 0 }) | ((pid >> 8) as u8 & 0x1F));
        v.push((pid & 0xFF) as u8);
        let n = core::cmp::min(payload.len(), 182);
        let stuff = 184 - n; // 적응 필드로 채운다
        if stuff == 0 {
            v.push(0x10 | cc);
        } else {
            v.push(0x30 | cc);
            v.push((stuff - 1) as u8);
            if stuff >= 2 {
                v.push(0x00); // flags
                for _ in 0..stuff - 2 {
                    v.push(0xFF);
                }
            }
        }
        v.extend_from_slice(&payload[..n]);
        while v.len() < 188 {
            v.push(0xFF);
        }
        v
    }

    fn pts_bytes(pts: i64) -> [u8; 5] {
        let p = pts as u64;
        [
            (0x21 | ((p >> 29) & 0x0E) as u8) as u8,
            ((p >> 22) & 0xFF) as u8,
            (0x01 | ((p >> 14) & 0xFE) as u8) as u8,
            ((p >> 7) & 0xFF) as u8,
            (0x01 | ((p << 1) & 0xFE) as u8) as u8,
        ]
    }

    fn pes(stream_id: u8, ms: i64, payload: &[u8]) -> Vec<u8> {
        let mut v = vec![0, 0, 1, stream_id, 0, 0, 0x80, 0x80, 0x05];
        v.extend_from_slice(&pts_bytes(ms * 90));
        v.extend_from_slice(payload);
        let len = v.len() - 6;
        v[4] = (len >> 8) as u8;
        v[5] = len as u8;
        v
    }

    /// H.264 영상 3프레임(0/40/80ms) + AAC 소리 2프레임.
    fn ts_bytes() -> Vec<u8> {
        let mut out = Vec::new();
        // PAT — 프로그램 1 → PMT PID 0x1000
        let mut pat = vec![0x00, 0x01, 0xC1, 0x00, 0x00];
        pat.extend_from_slice(&1u16.to_be_bytes());
        pat.extend_from_slice(&(0xE000u16 | 0x1000).to_be_bytes());
        out.extend_from_slice(&ts_packet(0, true, 0, &[&[0x00u8][..], &psi(0x00, &pat)[..]].concat()));

        // PMT — 영상 0x100(H.264), 소리 0x101(AAC)
        let mut pmt = vec![0x00, 0x01, 0xC1, 0x00, 0x00];
        pmt.extend_from_slice(&(0xE000u16 | 0x0100).to_be_bytes()); // PCR PID
        pmt.extend_from_slice(&0xF000u16.to_be_bytes());
        pmt.extend_from_slice(&[0x1B]);
        pmt.extend_from_slice(&(0xE000u16 | 0x0100).to_be_bytes());
        pmt.extend_from_slice(&0xF000u16.to_be_bytes());
        pmt.extend_from_slice(&[0x0F]);
        pmt.extend_from_slice(&(0xE000u16 | 0x0101).to_be_bytes());
        pmt.extend_from_slice(&0xF000u16.to_be_bytes());
        out.extend_from_slice(&ts_packet(0x1000, true, 0, &[&[0x00u8][..], &psi(0x02, &pmt)[..]].concat()));

        // 영상 — SPS·PPS·IDR (Annex-B)
        let sps = [0u8, 0, 0, 1, 0x67, 0x42, 0xC0, 0x1F];
        let pps = [0u8, 0, 0, 1, 0x68, 0xCE, 0x3C, 0x80];
        for (i, ms) in [0i64, 40, 80].iter().enumerate() {
            let mut payload = Vec::new();
            if i == 0 {
                payload.extend_from_slice(&sps);
                payload.extend_from_slice(&pps);
            }
            payload.extend_from_slice(&[0, 0, 0, 1, if i == 0 { 0x65 } else { 0x41 }, 0x88, 0x84, 0x00]);
            let p = pes(0xE0, *ms, &payload);
            out.extend_from_slice(&ts_packet(0x0100, true, i as u8, &p));
        }

        // 소리 — ADTS AAC 2프레임
        for (i, ms) in [0i64, 23].iter().enumerate() {
            let mut adts = vec![0xFFu8, 0xF1, 0x50, 0x80, 0x01, 0x60, 0xFC];
            adts.extend_from_slice(&[1, 2, 3, 4]);
            let p = pes(0xC0, *ms, &adts);
            out.extend_from_slice(&ts_packet(0x0101, true, i as u8, &p));
        }
        out
    }

    #[test]
    fn reads_pat_pmt_tracks() {
        let bytes = ts_bytes();
        let size = bytes.len() as u64;
        let d = TsDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("TS");
        assert_eq!(d.tracks().len(), 2);
        let v = d.tracks().iter().find(|t| t.kind == Kind::Video).expect("영상");
        assert_eq!(v.codec, Codec::Avc);
        let a = d.tracks().iter().find(|t| t.kind == Kind::Audio).expect("소리");
        assert_eq!(a.codec, Codec::Aac);
    }

    #[test]
    fn reads_pes_packets_with_pts() {
        let bytes = ts_bytes();
        let size = bytes.len() as u64;
        let mut d = TsDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("TS");
        let mut vpts = Vec::new();
        let mut apts = Vec::new();
        while let Some(p) = d.read() {
            let t = d.tracks().iter().find(|t| t.id == p.track).expect("트랙");
            if t.kind == Kind::Video {
                vpts.push(p.pts);
                if vpts.len() == 1 {
                    assert!(!p.data.is_empty());
                }
            } else {
                apts.push(p.pts);
                // ADTS 머리(7바이트)가 떨어져 나가야 한다
                assert_eq!(p.data, vec![1, 2, 3, 4]);
            }
        }
        assert_eq!(vpts, vec![0, 40, 80]);
        assert_eq!(apts, vec![0, 23]);
        // 첫 영상 프레임에서 SPS/PPS 를 뽑아 CSD 로 두어야 한다
        let v = d.tracks().iter().find(|t| t.kind == Kind::Video).expect("영상");
        assert!(v.csd.starts_with(&[0, 0, 0, 1, 0x67]), "SPS 로 시작: {:?}", v.csd);
    }

    #[test]
    fn ts_seek_uses_index() {
        let bytes = ts_bytes();
        let size = bytes.len() as u64;
        let mut d = TsDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("TS");
        while d.read().is_some() {}
        assert!(d.seek(60));
        let mut got = None;
        while let Some(p) = d.read() {
            let t = d.tracks().iter().find(|t| t.id == p.track).expect("트랙");
            if t.kind == Kind::Video {
                got = Some(p.pts);
                break;
            }
        }
        assert!(got.unwrap_or(-1) >= 0);
    }

    #[test]
    fn not_ts() {
        let junk = vec![0u8; 400];
        let size = junk.len() as u64;
        assert!(TsDemuxer::open(Box::new(Cursor::new(junk)), size).is_none());
    }
}
