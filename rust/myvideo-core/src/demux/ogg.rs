//! OGG·OGV — 페이지를 모아 패킷을 만든다.
//!
//! 페이지마다 `granule`(그 페이지 끝의 시간)이 있다. Vorbis·Opus 는 샘플 수, Theora 는
//! 프레임 번호(상위 비트에 키프레임 위치)라, 그것으로 시각을 계산한다.
//!
//! 첫 페이지(BOS)의 패킷 이름(`\x01vorbis`, `OpusHead`, `\x80theora`, `\x7FFLAC`)으로 스트림을 안다.

use super::{le32, le64, Demuxer, Kind, Packet, ReadSeek, Src, Track};
use crate::codec::{self, Codec};
use crate::detect::Container;

struct Stream {
    serial: u32,
    track: usize,
    /// 조립 중인 패킷
    buf: Vec<u8>,
    /// 페이지 시간(ms)
    page_ms: i64,
    prev_ms: i64,
    /// 프레임 길이(ms) — Theora
    frame_ms: i64,
    /// granule → ms 로 바꾸는 분모(Vorbis·Opus: 샘플레이트)
    rate: u32,
    /// Theora 인가(프레임 번호 기반)
    theora: bool,
    /// 설정 패킷(앞 1~3개)은 내보내지 않는다
    skipped: u32,
    /// 스트림이 처음에 갖는 설정 패킷 수
    hdr_packets: u32,
    /// 모아 둔 설정 패킷(Vorbis ident + setup) — 디코더가 요구한다
    hdr: Vec<u8>,
}

pub struct OggDemuxer {
    src: Src,
    tracks: Vec<Track>,
    streams: Vec<Stream>,
    pos: u64,
    size: u64,
    duration: i64,
    index: Vec<(i64, u64)>,
    ready: Vec<Packet>,
    eof: bool,
    /// 방금 읽은 페이지가 BOS(스트림 시작)였나
    last_bos: bool,
}

