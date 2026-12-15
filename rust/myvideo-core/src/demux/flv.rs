//! FLV·F4V — 태그(오디오 8 / 영상 9 / 스크립트 18)를 차례로 읽는다.
//!
//! 영상 태그 첫 바이트가 `프레임종류(4) | 코덱(4)`, AVC·HEVC 는 그다음 바이트가
//! `0`(설정값 = avcC/hvcC) 인지 `1`(실제 프레임) 인지를 알린다.
//! 소리 태그도 같은 모양(`형식(4) | …`)이고, AAC 는 그다음 바이트가 설정값/프레임을 가른다.

use super::{be24, be32, Demuxer, Kind, Packet, ReadSeek, Src, Track};
use crate::codec::{self, Codec};
use crate::detect::Container;

pub struct FlvDemuxer {
    src: Src,
    tracks: Vec<Track>,
    /// 영상/소리 트랙 자리 (없으면 None).
    video: Option<usize>,
    audio: Option<usize>,
    pos: u64,
    end: u64,
    duration: i64,
    index: Vec<(i64, u64)>,
    pending: Option<Packet>,
}

impl FlvDemuxer {
    pub fn open(f: Box<dyn ReadSeek>, size: u64) -> Option<FlvDemuxer> {
        let mut src = Src::new(f, size);
        let mut h = [0u8; 9];
        if !src.read_at(0, &mut h) {
            return None;
        }
        if &h[0..3] != b"FLV" {
            return None;
        }
        let data_offset = be32(&h, 5).unwrap_or(9) as u64;
        let mut d = FlvDemuxer {
            src,
            tracks: Vec::new(),
            video: None,
            audio: None,
            // 머리(9바이트) 뒤 PreviousTagSize(4바이트) 다음이 첫 태그다
            pos: if data_offset >= 9 && data_offset + 4 < size { data_offset + 4 } else { 13 },
            end: size,
            duration: 0,
            index: Vec::new(),
            pending: None,
        };
        // 메타데이터(duration)와 첫 태그를 훑어 트랙을 만든다
        d.scan_header();
        if d.tracks.is_empty() {
            return None;
        }
        Some(d)
    }

    /// 앞쪽 태그 몇 개를 보며 스트림과 길이를 알아낸다.
    fn scan_header(&mut self) {
        let start = self.pos;
        let mut p = start;
        let mut guard = 0;
        while p + 11 <= self.end && guard < 64 {
            guard += 1;
            let mut th = [0u8; 11];
            if !self.src.read_at(p, &mut th) {
                break;
            }
            let ttype = th[0];
            let dsize = be24(&th, 1).unwrap_or(0) as u64;
            let ts = self.tag_ts(&th);
            let body = p + 11;
            if body + dsize > self.end {
                break;
            }
            match ttype {
                18 => {
                    if self.duration == 0 {
                        if let Some(dur) = self.script_duration(body, dsize as usize) {
                            self.duration = dur;
                        }
                    }
                }
                9 => {
                    let mut d = [0u8; 8];
                    let n = core::cmp::min(dsize as usize, 8);
                    if n > 0 && self.src.read_at(body, &mut d[..n]) {
                        let idx = self.ensure_video(&d[..n]);
                        let codec = self.tracks.get(idx).map(|t| t.codec).unwrap_or(Codec::Unknown);
                        // AVC·HEVC 설정값 태그 — 여기서 CSD 를 채워야 MediaCodec 을 열 수 있다
                        if (codec == Codec::Avc || codec == Codec::Hevc)
                            && d.get(1).copied().unwrap_or(1) == 0
                        {
                            let start = if dsize > 5 { 5 } else { 2 };
                            if let Some(full) = self.src.bytes_at(body, dsize as usize) {
                                if full.len() > start {
                                    let extra = full[start..].to_vec();
                                    if let Some(t) = self.tracks.get_mut(idx) {
                                        t.csd = codec::csd(t.codec, &extra);
                                        t.nal_len = codec::avcc_length_size(&extra);
                                        t.extra = extra;
                                    }
                                }
                            }
                        }
                    }
                }
                8 => {
                    let mut d = [0u8; 2];
                    let n = core::cmp::min(dsize as usize, 2);
                    if n > 0 && self.src.read_at(body, &mut d[..n]) {
                        let idx = self.ensure_audio(&d[..n]);
                        if d[1] == 0 && dsize > 2 {
                            if let Some(full) = self.src.bytes_at(body, dsize as usize) {
                                let asc = full[2..].to_vec();
                                if let Some(t) = self.tracks.get_mut(idx) {
                                    fill_aac_params(t, &asc);
                                    t.extra = asc;
                                }
                            }
                        }
                    }
                }
                _ => {}
            }
            let _ = ts;
            if self.video.is_some() && self.audio.is_some() && self.duration > 0 {
                break;
            }
            p = body + dsize + 4;
        }
        self.pos = start;
        // 0 이면 첫 영상 태그 시각으로 채운다(뒤에서)
    }

