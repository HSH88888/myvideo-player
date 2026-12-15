//! 재생 세션 — 영상 쪽(디먹서 → `MediaCodec`)과 소리 쪽(디먹서 → 순수 Rust 디코더 → `AudioTrack`)
//! 을 한 손잡이로 묶는다.
//!
//! 파일 서술자를 **두 번** 열어(각각 자기 읽기 위치) 영상과 소리를 따로 끌어온다 —
//! 한 번에 하나만 읽는 구조라 패킷을 놓치거나 서로 기다리게 하지 않는다.
//!
//! 안드로이드 쪽 `RustVideoEngine` 이 부르는 것이 이 구조의 전부다:
//! `open → info → read_video / read_audio → seek → close`.

use crate::audio::AudioDecoder;
use crate::brain::{self, Facts, PlayPlan};
use crate::codec::Codec;
use crate::demux::{self, Demuxer, Kind, ReadSeek};
use crate::detect::{self, Container};
use std::io::Read;

/// 화면(자바)에 알려 줄 트랙 정보.
pub struct Info {
    pub container: &'static str,
    pub duration: i64,
    pub has_video: bool,
    pub video_mime: String,
    pub video_label: &'static str,
    pub width: u32,
    pub height: u32,
    pub csd: Vec<u8>,
    pub has_audio: bool,
    pub audio_rate: u32,
    pub audio_channels: u32,
    pub audio_label: &'static str,
    /// 영상 코덱을 기기가 열 수 있나 — 아니면 화면 안내([다른 앱으로 열기])로 넘긴다.
    pub video_supported: bool,
}

impl Info {
    fn empty() -> Info {
        Info {
            container: "",
            duration: 0,
            has_video: false,
            video_mime: String::new(),
            video_label: "",
            width: 0,
            height: 0,
            csd: Vec::new(),
            has_audio: false,
            audio_rate: 0,
            audio_channels: 0,
            audio_label: "",
            video_supported: false,
        }
    }
}

struct VideoSide {
    d: Box<dyn Demuxer>,
    track: u32,
}

struct AudioSide {
    d: Box<dyn Demuxer>,
    dec: AudioDecoder,
    track: u32,
    eof: bool,
    /// 마지막으로 낸 패킷의 시각(ms)
    pub pts: i64,
}

pub struct Session {
    pub info: Info,
    /// 두뇌가 판단에 쓴 사실(코덱·컨테이너·크기·길이).
    pub facts: Facts,
    video: Option<VideoSide>,
    audio: Option<AudioSide>,
    /// 시크 뒤 처음 내보낼 영상 패킷(키프레임) — 디코더는 키프레임부터 받아야 한다.
    pending_video: Option<(Vec<u8>, i64, bool)>,
}

