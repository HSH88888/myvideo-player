//! 컨테이너 판별 — 파일 머리(매직바이트)를 먼저 보고, 모르면 확장자를 본다.
//!
//! 기기에서 `MediaStore` 가 알려 주는 형식과 파일 이름의 확장자는 **틀릴 수 있다**
//! (`.mp4` 로 저장된 MKV, 확장자 없는 파일, `.ts` 인데 실제로는 MPEG-PS …).
//! 그래서 재생기를 열기 전에 파일 앞부분 몇 KB 만 읽어 진짜 형식을 정한다.
//!
//! | 형식 | 머리 | 비고 |
//! |---|---|---|
//! | MP4·MOV·3GP·M4V | `....ftyp` (`moov`·`mdat`·`wide`·`free` 도 같은 상자) | ISOBMFF |
//! | MKV·WebM | `1A 45 DF A3` | EBML |
//! | AVI | `RIFF....AVI ` | RIFF |
//! | FLV·F4V | `FLV\x01` | |
//! | MPEG-TS·M2TS·MTS | `0x47` 가 188(또는 192)바이트마다 세 번 | |
//! | OGG·OGV | `OggS` | |
//! | ASF·WMV | `30 26 B2 75` | |
//! | MPEG-PS·VOB | `00 00 01 BA` · `00 00 01 B3` | |
//! | RM·RMVB | `.RMF` | |

use crate::video::ext_of;

/// 컨테이너 종류.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Container {
    Mp4,
    Matroska,
    Avi,
    Flv,
    MpegTs,
    Ogg,
    Asf,
    MpegPs,
    RealMedia,
    Unknown,
}

impl Container {
    /// 화면·기록에 쓰는 짧은 이름. 모르면 "".
    pub fn name(self) -> &'static str {
        match self {
            Container::Mp4 => "MP4",
            Container::Matroska => "MKV",
            Container::Avi => "AVI",
            Container::Flv => "FLV",
            Container::MpegTs => "TS",
            Container::Ogg => "OGG",
            Container::Asf => "ASF",
            Container::MpegPs => "MPG",
            Container::RealMedia => "RM",
            Container::Unknown => "",
        }
    }

    /// 이 앱의 순수 Rust 디먹서가 열 수 있는 형식인가.
    pub fn demuxable(self) -> bool {
        matches!(
            self,
            Container::Mp4
                | Container::Matroska
                | Container::Avi
                | Container::Flv
                | Container::MpegTs
                | Container::Ogg
        )
    }
}

/// 머리 글자로만 판별한다. 모르면 [`Container::Unknown`].
pub fn magic(head: &[u8]) -> Container {
    // MP4 계열 — 4~8 바이트가 상자 이름(`ftyp` 가 보통, 옛 MOV 는 `moov`/`mdat` 으로 시작)
    if head.len() >= 12 {
        let tag = &head[4..8];
        if tag == b"ftyp"
            || tag == b"moov"
            || tag == b"mdat"
            || tag == b"wide"
            || tag == b"free"
            || tag == b"skip"
            || tag == b"pnot"
        {
            return Container::Mp4;
        }
    }
    if head.len() >= 4 {
        match &head[..4] {
            b"\x1A\x45\xDF\xA3" => return Container::Matroska,
            b"RIFF" => {
                if head.len() >= 12 && &head[8..12] == b"AVI " {
                    return Container::Avi;
                }
            }
            b"OggS" => return Container::Ogg,
            b"\x30\x26\xB2\x75" => return Container::Asf,
            b"\x00\x00\x01\xBA" | b"\x00\x00\x01\xB3" => return Container::MpegPs,
            _ => {}
        }
    }
    if head.len() >= 3 && &head[..3] == b"FLV" {
        return Container::Flv;
    }
    if head.len() >= 4 && &head[..4] == b".RMF" {
        return Container::RealMedia;
    }
    if is_mpeg_ts(head) {
        return Container::MpegTs;
    }
    Container::Unknown
}

/// `0x47`(동기 바이트)가 188 또는 192바이트 간격으로 세 번 나오면 MPEG-TS 로 본다.
///
/// 188 = 순수 TS, 192 = M2TS(앞에 4바이트 타임코드), 204 = RS 부호가 붙은 TS.
pub fn is_mpeg_ts(head: &[u8]) -> bool {
    const STEPS: [usize; 3] = [188, 192, 204];
    let max_start = core::cmp::min(512, head.len());
    for &step in STEPS.iter() {
        if head.len() < step * 2 + 1 {
            continue;
        }
        for o in 0..max_start {
            if o + step * 2 >= head.len() {
                break;
            }
            if head[o] == 0x47 && head[o + step] == 0x47 && head[o + step * 2] == 0x47 {
                return true;
            }
        }
    }
    false
}

/// 머리로 판별하고, 모르면 확장자로 넘어간다.
pub fn detect(head: &[u8], name: &str) -> Container {
    let m = magic(head);
    if m != Container::Unknown {
        return m;
    }
    by_ext(name)
}