    fn tag_ts(&self, th: &[u8]) -> i64 {
        let lo = be24(th, 4).unwrap_or(0) as i64;
        let hi = th[7] as i64;
        lo | (hi << 24)
    }

    fn script_duration(&mut self, body: u64, len: usize) -> Option<i64> {
        if len == 0 || len > 1024 * 1024 {
            return None;
        }
        let data = self.src.bytes_at(body, len)?;
        let needle = b"duration";
        let pos = data.windows(needle.len()).position(|w| w == needle)?;
        let p = pos + needle.len();
        // AMF0: 0x00 + 8바이트 double
        if data.get(p) == Some(&0x00) && p + 9 <= data.len() {
            let mut b = [0u8; 8];
            b.copy_from_slice(&data[p + 1..p + 9]);
            let secs = f64::from_be_bytes(b);
            if secs.is_finite() && secs > 0.0 && secs < 24.0 * 3600.0 {
                return Some((secs * 1000.0) as i64);
            }
        }
        None
    }

    fn ensure_video(&mut self, head: &[u8]) -> usize {
        if let Some(i) = self.video {
            return i;
        }
        let id = head.first().copied().unwrap_or(0);
        let codec = codec::from_flv_video(id & 0x0F);
        let mut t = Track::new(0, Kind::Video, codec);
        t.annexb = false;
        let idx = self.tracks.len();
        t.id = (idx as u32) + 1;
        self.tracks.push(t);
        self.video = Some(idx);
        idx
    }

    fn ensure_audio(&mut self, head: &[u8]) -> usize {
        if let Some(i) = self.audio {
            return i;
        }
        let fmt = (head.first().copied().unwrap_or(0) >> 4) & 0x0F;
        let mut t = Track::new(0, Kind::Audio, codec::from_flv_audio(fmt));
        t.channels = if head.first().map(|b| b & 0x01 != 0).unwrap_or(false) { 2 } else { 1 };
        t.sample_rate = match head.first().map(|b| (b >> 2) & 0x03).unwrap_or(3) {
            0 => 5512,
            1 => 11025,
            2 => 22050,
            _ => 44100,
        };
        let idx = self.tracks.len();
        t.id = (idx as u32) + 1;
        self.tracks.push(t);
        self.audio = Some(idx);
        idx
    }

    /// 다음 태그 하나 → 패킷(또는 없음).
    fn next_tag(&mut self) -> Option<Packet> {
        let mut guard = 0;
        while self.pos + 11 <= self.end {
            guard += 1;
            if guard > 200_000 {
                return None;
            }
            let mut th = [0u8; 11];
            if !self.src.read_at(self.pos, &mut th) {
                return None;
            }
            let ttype = th[0];
            let dsize = be24(&th, 1).unwrap_or(0) as u64;
            let ts = self.tag_ts(&th);
            let body = self.pos + 11;
            let next = body + dsize + 4;
            if body + dsize > self.end || dsize > 32 * 1024 * 1024 {
                self.pos = self.end;
                return None;
            }
            self.pos = next;
            if self.index.len() < 60_000 {
                self.index.push((ts, body));
            }
            if ttype != 8 && ttype != 9 {
                continue;
            }
            let data = match self.src.bytes_at(body, dsize as usize) {
                Some(d) => d,
                None => continue,
            };
            if ttype == 9 {
                if data.len() < 2 {
                    continue;
                }
                let idx = self.ensure_video(&data[..2]);
                let codec = self.tracks.get(idx).map(|t| t.codec).unwrap_or(Codec::Unknown);
                let frame_type = (data[0] >> 4) & 0x0F;
                let mut payload_start = 1usize;
                let mut key = frame_type == 1;
                let mut config = false;
                if codec == Codec::Avc || codec == Codec::Hevc {
                    let packet_type = data[1];
                    payload_start = 2;
                    if packet_type == 0 {
                        config = true;
                    } else if packet_type == 2 {
                        continue; // end-of-sequence
                    }
                    // 나머지 3바이트는 composition time offset
                    if data.len() >= 5 {
                        payload_start = 5;
                    }
                }
                if config {
                    let extra = data[payload_start..].to_vec();
                    if let Some(t) = self.tracks.get_mut(idx) {
                        t.csd = codec::csd(t.codec, &extra);
                        t.nal_len = codec::avcc_length_size(&extra);
                        t.extra = extra;
                    }
                    continue;
                }
                if data.len() <= payload_start {
                    continue;
                }
                let payload = data[payload_start..].to_vec();
                let track_codec = self.tracks.get(idx).map(|t| t.codec).unwrap_or(Codec::Unknown);
                let payload = if track_codec.length_prefixed() {
                    let ls = self.tracks.get(idx).map(|t| t.nal_len).unwrap_or(4);
                    codec::to_annexb(&payload, ls)
                } else {
                    payload
                };
                if track_codec == Codec::Avc || track_codec == Codec::Hevc {
                    // AVC 는 키프레임 표시가 프레임 종류로만 온다
                    key = key && frame_type == 1;
                }
                let track_id = self.tracks.get(idx).map(|t| t.id).unwrap_or(0);
                return Some(Packet { track: track_id, pts: ts, key, data: payload });
            } else {
                if data.is_empty() {
                    continue;
                }
                let idx = self.ensure_audio(&data[..1]);
                let codec = self.tracks.get(idx).map(|t| t.codec).unwrap_or(Codec::Unknown);
                let mut start = 1usize;
                if codec == Codec::Aac {
                    if data.len() < 2 {
                        continue;
                    }
                    if data[1] == 0 {
                        // ASC(설정값)
                        let asc = data[2..].to_vec();
                        if let Some(t) = self.tracks.get_mut(idx) {
                            fill_aac_params(t, &asc);
                            t.extra = asc;
                        }
                        continue;
                    }
                    start = 2;
                }
                if data.len() <= start {
                    continue;
                }
                let payload = data[start..].to_vec();
                let track_id = self.tracks.get(idx).map(|t| t.id).unwrap_or(0);
                return Some(Packet { track: track_id, pts: ts, key: true, data: payload });
            }
        }
        None
    }
}