impl OggDemuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<OggDemuxer> {
        let mut src = Src::new(f, size);
        let mut d = OggDemuxer {
            src,
            tracks: Vec::new(),
            streams: Vec::new(),
            pos: 0,
            size,
            duration: 0,
            index: Vec::new(),
            ready: Vec::new(),
            eof: false,
            last_bos: false,
        };
        // 앞쪽 BOS 페이지들로 스트림을 **모두** 안다 (영상 BOS 다음에 소리 BOS 가 온다)
        let mut guard = 0;
        let mut last_bos = false;
        while guard < 32 {
            guard += 1;
            let before = d.tracks.len();
            if !d.read_page() {
                break;
            }
            let grew = d.tracks.len() > before;
            let bos_this = d.last_bos;
            if grew {
                last_bos = bos_this;
            } else if !bos_this && !d.tracks.is_empty() {
                // 설정 페이지가 끝나고 실제 데이터 페이지가 나왔다
                break;
            }
            if !last_bos && !d.tracks.is_empty() && !bos_this {
                break;
            }
        }
        if d.tracks.is_empty() {
            d.src = Src::new(Box::new(std::io::Cursor::new(Vec::<u8>::new())), 0);
            return None;
        }
        d.pos = 0;
        d.streams.iter_mut().for_each(|s| {
            s.buf.clear();
            s.skipped = s.hdr_packets;
            s.prev_ms = 0;
        });
        d.ready.clear();
        d.scan_tail();
        Some(d)
    }

    /// 페이지 하나를 읽어 패킷을 만든다.
    fn read_page(&mut self) -> bool {
        if self.pos + 27 > self.size {
            return false;
        }
        let mut h = [0u8; 27];
        if !self.src.read_at(self.pos, &mut h) {
            return false;
        }
        if &h[0..4] != b"OggS" {
            // 동기 찾기
            let mut p = self.pos + 1;
            let limit = core::cmp::min(self.size, self.pos + 256 * 1024);
            let mut b = [0u8; 4];
            while p + 4 < limit {
                if self.src.read_at(p, &mut b) && &b == b"OggS" {
                    self.pos = p;
                    return self.read_page();
                }
                p += 1;
            }
            return false;
        }
        let header_type = h[5];
        self.last_bos = header_type & 0x02 != 0;
        let granule = le64(&h, 6).unwrap_or(u64::MAX);
        let serial = le32(&h, 14).unwrap_or(0);
        let nsegs = h[26] as usize;
        let mut lace = vec![0u8; nsegs];
        if nsegs > 0 && !self.src.read_at(self.pos + 27, &mut lace) {
            return false;
        }
        let mut payload_len = 0usize;
        for l in lace.iter() {
            payload_len += *l as usize;
        }
        let body = self.pos + 27 + nsegs as u64;
        if body + payload_len as u64 > self.size {
            return false;
        }
        self.pos = body + payload_len as u64;
        if self.index.len() < 100_000 {
            self.index.push((0, body));
        }

        let idx = match self.streams.iter().position(|s| s.serial == serial) {
            Some(i) => i,
            None => {
                if header_type & 0x02 == 0 {
                    return true; // 처음 보는 스트림인데 BOS 가 아니다
                }
                // 첫 패킷을 읽어 스트림 종류를 안다
                if lace.is_empty() {
                    return true;
                }
                let first_len = lace[0] as usize;
                let first = match self.src.bytes_at(body, first_len) {
                    Some(v) => v,
                    None => return true,
                };
                match self.identify(&first, serial) {
                    Some(i) => {
                        // 식별 패킷은 설정값으로만 쓰고 건너뛴다
                        let mut skip = 1u32;
                        if self.tracks.get(self.streams[i].track).map(|t| t.codec) == Some(Codec::Vorbis) {
                            skip = 3; // ident·comment·setup
                        }
                        if let Some(cs) = self.streams.get_mut(i) {
                            cs.skipped = skip;
                        }
                        i
                    }
                    None => return true,
                }
            }
        };

        // 페이지의 시간
        let (page_ms, prev_ms, frame_ms, theora) = {
            let st = match self.streams.get(idx) {
                Some(s) => s,
                None => return true,
            };
            let ms = self.granule_ms(st, granule);
            (ms, st.prev_ms, st.frame_ms, st.theora)
        };
        let packets_in_page = lace.iter().filter(|l| **l < 255).count().max(1);
        let step = if page_ms > prev_ms { (page_ms - prev_ms) / packets_in_page as i64 } else { frame_ms };
        let mut seq = 0i64;
        let mut offset = 0usize;
        for l in lace.iter() {
            let n = *l as usize;
            if n > 0 {
                if let Some(chunk) = self.src.bytes_at(body + offset as u64, n) {
                    if let Some(st) = self.streams.get_mut(idx) {
                        if st.buf.len() < 8 * 1024 * 1024 {
                            st.buf.extend_from_slice(&chunk);
                        }
                    }
                }
            }
            offset += n;
            if *l < 255 {
                // 패킷 하나 완성
                let data = match self.streams.get_mut(idx) {
                    Some(st) => core::mem::take(&mut st.buf),
                    None => Vec::new(),
                };
                let mut skipping = false;
                let mut which = 0u32;
                if let Some(st) = self.streams.get_mut(idx) {
                    if st.skipped > 0 {
                        which = st.skipped;
                        st.hdr_packets = st.hdr_packets.max(1);
                        st.skipped -= 1;
                        skipping = true;
                    }
                }
                if skipping {
                    // Vorbis: 첫 패킷(ident)과 마지막 설정 패킷(setup)을 이어 붙여 디코더에 준다
                    if let Some(st) = self.streams.get_mut(idx) {
                        if which == st.hdr_packets {
                            st.hdr = data.clone();
                        } else if which == 1 && !data.is_empty() {
                            st.hdr.extend_from_slice(&data);
                            let track = st.track;
                            let combined = st.hdr.clone();
                            if let Some(t) = self.tracks.get_mut(track) {
                                if t.codec == Codec::Vorbis && &combined[..combined.len().min(7)] == b"\x01vorbis" {
                                    t.extra = combined;
                                }
                            }
                        }
                    }
                    continue;
                }
                if data.is_empty() {
                    seq += 1;
                    continue;
                }
                let track = self.streams.get(idx).map(|s| s.track).unwrap_or(0);
                let track_id = self.tracks.get(track).map(|t| t.id).unwrap_or(0);
                let codec = self.tracks.get(track).map(|t| t.codec).unwrap_or(Codec::Unknown);
                let pts = if page_ms > 0 { prev_ms + step * seq } else { prev_ms };
                let key = if theora {
                    self.theora_key(granule)
                } else {
                    true
                };
                if self.ready.len() < 64 {
                    self.ready.push(Packet { track: track_id, pts: pts.max(0), key, data });
                }
                seq += 1;
                let _ = codec;
            }
        }
        if let Some(st) = self.streams.get_mut(idx) {
            st.prev_ms = if page_ms > 0 { page_ms } else { st.prev_ms };
        }
        let _ = header_type;
        true
    }

    fn theora_key(&self, granule: u64) -> bool {
        // granule: [키프레임 위치(<<30)] + 프레임 번호(<<6) + delta
        let key_shift = (granule >> 30) as u32;
        let frame_no = (granule >> 6) as u32;
        key_shift == 0 || frame_no == key_shift
    }

    fn granule_ms(&self, st: &Stream, granule: u64) -> i64 {
        if granule == u64::MAX {
            return -1;
        }
        if st.theora {
            let frames = (granule >> 6) as i64;
            frames * st.frame_ms
        } else if st.rate > 0 {
            ((granule as i128) * 1000i128 / (st.rate as i128)) as i64
        } else {
            -1
        }
    }

    fn identify(&mut self, first: &[u8], serial: u32) -> Option<usize> {
        let mut skipped = 1u32;
        let mut track;
        let mut rate = 0u32;
        let mut channels = 0u32;
        let mut theora = false;
        let mut frame_ms = 0i64;
        if first.len() >= 16 && &first[..7] == b"\x01vorbis" {
            channels = (first[11] as u32).min(8);
            rate = le32(first, 12).unwrap_or(0);
            track = Track::new(0, Kind::Audio, Codec::Vorbis);
            skipped = 3; // ident·comment·setup
        } else if first.len() >= 12 && &first[..8] == b"OpusHead" {
            skipped = 2; // OpusHead·OpusTags
            channels = (first[9] as u32).min(8);
            rate = 48000;
            track = Track::new(0, Kind::Audio, Codec::Opus);
        } else if first.len() >= 40 && &first[..7] == b"\x80theora" {
            // Theora 식별 머리: 0x80 "theora" / vmaj vmin vrev / fmbw fmbh / picw(3) pich(3) /
            //                   picx picy / frn(4) frd(4) / parn pard / cs / nombr(3) …
            let picw = ((first[14] as u32) << 16) | ((first[15] as u32) << 8) | first[16] as u32;
            let pich = ((first[17] as u32) << 16) | ((first[18] as u32) << 8) | first[19] as u32;
            let frn = ((first[22] as u32) << 24)
                | ((first[23] as u32) << 16)
                | ((first[24] as u32) << 8)
                | first[25] as u32;
            let frd = ((first[26] as u32) << 24)
                | ((first[27] as u32) << 16)
                | ((first[28] as u32) << 8)
                | first[29] as u32;
            theora = true;
            if frn > 0 && frd > 0 {
                frame_ms = ((frd as i64) * 1000 / frn as i64).max(1);
            }
            track = Track::new(0, Kind::Video, Codec::Theora);
            track.width = picw;
            track.height = pich;
            skipped = 3;
        } else if first.len() >= 9 && &first[..5] == b"\x7FFLAC" {
            let mut t = Track::new(0, Kind::Audio, Codec::Flac);
            if first.len() >= 17 + 34 {
                let info = &first[17..17 + 34];
                t.sample_rate = (((info[10] as u32) << 12) | ((info[11] as u32) << 4) | ((info[12] as u32) >> 4)) & 0xFFFFF;
                let ch = (((info[12] as u32) & 0x0E) >> 1) + 1;
                t.channels = ch;
                t.extra = info.to_vec();
            }
            track = t;
            rate = track.sample_rate;
            channels = track.channels;
        } else {
            return None;
        }
        track.sample_rate = if rate > 0 { rate } else { track.sample_rate };
        track.channels = if channels > 0 { channels } else { track.channels };
        let idx = self.tracks.len();
        track.id = (idx as u32) + 1;
        self.tracks.push(track);
        self.streams.push(Stream {
            serial,
            track: idx,
            buf: Vec::new(),
            page_ms: 0,
            prev_ms: 0,
            frame_ms,
            rate: if rate > 0 { rate } else { 48000 },
            theora,
            skipped,
            hdr_packets: skipped,
            hdr: Vec::new(),
        });
        Some(self.streams.len() - 1)
    }

    /// 끝부분에서 마지막 granule 을 찾아 길이를 어림한다.
    fn scan_tail(&mut self) {
        if self.size < 64 {
            return;
        }
        let span = core::cmp::min(self.size, 512 * 1024);
        let start = self.size - span;
        let mut best_ms = 0i64;
        let mut p = start;
        let mut h = [0u8; 27];
        let mut guard = 0;
        while p + 27 < self.size && guard < 200_000 {
            guard += 1;
            if !self.src.read_at(p, &mut h) {
                break;
            }
            if &h[0..4] == b"OggS" {
                let granule = le64(&h, 6).unwrap_or(u64::MAX);
                let serial = le32(&h, 14).unwrap_or(0);
                if let Some(st) = self.streams.iter().find(|s| s.serial == serial) {
                    let ms = self.granule_ms(st, granule);
                    if ms > best_ms {
                        best_ms = ms;
                    }
                }
                let nsegs = h[26] as usize;
                // 다음 페이지로
                let mut lace = vec![0u8; nsegs];
                if nsegs > 0 && self.src.read_at(p + 27, &mut lace) {
                    let mut plen = 0usize;
                    for l in lace.iter() {
                        plen += *l as usize;
                    }
                    p = p + 27 + nsegs as u64 + plen as u64;
                    continue;
                }
            }
            p += 1;
        }
        self.duration = best_ms + 20;
    }
}

