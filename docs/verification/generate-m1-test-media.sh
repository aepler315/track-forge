#!/usr/bin/env bash
# Generates the D1 emulator test library (docs/verification/2026-11-17-m1-emulator.md) in $1.
# Needs ffmpeg (with libmp3lame, libopus and libvorbis), metaflac, and python with mutagen and numpy. Then: adb push <dir> /sdcard/Music/tf-test
set -euo pipefail
OUT="${1:?usage: generate-m1-test-media.sh <new output dir>}"
mkdir -p "$OUT"
FF="ffmpeg -hide_banner -loglevel error -y"
cd "$OUT"

# --- Formats album: one file per codec with RG / R128 / rating tags -----------------------
D="Formats Artist/Formats Album"; mkdir -p "$D"
common=(-metadata artist="Formats Artist" -metadata album_artist="Formats Artist" -metadata album="Formats Album" -metadata date=2024 -metadata genre=Test)
$FF -f lavfi -i "sine=frequency=330:duration=12:sample_rate=44100" -ac 2 -sample_fmt s16 "${common[@]}" \
  -metadata title="FLAC RG" -metadata track=1 \
  -metadata REPLAYGAIN_TRACK_GAIN="-6.50 dB" -metadata REPLAYGAIN_TRACK_PEAK="0.501187" \
  -metadata REPLAYGAIN_ALBUM_GAIN="-5.00 dB" -metadata REPLAYGAIN_ALBUM_PEAK="0.600000" \
  -metadata RATING=80 "$D/01 FLAC RG.flac"
$FF -f lavfi -i "sine=frequency=392:duration=12:sample_rate=44100" -ac 2 -c:a libmp3lame -b:a 192k -id3v2_version 4 "${common[@]}" \
  -metadata title="MP3 RG POPM" -metadata track=2 \
  -metadata REPLAYGAIN_TRACK_GAIN="-3.20 dB" -metadata REPLAYGAIN_TRACK_PEAK="0.700000" "$D/02 MP3 RG POPM.mp3"
$FF -f lavfi -i "sine=frequency=440:duration=12:sample_rate=48000" -ac 2 -c:a libopus -b:a 128k "${common[@]}" \
  -metadata title="Opus R128" -metadata track=3 -metadata R128_TRACK_GAIN=-1280 -metadata R128_ALBUM_GAIN=-1024 "$D/03 Opus R128.opus"
$FF -f lavfi -i "sine=frequency=494:duration=12:sample_rate=48000" -ac 2 -c:a pcm_s24le "${common[@]}" \
  -metadata title="WAV 24" -metadata track=4 "$D/04 WAV 24.wav"
$FF -f lavfi -i "sine=frequency=523:duration=12:sample_rate=44100" -ac 2 -c:a alac -sample_fmt s16p "${common[@]}" \
  -metadata title="ALAC M4A" -metadata track=5 "$D/05 ALAC M4A.m4a"
# POPM (TrackForge email, 196 = 4 stars) + iTunes RG in the ALAC file, via mutagen.
python -I - "$D/02 MP3 RG POPM.mp3" "$D/05 ALAC M4A.m4a" <<'PY'
import sys
from mutagen.id3 import ID3, POPM
from mutagen.mp4 import MP4, MP4FreeForm
t = ID3(sys.argv[1]); t.add(POPM(email="TrackForge", rating=196, count=3)); t.save(v2_version=4)
m = MP4(sys.argv[2])
m["----:com.apple.iTunes:replaygain_track_gain"] = [MP4FreeForm(b"-4.00 dB")]
m["----:com.apple.iTunes:replaygain_track_peak"] = [MP4FreeForm(b"0.800000")]
m.save()
PY

# --- Gapless album: one continuous sine split sample-exactly into 3 FLACs -----------------
G="Gapless Artist/Gapless Album"; mkdir -p "$G"
SR=44100
$FF -f lavfi -i "sine=frequency=440:duration=30:sample_rate=$SR" -ac 2 -sample_fmt s16 gapless_src.wav
bounds=(0 441017 882051 1323000)   # deliberately not frame-aligned
for i in 1 2 3; do
  s=${bounds[$((i-1))]}; e=${bounds[$i]}
  $FF -i gapless_src.wav -af "atrim=start_sample=$s:end_sample=$e,asetpts=N/SR/TB" -c:a flac \
    -metadata title="Gapless Part $i" -metadata artist="Gapless Artist" -metadata album_artist="Gapless Artist" \
    -metadata album="Gapless Album" -metadata track=$i "$G/0$i Gapless Part $i.flac"
done
rm gapless_src.wav

# --- FLAC with an embedded CUESHEET metadata block (3 tracks) -----------------------------
E="Cue Artist/Embedded Cue"; mkdir -p "$E"
$FF -f lavfi -i "sine=frequency=262:duration=10:sample_rate=44100" -f lavfi -i "sine=frequency=330:duration=10:sample_rate=44100" \
  -f lavfi -i "sine=frequency=392:duration=10:sample_rate=44100" -filter_complex "[0][1][2]concat=n=3:v=0:a=1,aformat=channel_layouts=stereo" \
  -sample_fmt s16 -c:a flac -metadata title="Embedded Cue Image" -metadata artist="Cue Artist" -metadata album="Embedded Cue" "$E/embedded.flac"