/// AAC `AudioSpecificConfig` → 샘플레이트·채널 (비트 단위로 읽는다).
pub(crate) fn fill_aac_params(t: &mut Track, asc: &[u8]) {
    const RATES: [u32; 13] = [
        96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
    ];
    struct Bits<'a> {
        d: &'a [u8],
        p: usize,
    }
    impl<'a> Bits<'a> {
        fn read(&mut self, n: u32) -> Option<u32> {
            let mut v = 0u32;
            for _ in 0..n {
                let byte = self.d.get(self.p / 8)?;
                let bit = (byte >> (7 - (self.p % 8))) & 1;
                v = (v << 1) | bit as u32;
                self.p += 1;
            }
            Some(v)
        }
    }
    let mut b = Bits { d: asc, p: 0 };
    let mut otype = match b.read(5) {
        Some(v) => v,
        None => return,
    };
    if otype == 31 {
        otype = match b.read(6) {
            Some(v) => 32 + v,
            None => return,
        };
    }
    let idx = match b.read(4) {
        Some(v) => v,
        None => return,
    };
    let rate = if idx == 15 {
        match b.read(24) {
            Some(v) => v,
            None => return,
        }
    } else {
        RATES.get(idx as usize).copied().unwrap_or(0)
    };
    let ch = match b.read(4) {
        Some(v) => v,
        None => return,
    };
    if rate > 0 {
        t.sample_rate = rate;
    }
    if ch > 0 && ch <= 8 {
        t.channels = ch;
    }
    let _ = otype;
}

impl Demuxer for FlvDemuxer {
    fn container(&self) -> Container {
        Container::Flv
    }

    fn tracks(&self) -> &[Track] {
        &self.tracks
    }

    fn duration(&self) -> i64 {
        self.duration
    }

    fn read(&mut self) -> Option<Packet> {
        self.next_tag()
    }