impl Demuxer for OggDemuxer {
    fn container(&self) -> Container {
        Container::Ogg
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        let mut guard = 0u32;
        loop {
            if let Some(p) = self.ready.first() {
                let p = p.clone();
                self.ready.remove(0);
                return Some(p);
            }
            guard += 1;
            if guard > 200_000 || self.eof {
                return None;
            }
            if !self.read_page() {
                self.eof = true;
                return None;
            }
        }
    }

    fn seek(&mut self, ms: i64) -> bool {
        let target = if ms < 0 { 0 } else { ms };
        self.ready.clear();
        for s in self.streams.iter_mut() {
            s.buf.clear();
            s.prev_ms = target;
        }
        let dur = if self.duration > 0 { self.duration } else { 1 };
        let frac = (target as f64 / dur as f64).max(0.0).min(1.0);
        let mut p = ((self.size as f64) * frac) as u64;
        // 다음 페이지 머리로
        let mut h = [0u8; 4];
        let mut guard = 0;
        while p + 4 < self.size && guard < 256 * 1024 {
            guard += 1;
            if self.src.read_at(p, &mut h) && &h == b"OggS" {
                break;
            }
            p += 1;
        }
        self.pos = core::cmp::min(p, self.size);
        self.eof = false;
        true
    }
}

