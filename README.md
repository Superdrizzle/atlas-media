# Atlas Media

**Scan your share, see your library.**

A clean poster-wall interface for any SMB share — no media server needed.
Open the app, log in to your SMB share, and your folders become images:
movies and shows as posters, music as album art, photos as thumbnails,
folders as poster collages.

![Atlas navy/cyan orbital branding](docs/branding.svg)

## Features

- **SMB2/3 login** — host, share, username/password, domain, or guest.
  Leave the share blank to list shares. Recent shares saved with passwords
  encrypted in the Android Keystore (AES-GCM).
- **Poster wall** — phone + tablet grid, navy/cyan glass UI.
  - Folders: `poster/cover/folder` image, else a 2×2 collage of what's inside
  - Videos: internet poster, else a frame thumbnail from the file
  - Music: embedded album art, else internet cover art
  - Photos: thumbnails, tap for full screen
- **Internet metadata, no API key required**
  - Movies: iTunes Search (poster, year, genre, synopsis)
  - TV: TVMaze (poster, rating, genres, summary), episode parsing `S01E05`
  - Music: iTunes + MusicBrainz / Cover Art Archive
  - Optional keys in Settings: TMDB, OMDb
  - **Adult library** (off by default, optional PIN lock): filename +
    embedded tags/poster files, plus optional
    [ThePornDB](https://theporndb.net) API key for scene
    title/year/performers/poster metadata. Poster-and-title UI only.
- **Search + filters** — All / Movies / TV / Music / Adult / Photos / Folders,
  sort by name, newest, year, size.
- **Detail sheet** — poster, year, rating, genres, overview, file path/size.
- **Streaming playback** — seekable range streaming straight from SMB via an
  on-device proxy (nothing downloaded), resume where you left off.
  In-app video uses Media3/ExoPlayer with **hardware MediaCodec decode**
  (vendor decoder preferred, decoder name shown on screen) for
  MKV/MP4/TS with H.264/HEVC/VP9/AV1 where the device supports it;
  external-player option remains for unsupported codecs.
- **In-app update check** against GitHub releases.
- **Metadata lives on the share, not the device** — posters, backdrops,
  album art, thumbnails, per-item metadata JSON and resume positions are
  downloaded/saved to `.atlas-media/` at the share root
  (`metadata/`, `posters/`, `backdrops/`, `album-art/`, `thumbnails/`,
  keyed by a hash of the share-relative path) and loaded from there first,
  so every device sees the same library. Adult metadata uses the same
  layout. The device keeps only a transient in-memory image cache; the old
  on-device cache is cleared on upgrade. Settings toggle (default on) can
  turn share-saving off (session-only). A read-only share shows one clear
  message and keeps posters for the session only — nothing falls back to
  device storage.

## Install

Download the APK from [Releases](https://github.com/Superdrizzle/atlas-media/releases)
and tap it (Android 8.0+). Updates: the app checks GitHub and offers the new APK.

## How metadata matching works

Filenames are parsed (`The.Matrix.1999.2160p.BluRay.x265.mkv` → *The Matrix*, 1999;
`Show.S01E05.mkv` → TV; `Artist - Title.flac` in `Artist - Album (Year)` folders),
then matched against the sources above. Embedded tags/art win for music.
Adult content is only treated as adult when the Adult toggle is on and the
path looks like an adult library (`Adult/`, `XXX/`, `NSFW/`…).

## Where metadata is saved

On the SMB share itself, under `.atlas-media/` at the share root — never in
the app's device cache. Each item/folder gets one JSON file in
`.atlas-media/metadata/`; downloaded posters go to `posters/`, backdrops to
`backdrops/`, music covers to `album-art/`, and photo thumbnails / video
frames / folder collages to `thumbnails/`. Writes use a temp file + rename.
Delete `.atlas-media/` on the share to wipe all saved metadata.

## Build

```bash
gradle testDebugUnitTest assembleDebug
```

GitHub Actions: **Build and release APK** workflow (dispatch with a version,
or push a `v*` tag) runs tests, builds, and publishes the release APK.

## Support

[buymeacoffee.com/Superdrizzle](https://buymeacoffee.com/Superdrizzle)

Part of the Atlas Orbital family by Superdrizzle.
