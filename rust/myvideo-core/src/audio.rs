//! 오디오 소프트웨어 디코딩 — 순수 Rust `symphonia` 로 PCM(16비트) 을 만든다.
//!
//! 안드로이드 `MediaPlayer`·`MediaCodec` 이 소리를 못 내는 트랙(FLAC·Vorbis·ALAC·ADPCM 등)도
//! 여기서 풀어 `AudioTrack` 에 그대로 넣는다. 컨테이너는 우리 디먹서가 이미 풀었으므로,
//! symphonia 에서는 **디코더만** 빌려 쓴다(그쪽 디먹서는 쓰지 않는다).
//!
//! `symphonia` 0.5.5 가 아는 코덱: AAC·MP1/2/3·FLAC·Vorbis·PCM·ALAC·ADPCM.
//! Opus·AC-3·DTS 는 이 판에 디코더가 없어 **소리 없이 영상만** 재생된다(기록해 둔다).

use symphonia::core::audio::{AudioBuffer, AudioBufferRef, Channels, Signal};
use symphonia::core::codecs::{
    CodecParameters, Decoder, DecoderOptions, CODEC_TYPE_AAC, CODEC_TYPE_ADPCM_IMA_WAV,
    CODEC_TYPE_ADPCM_MS, CODEC_TYPE_ALAC, CODEC_TYPE_FLAC, CODEC_TYPE_MP2,
    CODEC_TYPE_MP3, CODEC_TYPE_PCM_F32LE, CODEC_TYPE_PCM_S16LE, CODEC_TYPE_PCM_S24LE,
    CODEC_TYPE_PCM_U8, CODEC_TYPE_VORBIS,
};
use symphonia::core::formats::Packet as SPacket;
use symphonia::core::units::TimeBase;

use crate::codec::Codec;
use crate::demux::Track;

/// 무압축 PCM 은 symphonia 를 거치지 않고 바로 16비트로 옮긴다(빠르고 확실하다).
struct PcmMode {
    bits: u32,
    float: bool,
    unsigned: bool,
}

enum Backend {
    Sym(Box<dyn Decoder>),
    Pcm(PcmMode),
}

/// 디코딩된 PCM(16비트 인터리브) 을 담아 두는 곳.
pub struct AudioDecoder {
    back: Backend,
    track_id: u32,
    pub sample_rate: u32,
    pub channels: u32,
    pcm: Vec<i16>,
}

impl AudioDecoder {
    /// 트랙 정보로 디코더를 만든다 — 이 판에 디코더가 없는 코덱이면 None.
    pub fn new(track: &Track) -> Option<AudioDecoder> {
        let rate = if track.sample_rate > 0 { track.sample_rate } else { 44100 };
        let ch = if track.channels > 0 && track.channels <= 8 { track.channels } else { 2 };
        // 무압축 PCM — 직접 옮긴다
        let pcm_mode = match track.codec {
            Codec::PcmS16Le => Some(PcmMode { bits: 16, float: false, unsigned: false }),
            Codec::PcmS24Le => Some(PcmMode { bits: 24, float: false, unsigned: false }),
            Codec::PcmU8 => Some(PcmMode { bits: 8, float: false, unsigned: true }),
            Codec::PcmF32Le => Some(PcmMode { bits: 32, float: true, unsigned: false }),
            _ => None,
        };
        if let Some(mode) = pcm_mode {
            return Some(AudioDecoder {
                back: Backend::Pcm(mode),
                track_id: track.id,
                sample_rate: rate,
                channels: ch,
                pcm: Vec::new(),
            });
        }
        let (ctype, extra, bits) = match track.codec {
            Codec::Aac => (CODEC_TYPE_AAC, track.extra.clone(), 0),
            Codec::Mp3 => (CODEC_TYPE_MP3, Vec::new(), 0),
            Codec::Mp2 => (CODEC_TYPE_MP2, Vec::new(), 0),
            Codec::Flac => (CODEC_TYPE_FLAC, track.extra.clone(), 0),
            Codec::Vorbis => (CODEC_TYPE_VORBIS, track.extra.clone(), 0),
            Codec::Alac => (CODEC_TYPE_ALAC, track.extra.clone(), 0),
            Codec::AdpcmMs => (CODEC_TYPE_ADPCM_MS, track.extra.clone(), 4),
            Codec::AdpcmIma => (CODEC_TYPE_ADPCM_IMA_WAV, track.extra.clone(), 4),
            _ => return None,
        };
        let mut params = CodecParameters::new();
        params
            .for_codec(ctype)
            .with_sample_rate(rate)
            .with_channels(channels_of(ch))
            .with_time_base(TimeBase::new(1, rate))
            .with_packet_data_integrity(true);
        if bits > 0 {
            params.with_bits_per_sample(bits);
        }
        if track.codec == Codec::AdpcmMs || track.codec == Codec::AdpcmIma {
            // ADPCM 은 한 패킷이 담는 프레임 수를 미리 알려 줘야 한다
            params.with_max_frames_per_packet(4096);
        }
        if !extra.is_empty() {
            params.extra_data = Some(extra.into_boxed_slice());
        }
        let dec = symphonia::default::get_codecs()
            .make(&params, &DecoderOptions { verify: false })
            .ok()?;
        Some(AudioDecoder {
            back: Backend::Sym(dec),
            track_id: track.id,
            sample_rate: rate,
            channels: ch,
            pcm: Vec::new(),
        })
    }