// 컴파일 경고 방지용 — `codec` 모듈을 이 파일에서도 쓴다는 표시
#[allow(unused_imports)]
use codec as _codec_ref;

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn page(header_type: u8, granule: u64, serial: u32, seq: u32, packets: &[&[u8]]) -> Vec<u8> {
        let mut lacing = Vec::new();
        let mut body = Vec::new();
        for p in packets {
            let mut left = p.len();
            loop {
                if left >= 255 {
                    lacing.push(255u8);
                    left -= 255;
                } else {
                    lacing.push(left as u8);
                    break;
                }
            }
            body.extend_from_slice(p);
        }
        let mut v = Vec::new();
        v.extend_from_slice(b"OggS");
        v.push(0); // version
        v.push(header_type);
        v.extend_from_slice(&granule.to_le_bytes());
        v.extend_from_slice(&serial.to_le_bytes());
        v.extend_from_slice(&seq.to_le_bytes());
        v.extend_from_slice(&0u32.to_le_bytes()); // crc (검사하지 않는다)
        v.push(lacing.len() as u8);
        v.extend_from_slice(&lacing);
        v.extend_from_slice(&body);
        v
    }

    /// Vorbis 소리 — 머리 3패킷 + 오디오 2패킷(각 1024샘플, 44100Hz).
    fn ogg_bytes() -> Vec<u8> {
        let mut ident = Vec::new();
        ident.extend_from_slice(b"\x01vorbis");
        ident.extend_from_slice(&0u32.to_le_bytes());
        ident.push(2); // 채널
        ident.extend_from_slice(&44100u32.to_le_bytes());
        ident.extend_from_slice(&0u32.to_le_bytes());
        ident.extend_from_slice(&0u32.to_le_bytes());
        ident.extend_from_slice(&0u32.to_le_bytes());
        ident.push(0xB8);

        let mut comment = Vec::new();
        comment.extend_from_slice(b"\x03vorbis");
        comment.extend_from_slice(&[0, 0, 0, 0, 0, 0, 0, 0, 1, b'x', 0, 0, 0, 0]);
        let mut setup = Vec::new();
        setup.extend_from_slice(b"\x05vorbis");
        setup.extend_from_slice(&[0x42; 32]);

        let mut out = Vec::new();
        out.extend_from_slice(&page(0x02, 0, 1234, 0, &[&ident]));
        out.extend_from_slice(&page(0x00, 0, 1234, 1, &[&comment, &setup]));
        out.extend_from_slice(&page(0x00, 1024, 1234, 2, &[&[0x11u8; 40]]));
        out.extend_from_slice(&page(0x04, 2048, 1234, 3, &[&[0x22u8; 40]]));
        out
    }

    #[test]
    fn reads_vorbis_track() {
        let bytes = ogg_bytes();
        let size = bytes.len() as u64;
        let d = OggDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("OGG");
        assert_eq!(d.tracks().len(), 1);
        let t = &d.tracks()[0];
        assert_eq!(t.kind, Kind::Audio);
        assert_eq!(t.codec, Codec::Vorbis);
        assert_eq!(t.sample_rate, 44100);
        assert_eq!(t.channels, 2);
        assert!(d.duration() >= 46, "마지막 granule 2048/44100 ≈ 46ms");
    }

    #[test]
    fn skips_vorbis_headers_and_times_packets() {
        let bytes = ogg_bytes();
        let size = bytes.len() as u64;
        let mut d = OggDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("OGG");
        let p1 = d.read().expect("첫 오디오 패킷");
        assert_eq!(p1.data.len(), 40);
        assert!(p1.pts <= 30, "1024샘플 = 23ms 근처: {}", p1.pts);
        let p2 = d.read().expect("둘째 오디오 패킷");
        assert!(p2.pts >= p1.pts);
        assert!(d.read().is_none());
    }

    #[test]
    fn not_ogg() {
        let junk = vec![0u8; 64];
        let size = junk.len() as u64;
        assert!(OggDemuxer::open(Box::new(Cursor::new(junk)), size).is_none());
    }
}
