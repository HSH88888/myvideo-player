//! 순수 Rust 디먹서 — 컨테이너에서 영상/오디오 패킷을 꺼낸다.
//!
//! | 형식 | 파일 | 방식 |
//! |---|---|---|
//! | MP4·MOV·3GP·M4V | [`isobmff`] | 상자(`moov`)의 샘플 표를 읽어 **임의 위치**에서 꺼낸다 |
//! | MKV·WebM | [`matroska`] | EBML 클러스터를 차례로 읽는다(Cues 로 시크) |
//! | AVI | [`avi`] | RIFF·`movi` 청크 목록을 만들어 차례로 읽는다(`idx1` 우선) |
//! | FLV·F4V | [`flv`] | 태그를 차례로 읽는다 |
//! | MPEG-TS·M2TS | [`mpegts`] | 188/192바이트 패킷 → PES → 패킷 |
//! | OGG·OGV | [`ogg`] | 페이지를 모아 패킷을 만든다 |
//!
//! 모든 디먹서는 `Read + Seek` 하나(파일 서술자)로 동작한다 — 순수 Rust(`std`)만 쓴다.

pub mod avi;
pub mod flv;
pub mod isobmff;
pub mod matroska;
pub mod mpegts;
pub mod ogg;

use std::io::{Read, Seek, SeekFrom};

use crate::codec::Codec;
use crate::detect::Container;

/// 파일 하나를 읽는 통로 — `Read + Seek` 이면 무엇이든(호스트 시험은 메모리, 기기는 파일 서술자).
///
/// `Send` 는 세션을 다른 스레드(재생 스레드)에 두기 위해서다 — 파일·메모리 모두 해당된다.
pub trait ReadSeek: Read + Seek + Send {}
impl<T: Read + Seek + Send> ReadSeek for T {}

const BUF: usize = 128 * 1024;

/// 버퍼를 두른 읽기 통로 — 앞뒤로 오가며 작은 값을 자주 읽어도 시스템 호출이 적다.
pub struct Src {
    f: Box<dyn ReadSeek>,
    size: u64,
    pos: u64,
    buf: Vec<u8>,
    bstart: u64,
    blen: usize,
}

impl Src {
    pub fn new(f: Box<dyn ReadSeek>, size: u64) -> Src {
        Src { f, size, pos: 0, buf: vec![0u8; BUF], bstart: 0, blen: 0 }
    }

    pub fn size(&self) -> u64 {
        self.size
    }

    pub fn pos(&self) -> u64 {
        self.pos
    }

    pub fn at_end(&self) -> bool {
        self.pos >= self.size
    }

    /// 위치를 옮긴다(버퍼가 덮으면 그대로 둔다).
    pub fn seek(&mut self, p: u64) {
        self.pos = p;
    }

    pub fn skip(&mut self, n: u64) {
        let p = self.pos.saturating_add(n);
        self.pos = if p > self.size { self.size } else { p };
    }

    /// 지금 위치부터 `out` 을 꽉 채운다 — 파일이 모자라면 false.
    pub fn read_exact(&mut self, out: &mut [u8]) -> bool {
        let mut o = 0usize;
        while o < out.len() {
            if !self.fill() {
                return false;
            }
            let off = (self.pos - self.bstart) as usize;
            if off > self.blen {
                return false;
            }
            let avail = self.blen - off;
            if avail == 0 {
                self.bstart = self.bstart.saturating_add(self.blen as u64);
                self.blen = 0;
                continue;
            }
            let n = core::cmp::min(avail, out.len() - o);
            out[o..o + n].copy_from_slice(&self.buf[off..off + n]);
            self.pos += n as u64;
            o += n;
        }
        true
    }

    /// 다른 위치에서 읽는다 — 읽은 뒤 위치는 그 끝에 있다.
    pub fn read_at(&mut self, p: u64, out: &mut [u8]) -> bool {
        self.seek(p);
        self.read_exact(out)
    }

    /// 다른 위치에서 `n` 바이트를 새 벡터로. 모자라면 None.
    pub fn bytes_at(&mut self, p: u64, n: usize) -> Option<Vec<u8>> {
        self.seek(p);
        self.bytes(n)
    }

