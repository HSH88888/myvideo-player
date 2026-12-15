//! 코덱 이름 → 안드로이드 `MediaCodec` MIME · 설정값(CSD) · 샘플 변환.
//!
//! 컨테이너마다 코덱을 적는 방법이 다르다(MP4 는 상자 이름 `avc1`, MKV 는 `V_MPEG4/ISO/AVC`,
//! AVI 는 FourCC `H264`, TS 는 stream_type `0x1B`, FLV 는 codec id `7`). 여기서 그것을 하나의
//! [`Codec`] 으로 모으고, 화면 쪽(MediaCodec)이 알아듣는 MIME 과 CSD 로 바꾼다.
//!
//! **영상 디코딩은 안드로이드 `MediaCodec`(하드웨어)** 이 맡는다 — 그래서 여기서는 디코딩 대신
//!  · 코덱 이름 → MIME
//!  · 코덱 설정(avcC·hvcC) → Annex-B(SPS/PPS 앞에 `00 00 00 01`) CSD
//!  · AVCC(길이 앞머리) 샘플 → Annex-B 샘플
//! 만 한다. 오디오는 [`crate::audio`] 가 순수 Rust(symphonia)로 직접 푼다.

/// 앱이 아는 코덱.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Codec {
    // ── 영상
    Avc,
    Hevc,
    Vp8,
    Vp9,
    Av1,
    Mpeg4,
    Mjpeg,
    Mpeg2,
    Wmv3,
    Vc1,
    Theora,
    ProRes,
    // ── 오디오
    Aac,
    Mp3,
    Mp2,
    Ac3,
    Eac3,
    Flac,
    Vorbis,
    Opus,
    Alac,
    PcmS16Le,
    PcmS24Le,
    PcmU8,
    PcmF32Le,
    AdpcmMs,
    AdpcmIma,
    // ── 모름
    Unknown,
}

impl Codec {
    /// 영상 코덱인가.
    pub fn is_video(self) -> bool {
        matches!(
            self,
            Codec::Avc
                | Codec::Hevc
                | Codec::Vp8
                | Codec::Vp9
                | Codec::Av1
                | Codec::Mpeg4
                | Codec::Mjpeg
                | Codec::Mpeg2
                | Codec::Wmv3
                | Codec::Vc1
                | Codec::Theora
                | Codec::ProRes
        )
    }

    /// 오디오 코덱인가.
    pub fn is_audio(self) -> bool {
        !self.is_video() && self != Codec::Unknown
    }

    /// 안드로이드 `MediaCodec` MIME — 기기가 열 수 없는 코덱이면 "".
    pub fn mime(self) -> &'static str {
        match self {
            Codec::Avc => "video/avc",
            Codec::Hevc => "video/hevc",
            Codec::Vp8 => "video/x-vnd.on2.vp8",
            Codec::Vp9 => "video/x-vnd.on2.vp9",
            Codec::Av1 => "video/av01",
            Codec::Mpeg4 => "video/mp4v-es",
            Codec::Mjpeg => "video/mjpeg",
            Codec::Mpeg2 => "video/mpeg2",
            Codec::Wmv3 => "video/x-ms-wmv",
            Codec::Vc1 => "video/x-ms-wvc1",
            Codec::Theora => "", // 안드로이드 표준 디코더 없음
            Codec::ProRes => "",
            Codec::Aac => "audio/mp4a-latm",
            Codec::Mp3 => "audio/mpeg",
            Codec::Mp2 => "audio/mpeg-L2",
            Codec::Ac3 => "audio/ac3",
            Codec::Eac3 => "audio/eac3",
            Codec::Flac => "audio/flac",
            Codec::Vorbis => "audio/vorbis",
            Codec::Opus => "audio/opus",
            Codec::Alac => "audio/alac",
            Codec::PcmS16Le | Codec::PcmS24Le | Codec::PcmU8 | Codec::PcmF32Le => "audio/raw",
            Codec::AdpcmMs | Codec::AdpcmIma => "",
            Codec::Unknown => "",
        }
    }

    /// 화면·기록에 쓰는 이름 (`H.264`).
    pub fn label(self) -> &'static str {
        match self {
            Codec::Avc => "H.264",
            Codec::Hevc => "H.265",
            Codec::Vp8 => "VP8",
            Codec::Vp9 => "VP9",
            Codec::Av1 => "AV1",
            Codec::Mpeg4 => "MPEG-4",
            Codec::Mjpeg => "MJPEG",
            Codec::Mpeg2 => "MPEG-2",
            Codec::Wmv3 => "WMV3",
            Codec::Vc1 => "VC-1",
            Codec::Theora => "Theora",
            Codec::ProRes => "ProRes",
            Codec::Aac => "AAC",
            Codec::Mp3 => "MP3",
            Codec::Mp2 => "MP2",
            Codec::Ac3 => "AC-3",
            Codec::Eac3 => "E-AC-3",
            Codec::Flac => "FLAC",
            Codec::Vorbis => "Vorbis",
            Codec::Opus => "Opus",
            Codec::Alac => "ALAC",
            Codec::PcmS16Le => "PCM16",
            Codec::PcmS24Le => "PCM24",
            Codec::PcmU8 => "PCM8",
            Codec::PcmF32Le => "PCMf32",
            Codec::AdpcmMs => "ADPCM",
            Codec::AdpcmIma => "IMA-ADPCM",
            Codec::Unknown => "?",
        }
    }

    /// 이 코덱을 안드로이드 `MediaCodec` 이 열 수 있나(하드웨어 디코딩 대상).
    pub fn hw_video(self) -> bool {
        !self.mime().is_empty() && self.is_video()
    }

    /// 샘플이 AVCC(4바이트/2바이트 길이 앞머리) 형식인가 — 그러면 Annex-B 로 바꿔야 한다.
    pub fn length_prefixed(self) -> bool {
        matches!(self, Codec::Avc | Codec::Hevc)
    }
}

