# Changelog

## v1.0.1
- Fix: tapping a folder now enters it (explicit poster-cell tap, folder
  SMB URLs normalized with trailing slash, failed opens roll back with a
  message instead of silently doing nothing)
- In-app video now uses Media3/ExoPlayer with hardware MediaCodec decode
  (vendor decoder preferred, software extension renderers off, decoder
  name shown on screen, external-player fallback on unsupported codecs);
  MKV/HEVC/H.264 streamed with Range seek from the SMB proxy

## Unreleased (shipped in v1.0.1)
- All metadata now saved to the SMB share, not the device: `.atlas-media/`
  at the share root holds per-item metadata JSON, downloaded posters,
  backdrops, album art, thumbnails and resume positions (adult included);
  loaded from the share first, written after fetch
- No persistent on-device poster/metadata cache (memory only); legacy
  device cache cleared on upgrade; Settings toggle "Save metadata &
  posters to the SMB share" (default on); read-only shares get one clear
  message and session-only posters

## v1.0.0
- SMB2/3 login (host/share/user/pass/domain/guest, share listing, saved
  shares with Keystore-encrypted passwords)
- Poster-wall browse: folder collages, video posters/frame thumbnails,
  album art, photo thumbnails; phone + tablet
- Internet metadata: movies (iTunes), TV (TVMaze), music (iTunes +
  MusicBrainz/Cover Art Archive); optional TMDB/OMDb keys
- Adult library toggle + optional PIN; optional ThePornDB key for
  scene metadata/posters, embedded/filename fallback
- Search, category filters, sorting, detail sheet
- Seekable SMB streaming playback with resume + external player
- In-app GitHub update check, poster/metadata cache