impl Session {
    /// 영상·소리 각각의 파일 통로를 받아 연다(같은 파일의 사본이어도 된다).
    pub fn open(
        vf: Option<Box<dyn ReadSeek>>,
        af: Option<Box<dyn ReadSeek>>,
        size: u64,
        container: Container,
        name: &str,
    ) -> Option<Session> {
        if !container.demuxable() {
            return None;
        }
        let mut info = Info::empty();
        info.container = container.name();
        let mut facts = Facts::new(&crate::video::ext_of(name));
        facts.container = container;
        facts.size = size;
        let mut video_codec: Option<Codec> = None;
        let mut audio_codec: Option<Codec> = None;

        // ── 영상
        let mut video: Option<VideoSide> = None;
        if let Some(f) = vf {
            if let Some(mut d) = demux::open(f, size, container) {
                info.duration = d.duration();
                if let Some((idx, t)) = d
                    .tracks()
                    .iter()
                    .enumerate()
                    .find(|(_, t)| t.kind == Kind::Video && t.codec.hw_video())
                {
                    info.has_video = true;
                    info.video_mime = t.codec.mime().to_string();
                    info.video_label = t.codec.label();
                    info.width = t.width;
                    info.height = t.height;
                    info.csd = t.csd.clone();
                    info.video_supported = true;
                    video_codec = Some(t.codec);
                    let id = d.tracks().get(idx).map(|t| t.id).unwrap_or(0);
                    video = Some(VideoSide { d, track: id });
                } else if let Some(t) = d.tracks().iter().find(|t| t.kind == Kind::Video) {
                    // 영상은 있는데 기기가 못 여는 코덱
                    video_codec = Some(t.codec);
                    info.has_video = true;
                    info.video_label = t.codec.label();
                    info.width = t.width;
                    info.height = t.height;
                    info.video_mime = t.codec.mime().to_string();
                    info.video_supported = false;
                }
            }
        }

        // ── 영상 설정값(CSD)과 화면 크기 채우기
        //
        // AVI·MPEG-TS 는 설정값을 따로 적지 않는다(SPS/PPS 가 스트림 안에 있다). FLV 는 설정값은
        // 있지만 크기를 안 적는다. 그럴 때는 앞쪽 패킷을 조금 읽어 CSD·SPS 를 얻고 되감는다 —
        // `MediaCodec` 은 열 때 CSD 를 요구하고, 화면 비율은 우리가 미리 알아야 한다.
        if let Some(v) = video.as_mut() {
            let hevc = info.video_mime == "video/hevc";
            let mut need_csd = info.csd.is_empty() && (info.video_mime == "video/avc" || hevc);
            let mut need_size = info.width == 0 || info.height == 0;
            if need_csd || need_size {
                let mut read = 0u32;
                while read < 96 {
                    read += 1;
                    let p = match v.d.read() {
                        Some(p) => p,
                        None => break,
                    };
                    if p.track != v.track {
                        continue;
                    }
                    if need_csd {
                        let csd = crate::codec::annexb_params(&p.data, hevc);
                        if !csd.is_empty() {
                            info.csd = csd;
                            need_csd = false;
                        }
                    }
                    if !need_csd && !need_size {
                        break;
                    }
                }
                v.d.seek(0);
                if need_size && !info.csd.is_empty() {
                    if let Some((w, h)) = crate::codec::sps_size(&info.csd) {
                        info.width = w;
                        info.height = h;
                    }
                }
            }
            if info.duration == 0 {
                info.duration = v.d.duration();
            }
        }

        // ── 소리
        let mut audio: Option<AudioSide> = None;
        if let Some(f) = af {
            if let Some(mut d) = demux::open(f, size, container) {
                if info.duration == 0 {
                    info.duration = d.duration();
                }
                let sel = d
                    .tracks()
                    .iter()
                    .enumerate()
                    .find(|(_, t)| t.kind == Kind::Audio && t.codec.is_audio())
                    .map(|(i, t)| (i, t.clone()));
                if let Some((idx, mut t)) = sel {
                    audio_codec = Some(t.codec);
                    // 컨테이너가 비워 둔 오디오 기본값을 채운다(ASC·STREAMINFO·WAVEFORMATEX)
                    let needs_extra = matches!(t.codec, Codec::Vorbis | Codec::Flac | Codec::Alac)
                        && t.extra.is_empty();
                    if t.sample_rate == 0 || t.channels == 0 || needs_extra {
                        // 앞쪽 패킷을 조금 읽어 컨테이너가 채우게 하고, 채워진 트랙을 다시 받는다
                        let mut n = 0u32;
                        while n < 24 {
                            n += 1;
                            if d.read().is_none() {
                                break;
                            }
                        }
                        if let Some(tt) = d.tracks().get(idx) {
                            t = tt.clone();
                        }
                        d.seek(0);
                    }
                    let id = t.id;
                    prepare_audio(&mut t);
                    if let Some(dec) = AudioDecoder::new(&t) {
                        info.has_audio = true;
                        info.audio_rate = dec.sample_rate;
                        info.audio_channels = dec.channels;
                        info.audio_label = t.codec.label();
                        audio = Some(AudioSide {
                            d,
                            dec,
                            track: id,
                            eof: false,
                            pts: 0,
                        });
                    } else {
                        info.audio_label = t.codec.label();
                    }
                    let _ = idx;
                }
            }
        }

        if video.is_none() && audio.is_none() && !info.has_video {
            return None;
        }
        facts.video = video_codec;
        facts.audio = audio_codec;
        facts.duration_ms = info.duration;
        facts.width = info.width;
        facts.height = info.height;
        if facts.audio.is_none() {
            facts.audio = None;
        }
        Some(Session { info, facts, video, audio, pending_video: None })
    }