// ────────────────────────────────────── 컨테이너별 이름 → Codec

/// MP4·MOV 의 sample entry 이름(`avc1` …).
pub fn from_mp4_entry(tag: &[u8]) -> Codec {
    match tag {
        b"avc1" | b"avc3" | b"davc" => Codec::Avc,
        b"hvc1" | b"hev1" => Codec::Hevc,
        b"vp08" => Codec::Vp8,
        b"vp09" => Codec::Vp9,
        b"av01" => Codec::Av1,
        b"mp4v" => Codec::Mpeg4,
        b"mjpa" | b"mjpb" | b"jpeg" => Codec::Mjpeg,
        b"apch" | b"apcn" | b"apcs" | b"apco" | b"ap4h" => Codec::ProRes,
        b"mp4a" => Codec::Aac, // esds 를 보고 MP3 로 바뀔 수 있다
        b"ac-3" => Codec::Ac3,
        b"ec-3" => Codec::Eac3,
        b"Opus" => Codec::Opus,
        b"fLaC" => Codec::Flac,
        b"alac" => Codec::Alac,
        b"sowt" | b"twos" | b"lpcm" | b"in24" | b"in32" | b"raw " => Codec::PcmS16Le,
        b"samr" | b"sawb" => Codec::Unknown,
        _ => Codec::Unknown,
    }
}

/// MKV·WebM 의 CodecID 문자열(`V_MPEG4/ISO/AVC` …).
pub fn from_mkv_id(id: &str) -> Codec {
    let id = id.trim();
    if id.is_empty() {
        return Codec::Unknown;
    }
    let up = id.to_ascii_uppercase();
    match up.as_str() {
        "V_MPEG4/ISO/AVC" => Codec::Avc,
        "V_MPEGH/ISO/HEVC" => Codec::Hevc,
        "V_VP8" => Codec::Vp8,
        "V_VP9" => Codec::Vp9,
        "V_AV1" => Codec::Av1,
        "V_MPEG4/ISO/ASP" | "V_MPEG4/ISO/SP" | "V_MPEG4/ISO/AP" => Codec::Mpeg4,
        "V_MJPEG" => Codec::Mjpeg,
        "V_MPEG2" => Codec::Mpeg2,
        "V_MS/VFW/FOURCC" => Codec::Unknown, // 아래 사설(VfW) 이름으로 푼다
        "V_THEORA" => Codec::Theora,
        "V_PRORES" => Codec::ProRes,
        "A_AAC" | "A_AAC/MPEG4/LC" | "A_AAC/MPEG2/LC" => Codec::Aac,
        "A_MPEG/L3" => Codec::Mp3,
        "A_MPEG/L2" => Codec::Mp2,
        "A_AC3" => Codec::Ac3,
        "A_EAC3" => Codec::Eac3,
        "A_FLAC" => Codec::Flac,
        "A_VORBIS" => Codec::Vorbis,
        "A_OPUS" => Codec::Opus,
        "A_ALAC" => Codec::Alac,
        "A_PCM/INT/LIT" => Codec::PcmS16Le,
        "A_PCM/INT/BIG" => Codec::PcmS16Le,
        "A_PCM/FLOAT/IEEE" => Codec::PcmF32Le,
        "A_MS/ACM" => Codec::Unknown,
        _ => {
            if up.starts_with("V_") {
                Codec::Unknown
            } else if up.starts_with("A_") {
                Codec::Unknown
            } else {
                Codec::Unknown
            }
        }
    }
}