/// 확장자만으로 판별.
pub fn by_ext(name: &str) -> Container {
    match ext_of(name).as_str() {
        "mp4" | "m4v" | "mov" | "3gp" | "3g2" | "m4a" => Container::Mp4,
        "mkv" | "webm" | "mka" => Container::Matroska,
        "avi" | "divx" | "xvid" => Container::Avi,
        "flv" | "f4v" => Container::Flv,
        "ts" | "m2ts" | "mts" | "tp" | "trp" => Container::MpegTs,
        "ogv" | "ogg" | "oga" => Container::Ogg,
        "wmv" | "asf" => Container::Asf,
        "mpg" | "mpeg" | "vob" | "m2v" | "ps" => Container::MpegPs,
        "rm" | "rmvb" => Container::RealMedia,
        _ => Container::Unknown,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hdr(bytes: &[u8]) -> Vec<u8> {
        let mut v = vec![0u8; 64];
        let n = core::cmp::min(bytes.len(), v.len());
        v[..n].copy_from_slice(&bytes[..n]);
        v
    }

    #[test]
    fn mp4_ftyp_and_moov() {
        let mut h = vec![0u8, 0, 0, 0x20];
        h.extend_from_slice(b"ftypisom");
        h.extend_from_slice(&[0u8; 16]);
        assert_eq!(magic(&h), Container::Mp4);
        assert_eq!(detect(&h, "clip.mkv"), Container::Mp4); // 머리가 이긴다
        let mut old = vec![0u8, 0, 0, 8];
        old.extend_from_slice(b"moov");
        old.extend_from_slice(&[0u8; 8]);
        assert_eq!(magic(&old), Container::Mp4);
    }

    #[test]
    fn matroska_webm() {
        let h = hdr(b"\x1A\x45\xDF\xA3\x9F\x42\x86\x81\x01");
        assert_eq!(magic(&h), Container::Matroska);
        assert_eq!(detect(&h, "x.webm"), Container::Matroska);
    }

    #[test]
    fn avi_riff() {
        let mut h = Vec::new();
        h.extend_from_slice(b"RIFF");
        h.extend_from_slice(&[0x10, 0x20, 0x30, 0x00]);
        h.extend_from_slice(b"AVI LIST");
        h.resize(64, 0);
        assert_eq!(magic(&h), Container::Avi);
    }

    #[test]
    fn riff_not_avi() {
        let mut h = Vec::new();
        h.extend_from_slice(b"RIFF");
        h.extend_from_slice(&[0, 0, 0, 0]);
        h.extend_from_slice(b"WAVEfmt ");
        h.resize(64, 0);
        assert_eq!(magic(&h), Container::Unknown);
        assert_eq!(detect(&h, "a.wav"), Container::Unknown);
    }

    #[test]
    fn flv_and_ogg() {
        assert_eq!(magic(&hdr(b"FLV\x01\x05\x00\x00\x00\x09")), Container::Flv);
        assert_eq!(magic(&hdr(b"OggS\x00\x02\x00\x00")), Container::Ogg);
    }

    #[test]
    fn mpeg_ts_188_192_204() {
        let mut t = vec![0u8; 188 * 3];
        t[0] = 0x47;
        t[188] = 0x47;
        t[376] = 0x47;
        assert_eq!(magic(&t), Container::MpegTs);

        let mut m2ts = vec![0u8; 192 * 3 + 8];
        m2ts[4] = 0x47;
        m2ts[196] = 0x47;
        m2ts[388] = 0x47;
        assert_eq!(magic(&m2ts), Container::MpegTs);

        let mut rs = vec![0u8; 204 * 3 + 8];
        rs[0] = 0x47;
        rs[204] = 0x47;
        rs[408] = 0x47;
        assert_eq!(magic(&rs), Container::MpegTs);
    }

    #[test]
    fn mpeg_ps_vob_asf_rm() {
        assert_eq!(magic(&hdr(&[0, 0, 1, 0xBA, 0x44])), Container::MpegPs);
        assert_eq!(magic(&hdr(&[0, 0, 1, 0xB3, 0x2D])), Container::MpegPs);
        assert_eq!(magic(&hdr(&[0x30, 0x26, 0xB2, 0x75, 0x8E])), Container::Asf);
        assert_eq!(magic(&hdr(b".RMF\x00\x00\x00\x12")), Container::RealMedia);
    }

    #[test]
    fn extension_fallback() {
        let none: &[u8] = &[0u8; 32];
        assert_eq!(detect(none, "/sdcard/DCIM/a.MP4"), Container::Mp4);
        assert_eq!(detect(none, "/sdcard/a.m2ts"), Container::MpegTs);
        assert_eq!(detect(none, "/sdcard/a.rmvb"), Container::RealMedia);
        assert_eq!(detect(none, "/sdcard/a.divx"), Container::Avi);
        assert_eq!(detect(none, "/sdcard/a"), Container::Unknown);
        assert_eq!(by_ext("a.ogv"), Container::Ogg);
        assert_eq!(by_ext("a.vob"), Container::MpegPs);
        assert_eq!(by_ext("a.f4v"), Container::Flv);
    }

    #[test]
    fn names_and_support() {
        assert_eq!(Container::Matroska.name(), "MKV");
        assert_eq!(Container::Unknown.name(), "");
        assert!(Container::MpegTs.demuxable());
        assert!(!Container::Asf.demuxable());
        assert!(!Container::RealMedia.demuxable());
    }
}