    /// 압축된 오디오 패킷 하나를 PCM 으로 풀어 쌓는다. 쌓은 샘플 수를 돌려준다.
    pub fn push(&mut self, data: &[u8], pts_ms: i64) -> usize {
        if data.is_empty() {
            return 0;
        }
        let before = self.pcm.len();
        match &mut self.back {
            Backend::Pcm(mode) => {
                let chans = self.channels.max(1) as usize;
                let step = (mode.bits / 8) as usize;
                if step == 0 {
                    return 0;
                }
                let mut p = 0usize;
                while p + step * chans <= data.len() {
                    for c in 0..chans {
                        let at = p + c * step;
                        let v = match (mode.float, mode.unsigned, mode.bits) {
                            (true, _, 32) => {
                                let mut b = [0u8; 4];
                                b.copy_from_slice(&data[at..at + 4]);
                                let f = f32::from_le_bytes(b);
                                (f * 32767.0).max(-32768.0).min(32767.0) as i16
                            }
                            (false, true, 8) => ((data[at] as i16) - 128) << 8,
                            (false, false, 8) => (data[at] as i8 as i16) << 8,
                            (false, _, 24) => {
                                let raw = (data[at] as i32)
                                    | ((data[at + 1] as i32) << 8)
                                    | ((data[at + 2] as i32) << 16);
                                let signed = if raw & 0x800000 != 0 { raw - 0x1000000 } else { raw };
                                (signed >> 8) as i16
                            }
                            _ => {
                                let mut b = [0u8; 2];
                                b.copy_from_slice(&data[at..at + 2]);
                                i16::from_le_bytes(b)
                            }
                        };
                        self.pcm.push(v);
                    }
                    p += step * chans;
                }
            }
            Backend::Sym(dec) => {
                let ts = ((pts_ms.max(0) as u128) * (self.sample_rate as u128) / 1000u128) as u64;
                let pkt = SPacket::new_from_slice(self.track_id, ts, 0, data);
                let decoded = match dec.decode(&pkt) {
                    Ok(d) => d,
                    Err(_) => return 0,
                };
                // `convert` 는 대상 버퍼의 '용량'이 원본 이상이어야 한다 — 프레임 수가 아니라
                // 디코더가 잡아 둔 용량으로 만든다(작게 만들면 symphonia 가 단언에 걸린다).
                let mut buf: AudioBuffer<i16> =
                    AudioBuffer::new(decoded.capacity() as u64, *decoded.spec());
                decoded.convert(&mut buf);
                let frames = buf.frames();
                let chans = buf.spec().channels.count().max(1);
                if self.channels as usize != chans {
                    self.channels = chans as u32;
                }
                for f in 0..frames {
                    for c in 0..chans {
                        let v = buf.chan(c).get(f).copied().unwrap_or(0);
                        self.pcm.push(v);
                    }
                }
            }
        }
        self.pcm.len() - before
    }

    /// 샘플레이트·채널·쌓인 샘플 수.
    pub fn pending(&self) -> usize {
        self.pcm.len()
    }

    /// 쌓인 PCM 을 little-endian 16비트 바이트로 옮겨 담는다 — `AudioTrack` 이 그대로 받는다.
    pub fn take_bytes(&mut self, max: usize, out: &mut Vec<u8>) -> usize {
        let want = core::cmp::min(max / 2, self.pcm.len());
        if want == 0 {
            return 0;
        }
        out.reserve(want * 2);
        for v in self.pcm.drain(0..want) {
            let b = v.to_le_bytes();
            out.push(b[0]);
            out.push(b[1]);
        }
        want * 2
    }

    pub fn clear(&mut self) {
        self.pcm.clear();
        if let Backend::Sym(dec) = &mut self.back {
            dec.reset();
        }
    }
}

fn channels_of(n: u32) -> Channels {
    match n {
        1 => Channels::FRONT_LEFT,
        2 => Channels::FRONT_LEFT | Channels::FRONT_RIGHT,
        3 => Channels::FRONT_LEFT | Channels::FRONT_RIGHT | Channels::FRONT_CENTRE,
        4 => Channels::FRONT_LEFT
            | Channels::FRONT_RIGHT
            | Channels::REAR_LEFT
            | Channels::REAR_RIGHT,
        5 => Channels::FRONT_LEFT
            | Channels::FRONT_RIGHT
            | Channels::FRONT_CENTRE
            | Channels::REAR_LEFT
            | Channels::REAR_RIGHT,
        6 => Channels::FRONT_LEFT
            | Channels::FRONT_RIGHT
            | Channels::FRONT_CENTRE
            | Channels::LFE1
            | Channels::REAR_LEFT
            | Channels::REAR_RIGHT,
        _ => Channels::FRONT_LEFT | Channels::FRONT_RIGHT,
    }
}

/// `AudioBufferRef` 을 쓰지 않는 자리에서도 컴파일되도록 (형 이름 유지).
#[allow(dead_code)]
fn _buf_ref(_b: &AudioBufferRef) {}