/// AVI 의 압축 FourCC(`H264`, `XVID` …).
pub fn from_fourcc(cc: &[u8]) -> Codec {
    if cc.len() < 4 {
        return Codec::Unknown;
    }
    match &cc[..4] {
        b"H264" | b"h264" | b"X264" | b"x264" | b"AVC1" | b"avc1" | b"DAVC" | b"VSSH" => Codec::Avc,
        b"HEVC" | b"H265" | b"hvc1" | b"HEV1" => Codec::Hevc,
        b"XVID" | b"xvid" | b"DIVX" | b"divx" | b"DX50" | b"dx50" | b"FMP4" | b"MP4V" | b"mp4v"
        | b"XVIX" | b"DIV3" => Codec::Mpeg4,
        b"MJPG" | b"mjpg" | b"MJPEG" | b"jpeg" | b"JPEG" => Codec::Mjpeg,
        b"WMV3" | b"WMV2" | b"WMV1" => Codec::Wmv3,
        b"WVC1" | b"wvc1" => Codec::Vc1,
        b"MPG2" | b"mpg2" | b"MPEG" => Codec::Mpeg2,
        b"VP80" | b"VP8 " => Codec::Vp8,
        b"VP90" => Codec::Vp9,
        b"AV01" => Codec::Av1,
        b"HFYU" | b"FFV1" | b"LAGS" | b"RGBA" | b"DIB " => Codec::Unknown,
        _ => Codec::Unknown,
    }
}

/// MPEG-TS 의 stream_type.
pub fn from_ts_stream_type(t: u8) -> Codec {
    match t {
        0x01 | 0x02 => Codec::Mpeg2,
        0x10 => Codec::Mpeg4,
        0x1B => Codec::Avc,
        0x24 | 0x25 => Codec::Hevc,
        0x03 | 0x04 => Codec::Mp3,
        0x0F | 0x11 => Codec::Aac,
        0x81 => Codec::Ac3,
        0x87 => Codec::Eac3,
        0x06 => Codec::Unknown, // 사설 스트림 — 기술자(descriptor)를 따로 본다
        0x80 => Codec::PcmS16Le,
        _ => Codec::Unknown,
    }
}

/// FLV 의 video codec id.
pub fn from_flv_video(id: u8) -> Codec {
    match id {
        2 => Codec::Unknown, // Sorenson H.263 — 안드로이드 디코더 없음
        3 => Codec::Unknown,
        4 | 5 => Codec::Unknown, // VP6
        6 => Codec::Unknown,
        7 => Codec::Avc,
        12 => Codec::Hevc,
        _ => Codec::Unknown,
    }
}

/// FLV 의 audio codec id (sound format).
pub fn from_flv_audio(id: u8) -> Codec {
    match id {
        0 | 3 => Codec::PcmS16Le,
        2 | 14 => Codec::Mp3,
        10 => Codec::Aac,
        7 => Codec::Unknown, // μ-law
        8 => Codec::Unknown,
        _ => Codec::Unknown,
    }
}

/// MKV `V_MS/VFW/FOURCC` · `A_MS/ACM` 의 CodecPrivate 앞머리(FourCC/WAVEFORMATEX)로 코덱을 푼다.
pub fn from_vfw_private(extra: &[u8]) -> Codec {
    if extra.len() >= 4 {
        let c = from_fourcc(&extra[..4]);
        if c != Codec::Unknown {
            return c;
        }
    }
    if extra.len() >= 2 {
        return from_wave_format(u16::from_le_bytes([extra[0], extra[1]]));
    }
    Codec::Unknown
}

/// WAVE_FORMAT tag → Codec.
pub fn from_wave_format(tag: u16) -> Codec {
    match tag {
        0x0001 => Codec::PcmS16Le,
        0x0003 => Codec::PcmF32Le,
        0x0002 | 0x0011 => Codec::AdpcmMs,
        0x0055 => Codec::Mp3,
        0x0050 => Codec::Mp2,
        0x00FF | 0x1600 | 0x1602 => Codec::Aac,
        0x2000 => Codec::Ac3,
        0x2001 => Codec::Unknown, // DTS
        0xF1AC => Codec::Flac,
        _ => Codec::Unknown,
    }
}

// ────────────────────────────────────── CSD (MediaCodec 설정값)

