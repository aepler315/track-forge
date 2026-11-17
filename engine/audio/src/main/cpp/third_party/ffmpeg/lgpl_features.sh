# shellcheck shell=bash
# The FFmpeg LGPL feature set (Appendix B), sourced by build_android_lgpl.sh and by
# host_decode_smoke.sh so the Android prebuilts and the host smoke build cannot drift apart.
# Changing anything here changes the configure line embedded in libffmpeg.so.

# Appendix B demuxers/decoders + parsers needed for real bitstreams.
COMMON_CFG=(
  --disable-gpl
  --disable-nonfree
  --disable-debug
  --disable-doc
  --disable-programs
  --disable-avdevice
  --disable-avfilter
  --disable-swscale
  --disable-postproc
  --disable-network
  --disable-iconv
  --disable-zlib
  --disable-bzlib
  --disable-lzma
  --disable-sdl2
  --disable-xlib
  --disable-everything
  --enable-avcodec
  --enable-avformat
  --enable-avutil
  --enable-swresample
  --enable-protocol=file,fd,pipe
  # Demuxers (§8.2 / Appendix B)
  --enable-demuxer=flac,mp3,ogg,mov,wav,aiff,ape,wv,dsf,iff,mpegts,aac
  # Parsers (bitstream framing)
  --enable-parser=aac,flac,mpegaudio,vorbis,opus,ac3
  # Decoders
  --enable-decoder=flac,alac,mp3,mp3float,aac,aac_fixed,vorbis,opus,ape,wavpack
  --enable-decoder=pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_s32be
  --enable-decoder=pcm_f32le,pcm_f32be,pcm_f64le,pcm_f64be,pcm_u8,pcm_s8
  --enable-decoder=pcm_s24le_planar,pcm_s32le_planar,pcm_s16le_planar,pcm_f32le_planar
  --enable-decoder=dsd_lsbf,dsd_msbf,dsd_lsbf_planar,dsd_msbf_planar
  # Bitstream filters used by some AAC/MP3 paths
  --enable-bsf=aac_adtstoasc,mp3_header_decompress
  --enable-static
  --disable-shared
  --enable-pic
)

# Disable hand-written asm for all ABIs so static libs are PIC-clean when
# amalgamated into one libffmpeg.so (NEON/x86asm objects break -shared otherwise).
# Decode performance remains fine for M1; re-enable per-ABI asm later if needed.
COMMON_CFG+=(--disable-asm --disable-x86asm)
echo "NOTE: building with --disable-asm for PIC-safe libffmpeg.so amalgamation"