    /// `n` 바이트를 새 벡터로. 모자라면 None.
    pub fn bytes(&mut self, n: usize) -> Option<Vec<u8>> {
        let mut v = vec![0u8; n];
        if n == 0 {
            return Some(v);
        }
        if self.read_exact(&mut v) {
            Some(v)
        } else {
            None
        }
    }

    pub fn u8(&mut self) -> Option<u8> {
        let mut b = [0u8; 1];
        if self.read_exact(&mut b) {
            Some(b[0])
        } else {
            None
        }
    }

    pub fn u16be(&mut self) -> Option<u16> {
        let mut b = [0u8; 2];
        if self.read_exact(&mut b) {
            Some(u16::from_be_bytes(b))
        } else {
            None
        }
    }

    pub fn u24be(&mut self) -> Option<u32> {
        let mut b = [0u8; 3];
        if self.read_exact(&mut b) {
            Some(((b[0] as u32) << 16) | ((b[1] as u32) << 8) | b[2] as u32)
        } else {
            None
        }
    }

    pub fn u32be(&mut self) -> Option<u32> {
        let mut b = [0u8; 4];
        if self.read_exact(&mut b) {
            Some(u32::from_be_bytes(b))
        } else {
            None
        }
    }

    pub fn u64be(&mut self) -> Option<u64> {
        let mut b = [0u8; 8];
        if self.read_exact(&mut b) {
            Some(u64::from_be_bytes(b))
        } else {
            None
        }
    }

    pub fn u16le(&mut self) -> Option<u16> {
        let mut b = [0u8; 2];
        if self.read_exact(&mut b) {
            Some(u16::from_le_bytes(b))
        } else {
            None
        }
    }

    pub fn u32le(&mut self) -> Option<u32> {
        let mut b = [0u8; 4];
        if self.read_exact(&mut b) {
            Some(u32::from_le_bytes(b))
        } else {
            None
        }
    }

    fn fill(&mut self) -> bool {
        if self.pos >= self.bstart {
            let off = self.pos - self.bstart;
            if off < self.blen as u64 {
                return true;
            }
        }
        if self.pos >= self.size {
            return false;
        }
        let want = core::cmp::min(BUF as u64, self.size - self.pos) as usize;
        if want == 0 {
            return false;
        }
        if self.f.seek(SeekFrom::Start(self.pos)).is_err() {
            return false;
        }
        let mut got = 0usize;
        while got < want {
            match self.f.read(&mut self.buf[got..want]) {
                Ok(0) => break,
                Ok(n) => got += n,
                Err(_) => break,
            }
        }
        if got == 0 {
            return false;
        }
        self.bstart = self.pos;
        self.blen = got;
        true
    }
}

// ────────────────────────────────────── 트랙·패킷

/// 스트림 종류.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Video,
    Audio,
    Other,
}

/// 컨테이너가 알려 주는 스트림 하나.
#[derive(Clone, Debug)]
pub struct Track {
    /// 컨테이너 안의 스트림 번호 — 패킷이 이 값으로 어느 트랙인지 알린다.
    pub id: u32,
    pub kind: Kind,
    pub codec: Codec,
    pub width: u32,
    pub height: u32,
    pub sample_rate: u32,
    pub channels: u32,
    /// 디코더 설정값(원래 컨테이너 형식 — avcC·hvcC·ASC·STREAMINFO …).
    pub extra: Vec<u8>,
    /// 안드로이드 `MediaCodec` 에 넘길 CSD(영상: Annex-B SPS/PPS). 없으면 빈 벡터.
    pub csd: Vec<u8>,
    /// AVCC 길이 앞머리 크기(영상, 보통 4). 0 이면 해당 없음.
    pub nal_len: usize,
    /// 샘플이 이미 Annex-B 인가(AVI·TS 처럼 설정값 없이 스트림 안에 SPS/PPS 가 있는 경우).
    pub annexb: bool,
    /// 오디오 평균 비트레이트(bps). 모르면 0.
    pub bitrate: u32,
}