/// `avcC`(AVCDecoderConfigurationRecord) → Annex-B CSD(SPS·PPS 앞에 `00 00 00 01`).
///
/// MediaCodec 은 `csd-0` 에 SPS, `csd-1` 에 PPS 를 기대하지만, 두 덩이를 이어 붙인
/// 한 덩이(Annex-B)도 그대로 받는다 — 여기서는 한 덩이로 만든다.
pub fn avcc_to_csd(avcc: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    if avcc.len() < 7 {
        return out;
    }
    let mut p = 5usize; // version(1) profile(1) compat(1) level(1) lengthSizeMinusOne(1)
    let num_sps = (avcc[p] & 0x1F) as usize;
    p += 1;
    for _ in 0..num_sps {
        if p + 2 > avcc.len() {
            return out;
        }
        let n = u16::from_be_bytes([avcc[p], avcc[p + 1]]) as usize;
        p += 2;
        if p + n > avcc.len() || n == 0 {
            return out;
        }
        out.extend_from_slice(&[0, 0, 0, 1]);
        out.extend_from_slice(&avcc[p..p + n]);
        p += n;
    }
    if p >= avcc.len() {
        return out;
    }
    let num_pps = avcc[p] as usize;
    p += 1;
    for _ in 0..num_pps {
        if p + 2 > avcc.len() {
            return out;
        }
        let n = u16::from_be_bytes([avcc[p], avcc[p + 1]]) as usize;
        p += 2;
        if p + n > avcc.len() || n == 0 {
            return out;
        }
        out.extend_from_slice(&[0, 0, 0, 1]);
        out.extend_from_slice(&avcc[p..p + n]);
        p += n;
    }
    out
}

/// `avcC` 의 NAL 길이 앞머리 크기(보통 4). 이상하면 4.
pub fn avcc_length_size(avcc: &[u8]) -> usize {
    if avcc.len() < 5 {
        return 4;
    }
    ((avcc[4] & 0x03) + 1) as usize
}

/// `hvcC`(HEVCDecoderConfigurationRecord) → Annex-B CSD(VPS·SPS·PPS).
pub fn hvcc_to_csd(hvcc: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    if hvcc.len() < 23 {
        return out;
    }
    let num_arrays = hvcc[22] as usize;
    let mut p = 23usize;
    for _ in 0..num_arrays {
        if p + 3 > hvcc.len() {
            return out;
        }
        // byte0 = array completeness(1) + reserved(1) + NAL type(6)
        let nal_type = hvcc[p] & 0x3F;
        let n = u16::from_be_bytes([hvcc[p + 1], hvcc[p + 2]]) as usize;
        p += 3;
        for _ in 0..n {
            if p + 2 > hvcc.len() {
                return out;
            }
            let len = u16::from_be_bytes([hvcc[p], hvcc[p + 1]]) as usize;
            p += 2;
            if p + len > hvcc.len() || len == 0 {
                return out;
            }
            if nal_type == 32 || nal_type == 33 || nal_type == 34 {
                out.extend_from_slice(&[0, 0, 0, 1]);
                out.extend_from_slice(&hvcc[p..p + len]);
            }
            p += len;
        }
    }
    out
}

/// 코덱별 CSD — MediaCodec 에 넘길 한 덩이. 필요 없으면 빈 벡터.
pub fn csd(codec: Codec, extra: &[u8]) -> Vec<u8> {
    match codec {
        Codec::Avc => avcc_to_csd(extra),
        Codec::Hevc => hvcc_to_csd(extra),
        _ => Vec::new(),
    }
}

/// 스트림 안의 Annex-B 에서 SPS/PPS 를 뽑아 CSD 로 (AVI·TS 처럼 설정값이 따로 없는 경우).
pub fn annexb_params(data: &[u8], hevc: bool) -> Vec<u8> {
    let mut out = Vec::new();
    let mut i = 0usize;
    let want_sps = if hevc { 33u8 } else { 7u8 };
    let want_pps = if hevc { 34u8 } else { 8u8 };
    let mut have_sps = false;
    let mut have_pps = false;
    while i + 3 < data.len() {
        let sc = if data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1 {
            3
        } else if data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1 {
            4
        } else {
            i += 1;
            continue;
        };
        let start = i;
        let end = find_start(data, i + sc);
        let nal_start = i + sc;
        if nal_start >= data.len() || end <= nal_start {
            break;
        }
        let hdr = if hevc {
            (data[nal_start] >> 1) & 0x3F
        } else {
            data[nal_start] & 0x1F
        };
        if hdr == want_sps || hdr == want_pps {
            if (hdr == want_sps && have_sps) || (hdr == want_pps && have_pps) {
                // 이미 있음
            } else {
                out.extend_from_slice(&data[start..end]);
                if hdr == want_sps {
                    have_sps = true;
                } else {
                    have_pps = true;
                }
            }
        }
        if have_sps && have_pps {
            break;
        }
        i = end;
    }
    out
}

