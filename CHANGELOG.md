# Changelog

## v1.0.5
- Fix: Atlas Media no longer creates any folders on the SMB share — no
  `.atlas-media/`, no gallery/cast/studio/scene folders. Metadata and
  promo images download only into the existing folder containing the
  content (or the existing studio folder); if that folder doesn't exist
  the save is skipped with an error instead of creating it. Scan media
  follows the same rule

## v1.0.4
- Metadata layout: sidecars directly in the folder of the content, not
  central `.atlas-media/` — `<name>.atlas.json`, `<name>-poster.jpg`,
  `-backdrop/-banner/-logo/-gallery-NN/-cast-NN` beside files;
  `folder.atlas.json` + `poster.jpg`/`backdrop.jpg`/`logo.png` inside
  folders; adult Studio/Scene libraries get `studio.json`, poster/
  backdrop/banner/logo/`studio-logo.png` in the studio folder and scene
  photos + meta text in the studio/scene folder with the movies
- Legacy `.atlas-media/` metadata is read as fallback and migrated/copied
  to sidecars on first load; new writes sidecar-only; sidecars hidden
  from the grid; read-only share message updated
- **Scan media**: scan current folder or whole share recursively with
  progress bar (scanned/total, current file/folder, posters/metadata
  saved), cancel, background continue (hide panel, keep browsing), and
  resume from saved progress after cancel/interruption

## v1.0.3
- Use ALL promotional images/content from the metadata APIs (adult, movies,
  TV, music): posters, backdrops, banners, title logos, screenshots/stills,
  cast/performer headshots, studio/network logos, trailer links, tagline,
  release date, runtime, studio/network, cast, crew, tags, ratings
- Everything downloads to `.atlas-media/` on the SMB share (new `banners/`,
  `logos/`, `studio-logos/`, `gallery/` folders; schema 2 JSON) and loads
  SMB-first, never refetched; older saved metadata is upgraded once
- Display: poster-card badges/icons (rating/year/rated, genre, studio logo),
  folder images from best promo art or children promo collage, detail hero
  backdrop + logo, fullscreen gallery strip, named cast row, all text fields

## v1.0.2
- Persistent login: log in once and stay logged in — auto-connects the last
  share on launch (3 retries, reconnect on dropped session), login screen
  only on failure or Log out; credentials/keys saved synchronously
  (Keystore-encrypted) so they survive restart and app updates
- Adult metadata without a key via the public Eporner API v2 search
  (title-matched, weak matches rejected); optional personal ThePornDB and
  StashDB keys with get-key links + Test key buttons on first run and in
  Settings (publisher keys cannot be embedded)
- Adult posters, backdrops and performer images download to
  `.atlas-media/` on the SMB share (`posters/`, `backdrops/`,
  `performers/`) and persist there; loaded from the share first and never
  refetched once saved; empty metadata saved before a key was added is
  retried; performer images shown in the detail sheet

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