cat > embedded.cue <<'CUE'
PERFORMER "Cue Artist"
TITLE "Embedded Cue"
FILE "embedded.flac" WAVE
  TRACK 01 AUDIO
    TITLE "Embedded One"
    INDEX 01 00:00:00
  TRACK 02 AUDIO
    TITLE "Embedded Two"
    INDEX 01 00:10:00
  TRACK 03 AUDIO
    TITLE "Embedded Three"
    INDEX 01 00:20:00
CUE
metaflac --import-cuesheet-from=embedded.cue "$E/embedded.flac"
rm embedded.cue

# --- .cue + image pair (sidecar) --------------------------------------------------------
C="Cue Artist/Sidecar Cue"; mkdir -p "$C"
$FF -f lavfi -i "sine=frequency=587:duration=9:sample_rate=44100" -f lavfi -i "sine=frequency=659:duration=9:sample_rate=44100" \
  -filter_complex "[0][1]concat=n=2:v=0:a=1,aformat=channel_layouts=stereo" -sample_fmt s16 -c:a flac "$C/image.flac"
cat > "$C/image.cue" <<'CUE'
REM GENRE Test
REM DATE 2023
PERFORMER "Cue Artist"
TITLE "Sidecar Cue"
FILE "image.flac" WAVE
  TRACK 01 AUDIO
    TITLE "Sidecar One"
    PERFORMER "Cue Artist"
    INDEX 01 00:00:00
  TRACK 02 AUDIO
    TITLE "Sidecar Two"
    PERFORMER "Cue Artist"
    INDEX 01 00:09:00
CUE
# --- More Formats album (H4): the other Appendix B decoders this host can encode ----------
# AAC-LC (m4a), Vorbis (ogg), AIFF (pcm_s16be), WavPack, and a DSD64 DSF written below.
# APE has no ffmpeg encoder, so it is still not covered.
X="Formats Artist/More Formats"; mkdir -p "$X"
more=(-metadata artist="Formats Artist" -metadata album_artist="Formats Artist" -metadata album="More Formats" -metadata date=2024)
$FF -f lavfi -i "sine=frequency=349:duration=12:sample_rate=44100" -ac 2 -c:a aac -b:a 160k "${more[@]}" -metadata title="AAC M4A" -metadata track=1 "$X/01 AAC M4A.m4a"
$FF -f lavfi -i "sine=frequency=415:duration=12:sample_rate=48000" -ac 2 -c:a libvorbis -q:a 4 "${more[@]}" -metadata title="Vorbis OGG" -metadata track=2 "$X/02 Vorbis OGG.ogg"
$FF -f lavfi -i "sine=frequency=466:duration=12:sample_rate=44100" -ac 2 -c:a pcm_s16be -write_id3v2 1 "${more[@]}" -metadata title="AIFF 16" -metadata track=3 "$X/03 AIFF 16.aiff"
$FF -f lavfi -i "sine=frequency=554:duration=12:sample_rate=48000" -ac 2 -c:a wavpack "${more[@]}" -metadata title="WavPack" -metadata track=4 "$X/04 WavPack.wv"
# DSD64 stereo DSF (12 s, 440 Hz at -6 dB) from a first-order sigma-delta, LSB-first blocks.
python -I - "$X/05 DSF DSD64.dsf" <<'PY'
import struct, sys
import numpy as np
fs, secs, block = 2822400, 12, 4096
n = fs * secs
t = np.arange(n, dtype=np.float64) / fs
x = 0.5 * np.sin(2 * np.pi * 440.0 * t)
out = bytearray(n)
acc, y = 0.0, 0.0
for i, v in enumerate(x.tolist()):   # plain loop: the modulator is recursive
    acc += v - y
    if acc >= 0:
        y = 1.0; out[i] = 1
    else:
        y = -1.0
bits = np.frombuffer(bytes(out), dtype=np.uint8)
pad = (-n) % (block * 8)
packed = np.packbits(np.concatenate([bits, np.zeros(pad, np.uint8)]), bitorder="little")
blocks = packed.reshape(-1, block)
data = b"".join(b.tobytes() + b.tobytes() for b in blocks)   # L block, R block (same signal)
fmt = struct.pack("<4sQIIIIIIQII", b"fmt ", 52, 1, 0, 2, 2, fs, 1, n, block, 0)
dat = struct.pack("<4sQ", b"data", 12 + len(data)) + data
total = 28 + len(fmt) + len(dat)
open(sys.argv[1], "wb").write(struct.pack("<4sQQQ", b"DSD ", 28, total, 0) + fmt + dat)
from mutagen.dsf import DSF
from mutagen.id3 import TALB, TIT2, TPE1, TPE2, TRCK
f = DSF(sys.argv[1]); f.add_tags()
for frame in (TIT2(text="DSF DSD64"), TPE1(text="Formats Artist"), TPE2(text="Formats Artist"),
              TALB(text="More Formats"), TRCK(text="5")):
    f.tags.add(frame)
f.save()
PY
echo "generated in $OUT"; find . -type f | sort