/// `from` 위치부터 다음 시작코드(`00 00 01`)까지. 없으면 끝.
fn find_start(data: &[u8], from: usize) -> usize {
    let mut i = from;
    while i + 2 < data.len() {
        if data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1 {
            // 4바이트 시작코드(`00 00 00 01`)면 그 앞 0 하나까지 앞 샘플에 붙인다
            if i > 0 && data[i - 1] == 0 {
                return i - 1;
            }
            return i;
        }
        i += 1;
    }
    data.len()
}

/// AVCC(길이 앞머리) 샘플 → Annex-B 샘플. 이미 Annex-B 면 그대로 돌려준다.
pub fn to_annexb(data: &[u8], length_size: usize) -> Vec<u8> {
    if data.len() >= 4 && data[0] == 0 && data[1] == 0 && (data[2] == 1 || (data[2] == 0 && data[3] == 1)) {
        return data.to_vec();
    }
    let ls = if length_size == 0 || length_size > 4 { 4 } else { length_size };
    let mut out = Vec::with_capacity(data.len() + 16);
    let mut p = 0usize;
    while p + ls <= data.len() {
        let mut n = 0usize;
        for k in 0..ls {
            n = (n << 8) | data[p + k] as usize;
        }
        p += ls;
        if n == 0 || p + n > data.len() {
            break;
        }
        out.extend_from_slice(&[0, 0, 0, 1]);
        out.extend_from_slice(&data[p..p + n]);
        p += n;
    }
    if out.is_empty() {
        // 앞머리가 이상하면 손대지 않고 넘긴다 — 디코더가 알아서 하거나 오류를 낸다
        return data.to_vec();
    }
    out
}

// ────────────────────────────────────── SPS 에서 화면 크기 (FLV·TS 는 크기를 안 알려 준다)

/// Annex-B CSD 안의 SPS 로 (폭, 높이) 를 계산한다 — H.264 만. 모르면 None.
///
/// FLV·MPEG-TS 처럼 크기를 따로 적지 않는 컨테이너에서 쓴다(디코더는 SPS 를 보고 그리지만,
/// 화면 배치·비율은 우리가 먼저 알아야 한다).
pub fn sps_size(csd: &[u8]) -> Option<(u32, u32)> {
    let mut i = 0usize;
    while i + 4 < csd.len() {
        let sc = if csd[i] == 0 && csd[i + 1] == 0 && csd[i + 2] == 1 {
            3
        } else if csd[i] == 0 && csd[i + 1] == 0 && csd[i + 2] == 0 && csd[i + 3] == 1 {
            4
        } else {
            i += 1;
            continue;
        };
        let start = i + sc;
        let end = find_start(csd, start);
        if start >= csd.len() {
            return None;
        }
        if csd[start] & 0x1F == 7 {
            return parse_sps(&csd[start..end]);
        }
        i = end;
    }
    None
}