    /// 다음 영상 패킷 — (pts ms, 키프레임). 끝이면 None.
    pub fn read_video(&mut self, out: &mut Vec<u8>) -> Option<(i64, bool)> {
        if let Some((data, pts, key)) = self.pending_video.take() {
            out.clear();
            out.extend_from_slice(&data);
            return Some((pts, key));
        }
        let side = self.video.as_mut()?;
        let mut guard = 0u32;
        loop {
            guard += 1;
            if guard > 100_000 {
                return None;
            }
            let p = match side.d.read() {
                Some(p) => p,
                None => return None,
            };
            if p.track != side.track {
                continue;
            }
            out.clear();
            out.extend_from_slice(&p.data);
            return Some((p.pts, p.key));
        }
    }

    /// 소리 PCM 을 `out` 에 덧붙인다.
    ///
    /// `None` = 소리가 끝났다(더 없음), `Some(0)` = 아직 없다(잠깐 뒤 다시 부른다 — 시크 직후처럼
    /// 첫 패킷이 반쪽이라 풀리지 않는 경우), `Some(n)` = n 바이트를 덧붙였다.
    pub fn read_audio(&mut self, out: &mut Vec<u8>, max: usize) -> Option<usize> {
        let side = match self.audio.as_mut() {
            Some(a) => a,
            None => return None,
        };
        if max == 0 {
            return Some(0);
        }
        let mut guard = 0u32;
        while side.dec.pending() * 2 < max && guard < 4000 {
            guard += 1;
            if side.eof {
                break;
            }
            let p = match side.d.read() {
                Some(p) => p,
                None => {
                    side.eof = true;
                    break;
                }
            };
            if p.track != side.track {
                continue;
            }
            side.pts = p.pts;
            side.dec.push(&p.data, p.pts);
        }
        let n = side.dec.take_bytes(max, out);
        if n > 0 {
            return Some(n);
        }
        if side.eof {
            return None;
        }
        Some(0)
    }

    /// 지금 소리 쪽이 내보낸 시각(ms).
    pub fn audio_pts(&self) -> i64 {
        self.audio.as_ref().map(|a| a.pts).unwrap_or(0)
    }

