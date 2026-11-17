# On-device tag corpus (NativeTagCorpusTest)

Generated 2026-11-17 (D1) with ffmpeg 8.1, metaflac 1.5.0 and mutagen 1.47. 0.5 s mono sines
(the FLAC is 3 s), so the files stay small.

| File | Made with | Tags |
|---|---|---|
| corpus.mp3 | ffmpeg libmp3lame, ID3v2.4 | TITLE, ARTIST, TXXX REPLAYGAIN_TRACK_GAIN/PEAK; mutagen adds POPM `TrackForge` 196 (count 3) and POPM `Windows Media Player 9 Series` 64 |
| corpus.opus | ffmpeg libopus 48 kHz | TITLE, R128_TRACK_GAIN -1280, R128_ALBUM_GAIN -1024 |
| corpus.m4a | ffmpeg ALAC s16 | TITLE, ARTIST; mutagen adds `----:com.apple.iTunes:replaygain_track_gain/peak` |
| corpus.wav | ffmpeg pcm_s24le 48 kHz | RIFF INFO TITLE, ARTIST |
| corpus-cue.flac | ffmpeg flac 44.1 kHz | TITLE; `metaflac --import-cuesheet-from` with tracks at 0 s, 1 s and 2 s (track 3 has INDEX 00 at 1.5 s) |