fn parse_sps(nal: &[u8]) -> Option<(u32, u32)> {
    // RBSP — 이모지 방지 바이트(00 00 03)를 뺀다
    let mut rbsp: Vec<u8> = Vec::with_capacity(nal.len());
    let mut zeros = 0;
    for &b in nal.iter().skip(1) {
        if zeros >= 2 && b == 3 {
            zeros = 0;
            continue;
        }
        rbsp.push(b);
        if b == 0 {
            zeros += 1;
        } else {
            zeros = 0;
        }
    }
    struct Bits<'a> {
        d: &'a [u8],
        p: usize,
    }
    impl<'a> Bits<'a> {
        fn bit(&mut self) -> Option<u32> {
            let byte = self.d.get(self.p / 8)?;
            let v = (*byte >> (7 - (self.p % 8))) & 1;
            self.p += 1;
            Some(v as u32)
        }
        fn bits(&mut self, n: u32) -> Option<u32> {
            let mut v = 0u32;
            for _ in 0..n {
                v = (v << 1) | self.bit()?;
            }
            Some(v)
        }
        fn ue(&mut self) -> Option<u32> {
            let mut zeros = 0u32;
            while self.bit()? == 0 {
                zeros += 1;
                if zeros > 31 {
                    return None;
                }
            }
            let rest = if zeros == 0 { 0 } else { self.bits(zeros)? };
            Some(((1u32 << zeros) - 1) + rest)
        }
        fn se(&mut self) -> Option<i32> {
            let v = self.ue()? as i64;
            let n = if v % 2 == 1 { (v + 1) / 2 } else { -(v / 2) };
            Some(n as i32)
        }
    }
    let mut b = Bits { d: &rbsp, p: 0 };
    let profile = b.bits(8)?;
    let _ = b.bits(8)?; // constraint flags
    let _ = b.bits(8)?; // level
    let _ = b.ue()?; // seq_parameter_set_id
    let mut chroma = 1u32;
    if matches!(profile, 100 | 110 | 122 | 244 | 44 | 83 | 86 | 118 | 128 | 138 | 139 | 134 | 135) {
        chroma = b.ue()?;
        if chroma == 3 {
            let _ = b.bit()?;
        }
        let _ = b.ue()?; // bit_depth_luma_minus8
        let _ = b.ue()?; // bit_depth_chroma_minus8
        let _ = b.bit()?; // qpprime_y_zero_transform_bypass_flag
        if b.bit()? == 1 {
            let n = if chroma == 3 { 12 } else { 8 };
            for i in 0..n {
                if b.bit()? == 1 {
                    // scaling list — 크기만 건너뛴다
                    let size = if i < 6 { 16 } else { 64 };
                    let mut last = 8i32;
                    let mut next = 8i32;
                    for _ in 0..size {
                        if next != 0 {
                            next = (last + b.se()? + 256) % 256;
                        }
                        if next != 0 {
                            last = next;
                        }
                    }
                }
            }
        }
    }
    let _ = b.ue()?; // log2_max_frame_num_minus4
    let poc_type = b.ue()?;
    if poc_type == 0 {
        let _ = b.ue()?;
    } else if poc_type == 1 {
        let _ = b.bit()?;
        let _ = b.se()?;
        let _ = b.se()?;
        let n = b.ue()?;
        if n > 255 {
            return None;
        }
        for _ in 0..n {
            let _ = b.se()?;
        }
    }
    let _ = b.ue()?; // max_num_ref_frames
    let _ = b.bit()?; // gaps_in_frame_num_value_allowed_flag
    let w_mbs = b.ue()? + 1;
    let h_map = b.ue()? + 1;
    let frame_mbs_only = b.bit()?;
    if frame_mbs_only == 0 {
        let _ = b.bit()?;
    }
    let _ = b.bit()?; // direct_8x8_inference_flag
    let (mut cl, mut cr, mut ct, mut cb) = (0u32, 0u32, 0u32, 0u32);
    if b.bit()? == 1 {
        cl = b.ue()?;
        cr = b.ue()?;
        ct = b.ue()?;
        cb = b.ue()?;
    }
    let chroma_array = if chroma == 3 { 0 } else { chroma };
    let (sw, sh) = match chroma_array {
        0 => (1u32, 1u32),
        1 => (2, 2),
        2 => (2, 1),
        _ => (1, 1),
    };
    let width = w_mbs * 16;
    let height = (2 - frame_mbs_only) * h_map * 16;
    let crop_w = (cl + cr) * sw;
    let crop_h = (ct + cb) * sh * (2 - frame_mbs_only);
    if width <= crop_w || height <= crop_h {
        return None;
    }
    Some((width - crop_w, height - crop_h))
}

// ────────────────────────────────────── ADTS (TS 안의 AAC)

/// ADTS 프레임 머리 → (머리 길이, 샘플레이트, 채널 수, 프로파일). 아니면 None.
pub fn parse_adts(data: &[u8]) -> Option<(usize, u32, u32)> {
    if data.len() < 7 || data[0] != 0xFF || (data[1] & 0xF0) != 0xF0 {
        return None;
    }
    let protection_absent = data[1] & 0x01;
    let header = if protection_absent == 1 { 7 } else { 9 };
    let profile = (data[2] >> 6) & 0x03;
    let sf_index = (data[2] >> 2) & 0x0F;
    const RATES: [u32; 13] = [
        96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
    ];
    if sf_index as usize >= RATES.len() {
        return None;
    }
    let rate = RATES[sf_index as usize];
    let channels = ((data[2] & 0x01) << 2) | ((data[3] >> 6) & 0x03);
    let _ = profile;
    Some((header, rate, channels as u32))
}

/// ADTS 프레임들을 **하나씩** 떼어 낸다 — 디코더는 한 패킷에 AAC 프레임 하나를 원한다.
pub fn adts_frames(data: &[u8]) -> Vec<Vec<u8>> {
    let mut out = Vec::new();
    let mut p = 0usize;
    let mut guard = 0;
    while p + 7 <= data.len() && guard < 4096 {
        guard += 1;
        match parse_adts(&data[p..]) {
            Some((hdr, _, _)) => {
                let frame_len = (((data[p + 3] & 0x03) as usize) << 11)
                    | ((data[p + 4] as usize) << 3)
                    | ((data[p + 5] as usize) >> 5);
                if frame_len <= hdr || p + frame_len > data.len() {
                    break;
                }
                out.push(data[p + hdr..p + frame_len].to_vec());
                p += frame_len;
            }
            None => break,
        }
    }
    out
}