    pub fn seek(&mut self, ms: i64) -> bool {
        self.pending_video = None;
        let mut ok = false;
        // 영상은 목표보다 조금 **앞에서** 시작한다 — 그래야 목표 이하의 키프레임에서 출발할 수 있고,
        // 목표보다 뒤처진 프레임은 화면 쪽(`skipUntil`)이 그리지 않고 넘긴다.
        let back = if ms > 2000 { ms - 2000 } else { 0 };
        if let Some(v) = self.video.as_mut() {
            if v.d.seek(back) {
                ok = true;
            }
        }
        if let Some(a) = self.audio.as_mut() {
            if a.d.seek(ms) {
                ok = true;
            }
            a.dec.clear();
            a.eof = false;
            a.pts = ms.max(0);
        }
        // 영상은 **키프레임**부터 — 아니면 디코더가 첫 프레임을 못 그린다(깨지거나 멈춘다).
        // 키프레임이 아주 드문 파일(전체에 하나)이면 처음으로 되돌아가 그 키프레임부터 보여 준다.
        let mut first: Option<(Vec<u8>, i64, bool)> = None;
        if let Some(v) = self.video.as_mut() {
            let mut guard = 0u32;
            while guard < 600 {
                guard += 1;
                let p = match v.d.read() {
                    Some(p) => p,
                    None => break,
                };
                if p.track != v.track {
                    continue;
                }
                if p.key {
                    first = Some((p.data, p.pts, true));
                    break;
                }
            }
            if first.is_none() {
                v.d.seek(0);
                let mut g2 = 0u32;
                while g2 < 600 {
                    g2 += 1;
                    let p = match v.d.read() {
                        Some(p) => p,
                        None => break,
                    };
                    if p.track != v.track {
                        continue;
                    }
                    first = Some((p.data, p.pts, p.key));
                    break;
                }
            }
        }
        self.pending_video = first;
        ok
    }

    /// 두뇌의 재생 계획 — `media_error` 는 기기 MediaPlayer 가 이미 실패했는지.
    pub fn plan(&self, media_error: bool) -> PlayPlan {
        let mut f = self.facts.clone();
        f.media_error = media_error;
        if self.video.is_none() && self.audio.is_none() {
            f.demux_error = true;
        }
        brain::plan(&f)
    }

    /// 코덱이 모자란가 — 모자라면 그 진단.
    pub fn gap(&self) -> Option<brain::Gap> {
        let mut f = self.facts.clone();
        brain::diagnose(&f).or_else(|| {
            f.demux_error = true;
            brain::diagnose(&f)
        })
    }

    /// 영상 코덱 이름과 소리 코덱 이름 — 상태줄·시험용.
    pub fn labels(&self) -> (String, String) {
        (
            self.info.video_label.to_string(),
            self.info.audio_label.to_string(),
        )
    }
}

/// 컨테이너가 채워 주지 않은 오디오 정보를 설정값에서 뽑아 채운다.
pub fn prepare_audio(t: &mut crate::demux::Track) {
    match t.codec {
        Codec::Aac => {
            if t.extra.len() >= 2 && t.sample_rate == 0 {
                crate::demux::flv::fill_aac_params(t, &t.extra.clone());
            }
            if t.channels == 0 {
                t.channels = 2;
            }
            if t.sample_rate == 0 {
                t.sample_rate = 44100;
            }
        }
        Codec::Flac => {
            // STREAMINFO 34바이트 또는 "fLaC" + 블록 머리
            let info = flac_streaminfo(&t.extra);
            if let Some(v) = info {
                if t.sample_rate == 0 {
                    t.sample_rate = (((v[10] as u32) << 12)
                        | ((v[11] as u32) << 4)
                        | ((v[12] as u32) >> 4))
                        & 0xFFFFF;
                }
                if t.channels == 0 {
                    t.channels = (((v[12] & 0x0E) >> 1) + 1) as u32;
                }
                if t.extra.len() != 34 {
                    t.extra = v.to_vec();
                }
            }
        }
        Codec::Vorbis => {
            // MKV 는 설정값을 Xiph 방식(패킷 길이 목록 + 패킷들)으로 적는다 — 디코더는
            // ident + setup 두 패킷만 이어 붙인 것을 원한다.
            if !t.extra.is_empty() && t.extra[0] != 0x01 {
                if let Some(v) = mkv_vorbis_extra(&t.extra) {
                    t.extra = v;
                }
            }
            if t.sample_rate == 0 {
                // ident 머리 — `\x01vorbis` 뒤 채널(1) 샘플레이트(4 LE)
                if t.extra.len() >= 16 && &t.extra[..7] == b"\x01vorbis" {
                    t.sample_rate = u32::from_le_bytes([
                        t.extra[12], t.extra[13], t.extra[14], t.extra[15],
                    ]);
                    t.channels = t.extra[11] as u32;
                }
            }
            if t.channels == 0 {
                t.channels = 2;
            }
            if t.sample_rate == 0 {
                t.sample_rate = 44100;
            }
        }
        Codec::Mp3 | Codec::Mp2 => {
            if t.sample_rate == 0 {
                t.sample_rate = 44100;
            }
            if t.channels == 0 {
                t.channels = 2;
            }
        }
        _ => {
            if t.channels == 0 {
                t.channels = 2;
            }
            if t.sample_rate == 0 {
                t.sample_rate = 44100;
            }
        }
    }
}