impl Track {
    pub fn new(id: u32, kind: Kind, codec: Codec) -> Track {
        Track {
            id,
            kind,
            codec,
            width: 0,
            height: 0,
            sample_rate: 0,
            channels: 0,
            extra: Vec::new(),
            csd: Vec::new(),
            nal_len: 0,
            annexb: false,
            bitrate: 0,
        }
    }
}

/// 꺼낸 패킷 하나.
#[derive(Clone, Debug)]
pub struct Packet {
    pub track: u32,
    /// 표시 시각(ms).
    pub pts: i64,
    pub key: bool,
    pub data: Vec<u8>,
}

/// 디먹서 공통 — 파일 하나를 열어 패킷을 차례로(또는 시크해 가며) 준다.
pub trait Demuxer: Send {
    fn container(&self) -> Container;
    fn tracks(&self) -> &[Track];
    /// 전체 길이(ms). 모르면 0.
    fn duration(&self) -> i64;
    /// 다음 패킷. 끝이면 None.
    fn read(&mut self) -> Option<Packet>;
    /// `ms` 이하의 가장 가까운 키프레임으로 옮긴다.
    fn seek(&mut self, ms: i64) -> bool;
}

/// 컨테이너에 맞는 디먹서를 연다.
pub fn open(src: Box<dyn ReadSeek>, size: u64, container: Container) -> Option<Box<dyn Demuxer>> {
    match container {
        Container::Mp4 => isobmff::Mp4Demuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>),
        Container::Matroska => {
            matroska::MkvDemuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>)
        }
        Container::Avi => avi::AviDemuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>),
        Container::Flv => flv::FlvDemuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>),
        Container::MpegTs => {
            mpegts::TsDemuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>)
        }
        Container::Ogg => ogg::OggDemuxer::open(src, size).map(|d| Box::new(d) as Box<dyn Demuxer>),
        _ => None,
    }
}

// ────────────────────────────────────── 작은 도우미 (panic 없이 읽기)

pub(crate) fn be16(b: &[u8], p: usize) -> Option<u32> {
    if p + 2 > b.len() {
        return None;
    }
    Some(u16::from_be_bytes([b[p], b[p + 1]]) as u32)
}

pub(crate) fn be24(b: &[u8], p: usize) -> Option<u32> {
    if p + 3 > b.len() {
        return None;
    }
    Some(((b[p] as u32) << 16) | ((b[p + 1] as u32) << 8) | b[p + 2] as u32)
}

pub(crate) fn be32(b: &[u8], p: usize) -> Option<u32> {
    if p + 4 > b.len() {
        return None;
    }
    Some(u32::from_be_bytes([b[p], b[p + 1], b[p + 2], b[p + 3]]))
}

pub(crate) fn be64(b: &[u8], p: usize) -> Option<u64> {
    if p + 8 > b.len() {
        return None;
    }
    let mut v = [0u8; 8];
    v.copy_from_slice(&b[p..p + 8]);
    Some(u64::from_be_bytes(v))
}

pub(crate) fn le16(b: &[u8], p: usize) -> Option<u32> {
    if p + 2 > b.len() {
        return None;
    }
    Some(u16::from_le_bytes([b[p], b[p + 1]]) as u32)
}

pub(crate) fn le32(b: &[u8], p: usize) -> Option<u32> {
    if p + 4 > b.len() {
        return None;
    }
    Some(u32::from_le_bytes([b[p], b[p + 1], b[p + 2], b[p + 3]]))
}

pub(crate) fn le64(b: &[u8], p: usize) -> Option<u64> {
    if p + 8 > b.len() {
        return None;
    }
    let mut v = [0u8; 8];
    v.copy_from_slice(&b[p..p + 8]);
    Some(u64::from_le_bytes(v))
}

/// 시각(단위 눈금) → 밀리초. 0 나눗셈·넘침 없이.
pub(crate) fn to_ms(t: i64, timescale: u32) -> i64 {
    if timescale == 0 {
        return 0;
    }
    let v = (t as i128) * 1000i128 / (timescale as i128);
    if v > i64::MAX as i128 {
        i64::MAX
    } else if v < i64::MIN as i128 {
        i64::MIN
    } else {
        v as i64
    }
}