/// ADTS 머리를 떼고 원래 AAC 페이로드만 — 프레임 안에 여러 개가 이어져 있으면 모두 남긴다.
pub fn strip_adts(data: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(data.len());
    let mut p = 0usize;
    while p + 7 <= data.len() {
        match parse_adts(&data[p..]) {
            Some((hdr, _, _)) => {
                let frame_len = (((data[p + 3] & 0x03) as usize) << 11)
                    | ((data[p + 4] as usize) << 3)
                    | ((data[p + 5] as usize) >> 5);
                if frame_len <= hdr || p + frame_len > data.len() {
                    break;
                }
                out.extend_from_slice(&data[p + hdr..p + frame_len]);
                p += frame_len;
            }
            None => break,
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mp4_entries() {
        assert_eq!(from_mp4_entry(b"avc1"), Codec::Avc);
        assert_eq!(from_mp4_entry(b"hvc1"), Codec::Hevc);
        assert_eq!(from_mp4_entry(b"vp09"), Codec::Vp9);
        assert_eq!(from_mp4_entry(b"av01"), Codec::Av1);
        assert_eq!(from_mp4_entry(b"mp4v"), Codec::Mpeg4);
        assert_eq!(from_mp4_entry(b"mp4a"), Codec::Aac);
        assert_eq!(from_mp4_entry(b"zzzz"), Codec::Unknown);
        assert_eq!(Codec::Avc.mime(), "video/avc");
        assert_eq!(Codec::Theora.mime(), "");
        assert!(Codec::Avc.hw_video());
        assert!(!Codec::Theora.hw_video());
        assert!(!Codec::Aac.hw_video());
    }

    #[test]
    fn mkv_ids() {
        assert_eq!(from_mkv_id("V_MPEG4/ISO/AVC"), Codec::Avc);
        assert_eq!(from_mkv_id("V_MPEGH/ISO/HEVC"), Codec::Hevc);
        assert_eq!(from_mkv_id("V_VP9"), Codec::Vp9);
        assert_eq!(from_mkv_id("A_AAC"), Codec::Aac);
        assert_eq!(from_mkv_id("A_OPUS"), Codec::Opus);
        assert_eq!(from_mkv_id("A_VORBIS"), Codec::Vorbis);
        assert_eq!(from_mkv_id(""), Codec::Unknown);
        assert_eq!(from_mkv_id("V_XYZ"), Codec::Unknown);
        assert!(Codec::Vorbis.is_audio());
        assert!(!Codec::Vp8.is_audio());
    }

    #[test]
    fn avi_fourcc_and_wave() {
        assert_eq!(from_fourcc(b"XVID"), Codec::Mpeg4);
        assert_eq!(from_fourcc(b"H264"), Codec::Avc);
        assert_eq!(from_fourcc(b"MJPG"), Codec::Mjpeg);
        assert_eq!(from_fourcc(b"WMV3"), Codec::Wmv3);
        assert_eq!(from_fourcc(b"abcd"), Codec::Unknown);
        assert_eq!(from_wave_format(0x55), Codec::Mp3);
        assert_eq!(from_wave_format(0xFF), Codec::Aac);
        assert_eq!(from_wave_format(0x01), Codec::PcmS16Le);
    }

    #[test]
    fn ts_and_flv() {
        assert_eq!(from_ts_stream_type(0x1B), Codec::Avc);
        assert_eq!(from_ts_stream_type(0x24), Codec::Hevc);
        assert_eq!(from_ts_stream_type(0x0F), Codec::Aac);
        assert_eq!(from_flv_video(7), Codec::Avc);
        assert_eq!(from_flv_video(2), Codec::Unknown);
        assert_eq!(from_flv_audio(10), Codec::Aac);
        assert_eq!(from_flv_audio(2), Codec::Mp3);
    }

    /// `avcC` 한 벌 — SPS 3바이트, PPS 2바이트.
    fn fake_avcc() -> Vec<u8> {
        let mut v = vec![0x01, 0x42, 0xC0, 0x1F, 0xFF, 0xE1, 0x00, 0x03, 0x67, 0x42, 0x00, 0x01, 0x00, 0x02, 0x68, 0xCE];
        v.truncate(16);
        v
    }

    #[test]
    fn avcc_to_annexb_csd() {
        let csd = avcc_to_csd(&fake_avcc());
        assert_eq!(csd, vec![0, 0, 0, 1, 0x67, 0x42, 0x00, 0, 0, 0, 1, 0x68, 0xCE]);
        assert_eq!(avcc_length_size(&fake_avcc()), 4);
        // 잘린 값이어도 panic 하지 않는다
        assert!(avcc_to_csd(&[1, 2]).is_empty());
        assert!(avcc_to_csd(&[1, 0x42, 0xC0, 0x1F, 0xFF, 0xE1, 0x00]).is_empty());
    }

    #[test]
    fn hvcc_to_annexb_csd() {
        let mut h = vec![0u8; 23];
        h[0] = 1;
        h[22] = 2; // 배열 2개
        // VPS(32): 길이 2, 0x40 0x01
        h.extend_from_slice(&[0xA0, 0x00, 0x01, 0x00, 0x02, 0x40, 0x01]);
        // PPS(34): 길이 1, 0x44
        h.extend_from_slice(&[0xA2, 0x00, 0x01, 0x00, 0x01, 0x44]);
        let csd = hvcc_to_csd(&h);
        assert_eq!(csd, vec![0, 0, 0, 1, 0x40, 0x01, 0, 0, 0, 1, 0x44]);
        assert!(hvcc_to_csd(&[0u8; 4]).is_empty());
    }

    #[test]
    fn avcc_sample_to_annexb() {
        // 길이 3 인 NAL 두 개
        let mut s = Vec::new();
        s.extend_from_slice(&[0, 0, 0, 3, 0x65, 0x88, 0x84]);
        s.extend_from_slice(&[0, 0, 0, 2, 0x06, 0x05]);
        let out = to_annexb(&s, 4);
        assert_eq!(out, vec![0, 0, 0, 1, 0x65, 0x88, 0x84, 0, 0, 0, 1, 0x06, 0x05]);
        // 이미 Annex-B 면 그대로
        let already = vec![0, 0, 0, 1, 0x65, 0x88];
        assert_eq!(to_annexb(&already, 4), already);
        // 망가진 샘플은 손대지 않는다
        let broken = vec![0, 0, 0, 9, 1, 2];
        assert_eq!(to_annexb(&broken, 4), broken);
    }

    #[test]
    fn annexb_param_extraction() {
        let data = vec![0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, 0xCE, 0, 0, 1, 0x65, 0x88];
        let p = annexb_params(&data, false);
        assert_eq!(p, vec![0, 0, 0, 1, 0x67, 0x42, 0, 0, 1, 0x68, 0xCE]);
    }

    #[test]
    fn sps_gives_size() {
        // 1280x720 SPS (x264, high profile) — 실제 파일에서 뽑은 값
        let sps = [
            0u8, 0, 0, 1, 0x67, 0x64, 0x00, 0x1F, 0xAC, 0xD9, 0x40, 0x50, 0x05, 0xBB, 0x01, 0x10,
            0x00, 0x00, 0x03, 0x00, 0x10, 0x00, 0x00, 0x03, 0x03, 0xC0, 0xF1, 0x83, 0x19, 0x60,
        ];
        assert_eq!(sps_size(&sps), Some((1280, 720)));
        // SPS 가 없으면 None
        assert_eq!(sps_size(&[0, 0, 1, 0x68, 0xCE]), None);
        assert_eq!(sps_size(&[]), None);
    }

    #[test]
    fn adts_frames_split() {
        // 같은 프레임 두 개를 이어 붙이면 둘로 나뉘어야 한다
        let mut f = vec![0xFFu8, 0xF1, 0x50, 0x80, 0x01, 0x60, 0xFC];
        f.extend_from_slice(&[1, 2, 3, 4]);
        let mut two = f.clone();
        two.extend_from_slice(&f);
        let frames = adts_frames(&two);
        assert_eq!(frames.len(), 2);
        assert_eq!(frames[0], vec![1, 2, 3, 4]);
        assert_eq!(frames[1], vec![1, 2, 3, 4]);
    }

    #[test]
    fn adts_header() {
        // 0xFFF1 — MPEG-4, 보호 없음, 프로파일 LC(01), 44100(0100), 채널 2
        let mut f = vec![0xFFu8, 0xF1, 0x50, 0x80, 0x01, 0x60, 0xFC];
        f.extend_from_slice(&[1, 2, 3, 4]);
        let (hdr, rate, ch) = parse_adts(&f).unwrap();
        assert_eq!(hdr, 7);
        assert_eq!(rate, 44100);
        assert_eq!(ch, 2);
        let raw = strip_adts(&f);
        assert_eq!(raw, vec![1, 2, 3, 4]);
        assert!(parse_adts(&[0, 0, 0, 0, 0, 0, 0]).is_none());
    }
}