/// Matroska 의 `A_VORBIS` CodecPrivate(Xiph lacing) → ident + setup.
fn mkv_vorbis_extra(private: &[u8]) -> Option<Vec<u8>> {
    if private.is_empty() || private[0] > 2 {
        return None;
    }
    let count = private[0] as usize + 1;
    let mut p = 1usize;
    let mut sizes: Vec<usize> = Vec::with_capacity(count);
    for i in 0..count {
        if i + 1 == count {
            sizes.push(0);
            break;
        }
        let mut s = 0usize;
        loop {
            let b = *private.get(p)?;
            p += 1;
            s += b as usize;
            if b != 255 {
                break;
            }
        }
        sizes.push(s);
    }
    let mut pos = p;
    let mut packets: Vec<&[u8]> = Vec::with_capacity(count);
    for (i, s) in sizes.iter().enumerate() {
        if i + 1 == count {
            packets.push(private.get(pos..)?);
            break;
        }
        packets.push(private.get(pos..pos + s)?);
        pos += s;
    }
    if packets.len() < 3 || packets[0].len() < 7 || &packets[0][..7] != b"\x01vorbis" {
        return None;
    }
    let mut out = Vec::with_capacity(packets[0].len() + packets[2].len());
    out.extend_from_slice(packets[0]);
    out.extend_from_slice(packets[2]);
    Some(out)
}

/// FLAC `STREAMINFO`(34바이트) 만 골라낸다 — 앞에 `fLaC`·블록 머리가 붙어 있어도.
fn flac_streaminfo(extra: &[u8]) -> Option<&[u8]> {
    if extra.len() >= 34 && &extra[..4] == b"fLaC" {
        if extra.len() >= 42 {
            return Some(&extra[8..42]);
        }
    }
    if extra.len() >= 4 {
        let last = extra[0];
        let btype = extra[1] & 0x7F;
        if last & 0x80 != 0 && btype == 0 && extra.len() >= 4 + 34 {
            return Some(&extra[4..4 + 34]);
        }
    }
    if extra.len() == 34 {
        return Some(extra);
    }
    None
}