    fn seek(&mut self, ms: i64) -> bool {
        let target = if ms < 0 { 0 } else { ms };
        // 앞서 읽으며 모은 태그 목록에서 목표보다 앞선 마지막 태그로
        let mut best: Option<u64> = None;
        for (t, p) in self.index.iter() {
            if *t <= target {
                best = Some(*p - 11);
            } else {
                break;
            }
        }
        self.pos = best.unwrap_or(13);
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn tag(ttype: u8, ts: u32, body: &[u8]) -> Vec<u8> {
        let mut v = Vec::new();
        v.push(ttype);
        let n = body.len() as u32;
        v.extend_from_slice(&[(n >> 16) as u8, (n >> 8) as u8, n as u8]);
        v.extend_from_slice(&[(ts >> 16) as u8, (ts >> 8) as u8, ts as u8, (ts >> 24) as u8]);
        v.extend_from_slice(&[0, 0, 0]); // stream id
        v.extend_from_slice(body);
        v.extend_from_slice(&(n + 11).to_be_bytes()); // prev tag size
        v
    }

    fn avcc() -> Vec<u8> {
        vec![0x01, 0x42, 0xC0, 0x1F, 0xFF, 0xE1, 0x00, 0x04, 0x67, 0x42, 0xC0, 0x1F, 0x01, 0x00, 0x02, 0x68, 0xCE]
    }

    /// AVC 영상 2프레임 + AAC 소리 2프레임 + 메타데이터(duration 2초).
    fn flv_bytes() -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(b"FLV\x01\x05\x00\x00\x00\x09");
        out.extend_from_slice(&[0, 0, 0, 0]);

        // onMetaData { duration: 2.0 }
        let mut meta = vec![0x02, 0x00, 0x0A];
        meta.extend_from_slice(b"onMetaData");
        meta.push(0x03); // object
        meta.extend_from_slice(&[0x00, 0x08]);
        meta.extend_from_slice(b"duration");
        meta.push(0x00);
        meta.extend_from_slice(&2.0f64.to_be_bytes());
        meta.extend_from_slice(&[0x00, 0x00, 0x09]); // object end
        out.extend_from_slice(&tag(18, 0, &meta));

        // AVC 설정값
        let mut cfg = vec![0x17, 0x00, 0, 0, 0];
        cfg.extend_from_slice(&avcc());
        out.extend_from_slice(&tag(9, 0, &cfg));

        // 영상 프레임 (키프레임) — 길이 앞머리 NAL 1개
        let mut frame = vec![0x17, 0x01, 0, 0, 0];
        frame.extend_from_slice(&[0, 0, 0, 5, 0x65, 0x88, 0x84, 0x21, 0x00]);
        out.extend_from_slice(&tag(9, 0, &frame));
        let mut frame2 = vec![0x27, 0x01, 0, 0, 0];
        frame2.extend_from_slice(&[0, 0, 0, 4, 0x41, 0x9A, 0x00, 0x11]);
        out.extend_from_slice(&tag(9, 40, &frame2));

        // AAC 설정값 — LC, 44100, 스테레오
        out.extend_from_slice(&tag(8, 0, &[0xAE, 0x00, 0x12, 0x10]));
        // AAC 프레임
        out.extend_from_slice(&tag(8, 0, &[0xAE, 0x01, 0x21, 0x22, 0x23]));
        out.extend_from_slice(&tag(8, 46, &[0xAE, 0x01, 0x31, 0x32]));
        out
    }

    #[test]
    fn reads_flv_tracks() {
        let bytes = flv_bytes();
        let size = bytes.len() as u64;
        let d = FlvDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("FLV");
        assert_eq!(d.duration(), 2000, "메타데이터의 duration");
        assert_eq!(d.tracks().len(), 2);
        let v = d.tracks().iter().find(|t| t.kind == Kind::Video).expect("영상");
        assert_eq!(v.codec, Codec::Avc);
        assert_eq!(v.nal_len, 4);
        assert!(!v.csd.is_empty(), "avcC 로 SPS/PPS");
        let a = d.tracks().iter().find(|t| t.kind == Kind::Audio).expect("소리");
        assert_eq!(a.codec, Codec::Aac);
        assert_eq!(a.sample_rate, 44100);
        assert_eq!(a.channels, 2);
    }

    #[test]
    fn reads_flv_packets_annexb() {
        let bytes = flv_bytes();
        let size = bytes.len() as u64;
        let mut d = FlvDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("FLV");
        let mut video = 0;
        let mut audio = 0;
        while let Some(p) = d.read() {
            let t = d.tracks().iter().find(|t| t.id == p.track).expect("트랙");
            if t.kind == Kind::Video {
                video += 1;
                assert_eq!(&p.data[..4], &[0, 0, 0, 1], "Annex-B 로 바뀌어야 한다");
            } else {
                audio += 1;
                assert!(p.data.len() >= 2);
            }
        }
        assert_eq!(video, 2);
        assert_eq!(audio, 2);
    }

    #[test]
    fn flv_seek_after_reading() {
        let bytes = flv_bytes();
        let size = bytes.len() as u64;
        let mut d = FlvDemuxer::open(Box::new(Cursor::new(bytes)), size).expect("FLV");
        while d.read().is_some() {}
        assert!(d.seek(30));
        let p = d.read().expect("시크 뒤 패킷");
        assert!(p.pts <= 40);
    }

    #[test]
    fn not_flv() {
        let junk = vec![0u8; 32];
        let size = junk.len() as u64;
        assert!(FlvDemuxer::open(Box::new(Cursor::new(junk)), size).is_none());
    }
}