/// 머리 몇 KB 로 컨테이너를 판별한다 — `RustVideoEngine` 이 파일을 열기 전에 부른다.
pub fn detect_container(f: &mut dyn Read, head: &mut [u8]) -> Container {
    let n = f.read(head).unwrap_or(0);
    detect::magic(&head[..n])
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    /// 아주 작은 MKV — 영상(VP8 가짜) 하나, 소리(PCM 16비트 8kHz 모노) 하나.
    pub fn tiny_mkv() -> Vec<u8> {
        fn elem(id: &[u8], payload: &[u8]) -> Vec<u8> {
            let mut v = Vec::new();
            v.extend_from_slice(id);
            // 크기 vint (1바이트로 충분한 크기만 쓴다)
            let n = payload.len();
            assert!(n < 127);
            v.push(0x80 | n as u8);
            v.extend_from_slice(payload);
            v
        }
        fn elem2(id: &[u8], payload: &[u8]) -> Vec<u8> {
            // 2바이트 크기 vint
            let mut v = Vec::new();
            v.extend_from_slice(id);
            let n = payload.len();
            assert!(n < 16383);
            v.push(0x40 | ((n >> 8) as u8 & 0x3F));
            v.push((n & 0xFF) as u8);
            v.extend_from_slice(payload);
            v
        }
        let mut info_body = Vec::new();
        info_body.extend_from_slice(&elem(&[0x2A, 0xD7, 0xB1], &1_000_000u32.to_be_bytes()));
        info_body.extend_from_slice(&elem(&[0x44, 0x89], &2000f64.to_be_bytes()));
        let info = elem2(&[0x15, 0x49, 0xA9, 0x66], &info_body);

        let mut vtrack = Vec::new();
        vtrack.extend_from_slice(&elem(&[0xD7], &1u32.to_be_bytes()));
        vtrack.extend_from_slice(&elem(&[0x83], &[1u8]));
        vtrack.extend_from_slice(&elem(&[0x86], b"V_VP8"));
        let mut vvid = Vec::new();
        vvid.extend_from_slice(&elem(&[0xB0], &320u32.to_be_bytes()));
        vvid.extend_from_slice(&elem(&[0xBA], &240u32.to_be_bytes()));
        vtrack.extend_from_slice(&elem(&[0xE0], &vvid));
        let vtrack = elem2(&[0xAE], &vtrack);

        let mut atrack = Vec::new();
        atrack.extend_from_slice(&elem(&[0xD7], &2u32.to_be_bytes()));
        atrack.extend_from_slice(&elem(&[0x83], &[2u8]));
        atrack.extend_from_slice(&elem(&[0x86], b"A_PCM/INT/LIT"));
        let mut aaud = Vec::new();
        aaud.extend_from_slice(&elem(&[0xB5], &8000f64.to_be_bytes()));
        aaud.extend_from_slice(&elem(&[0x9F], &1u32.to_be_bytes()));
        atrack.extend_from_slice(&elem(&[0xE1], &aaud));
        let atrack = elem2(&[0xAE], &atrack);
        let mut tracks_body = Vec::new();
        tracks_body.extend_from_slice(&vtrack);
        tracks_body.extend_from_slice(&atrack);
        let tracks = elem2(&[0x16, 0x54, 0xAE, 0x6B], &tracks_body);

        // 클러스터: 시각 0, 영상 블록(키) + 소리 블록 2개(20ms 씩)
        let mut cluster = Vec::new();
        cluster.extend_from_slice(&elem(&[0xE7], &0u32.to_be_bytes()));
        let mut vb = vec![0x81u8, 0x00, 0x00, 0x80, 1, 2, 3, 4];
        vb[0] = 0x81; // 트랙 1
        cluster.extend_from_slice(&elem2(&[0xA3], &vb));
        for i in 0..2u32 {
            let mut ab = Vec::new();
            ab.push(0x82); // 트랙 2
            ab.extend_from_slice(&(20u16 * i as u16).to_be_bytes());
            ab.push(0x80); // 키
            // PCM 샘플 160개 = 20ms @ 8kHz
            for k in 0..160u32 {
                ab.extend_from_slice(&((k as i16) * 8).to_le_bytes());
            }
            cluster.extend_from_slice(&elem2(&[0xA3], &ab));
        }
        let cluster = elem2(&[0x1F, 0x43, 0xB6, 0x75], &cluster);

        let mut seg = Vec::new();
        seg.extend_from_slice(&info);
        seg.extend_from_slice(&tracks);
        seg.extend_from_slice(&cluster);
        let segment = elem2(&[0x18, 0x53, 0x80, 0x67], &seg);

        let mut out = Vec::new();
        out.extend_from_slice(&elem(&[0x1A, 0x45, 0xDF, 0xA3], &[0u8; 8]));
        out.extend_from_slice(&segment);
        out
    }

    #[test]
    fn opens_mkv_and_reads_both_sides() {
        let bytes = tiny_mkv();
        let size = bytes.len() as u64;
        let mut s = Session::open(
            Some(Box::new(Cursor::new(bytes.clone()))),
            Some(Box::new(Cursor::new(bytes))),
            size,
            Container::Matroska,
            "tiny.mkv",
        )
        .expect("MKV 세션");
        assert_eq!(s.info.container, "MKV");
        assert!(s.info.has_video);
        assert_eq!(s.info.width, 320);
        assert_eq!(s.info.video_mime, "video/x-vnd.on2.vp8");
        assert!(s.info.video_supported);
        assert!(s.info.has_audio);
        assert_eq!(s.info.audio_rate, 8000);

        let mut buf = Vec::new();
        let (pts, key) = s.read_video(&mut buf).expect("영상 패킷");
        assert_eq!(pts, 0);
        assert!(key);
        assert_eq!(buf.len(), 4);

        let mut pcm = Vec::new();
        let n = s.read_audio(&mut pcm, 4096).unwrap_or(0);
        assert!(n > 0, "PCM 이 나와야 한다");
        assert_eq!(n % 2, 0);
    }

    #[test]
    fn unsupported_container_is_none() {
        assert!(Session::open(
            Some(Box::new(Cursor::new(vec![0u8; 16]))),
            None,
            16,
            Container::Asf,
            "x.wmv"
        )
        .is_none());
    }

    #[test]
    fn mkv_vorbis_private() {
        // Xiph lacing: [2][len ident][len comment][ident][comment][setup]
        let ident = b"\x01vorbis\x00\x00\x00\x00\x02\x44\xAC\x00\x00".to_vec();
        let comment = b"\x03vorbis\x00\x00\x00\x00".to_vec();
        let setup = b"\x05vorbis\x11\x22\x33".to_vec();
        let mut private = vec![2u8, ident.len() as u8, comment.len() as u8];
        private.extend_from_slice(&ident);
        private.extend_from_slice(&comment);
        private.extend_from_slice(&setup);
        let extra = mkv_vorbis_extra(&private).expect("변환");
        assert_eq!(extra.len(), ident.len() + setup.len());
        assert_eq!(&extra[..7], b"\x01vorbis");
        assert_eq!(&extra[extra.len() - 3..], &setup[setup.len() - 3..]);
        // 이미 ident 부터 시작하는 값은 건드리지 않는다
        assert!(mkv_vorbis_extra(&ident).is_none());

        let mut t = crate::demux::Track::new(2, Kind::Audio, Codec::Vorbis);
        t.extra = private;
        t.sample_rate = 44100;
        t.channels = 2;
        prepare_audio(&mut t);
        assert_eq!(t.extra.len(), ident.len() + setup.len());
    }

    #[test]
    fn flac_streaminfo_forms() {
        let info = {
            let mut v = vec![0u8; 34];
            // 샘플레이트 44100, 채널 2
            let rate = 44100u32;
            let ch = 1u32; // 채널 수 - 1
            let bits = 15u32;
            v[10] = (rate >> 12) as u8;
            v[11] = (rate >> 4) as u8;
            v[12] = (((rate & 0xF) as u8) << 4) | ((ch as u8) << 1) | ((bits >> 4) as u8 & 0x01);
            v[13] = ((bits & 0xF) as u8) << 4;
            v
        };
        let mut with_magic = b"fLaC".to_vec();
        with_magic.extend_from_slice(&[0x80, 0x00, 0x00, 34]);
        with_magic.extend_from_slice(&info);
        assert_eq!(flac_streaminfo(&with_magic).unwrap().len(), 34);
        assert_eq!(flac_streaminfo(&info).unwrap().len(), 34);

        let mut t = crate::demux::Track::new(1, Kind::Audio, Codec::Flac);
        t.extra = with_magic;
        prepare_audio(&mut t);
        assert_eq!(t.sample_rate, 44100);
        assert_eq!(t.channels, 2);
        assert_eq!(t.extra.len(), 34);
    }
}

