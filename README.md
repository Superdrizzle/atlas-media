# Atlas Media

**Scan your share, see your library.**

A clean poster-wall interface for any SMB share — no media server needed.
Open the app, log in to your SMB share, and your folders become images:
movies and shows as posters, music as album art, photos as thumbnails,
folders as poster collages.

![Atlas navy/cyan orbital branding](docs/branding.svg)

## Features

- **SMB2/3 login, persistent** — host, share, username/password, domain, or
  guest. Leave the share blank to list shares. **Log in once and stay
  logged in**: the app auto-connects your last share on launch (with
  retries/reconnect) and only shows the login screen if connecting fails
  or you tap **Log out**. Passwords/API keys are Keystore-encrypted
  (AES-GCM) and survive restart and app updates.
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
  - **Adult library** (off by default, optional PIN lock): works **without
    a key** via the public Eporner API v2 search, plus optional personal
    [ThePornDB](https://theporndb.net/user/api-tokens) /
    [StashDB](https://stashdb.org/register) API keys (get-key links + Test
    key buttons on first run and in Settings; publisher keys cannot be
    built into the app) for scene title/year/performers/poster/backdrop/
    performer-image metadata. Poster-and-title UI only.
- **Search + filters** — All / Movies / TV / Music / Adult / Photos / Folders,
  sort by name, newest, year, size.
- **All promotional content, used everywhere** — every poster, backdrop,
  banner, title logo, screenshot/still, cast/performer headshot and
  studio/network logo the metadata APIs offer is downloaded to the share
  and displayed: poster cards carry rating/year/content-rating badges, a
  genre badge and the studio logo as an icon; folder images use the best
  promo art (backdrop/banner/logo/poster, else a collage of children's
  promo posters); the detail sheet has a backdrop hero with title logo,
  tagline, studio/network, release date, runtime, cast, crew, tags,
  trailer link, a fullscreen gallery strip and a named cast row.
  Sources: iTunes (artwork variants, preview/trailer, advisory rating),
  TVMaze (embedded cast + background/banner/typography images, network),
  MusicBrainz + Cover Art Archive (front/back/booklet art, label, tags),
  TMDB with key (all posters/backdrops/logos, cast/crew, company/network
  logos, trailer), OMDb, ThePornDB/StashDB with key (site/network logos,
  tags, duration, every payload image), Eporner keyless (all thumbnails).
- **Streaming playback** — seekable range streaming straight from SMB via an
  on-device proxy (nothing downloaded), resume where you left off.
  In-app video uses Media3/ExoPlayer with **hardware MediaCodec decode**
  (vendor decoder preferred, decoder name shown on screen) for
  MKV/MP4/TS with H.264/HEVC/VP9/AV1 where the device supports it;
  external-player option remains for unsupported codecs.
- **In-app update check** against GitHub releases.
- **Scan media** — **Scan media** button scans the current folder or the
  whole share recursively in the background (keep browsing, or hide the
  progress panel): progress bar with scanned/total, current file/folder,
  posters/metadata saved counts, **Cancel**, and **Resume** — progress is
  saved, so a cancelled/interrupted scan resumes where it left off.
- **Metadata lives in the content folder, not the device** — posters,
  backdrops, banners, logos, gallery/cast photos, album art, thumbnails,
  metadata JSON and resume positions are saved as **sidecars directly in
  the folder of the content** on the share and loaded from there first, so
  every device sees the same library. The device keeps only a transient
  in-memory image cache. Settings toggle (default on) can turn
  share-saving off (session-only). A read-only share shows one clear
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

Directly in the folder of the content on the SMB share — never in the
app's device cache and no longer in a central folder:

- Movie/scene file `Movies/Film.mkv` → `Movies/Film.atlas.json` (metadata
  text), `Film-poster.jpg`, `Film-backdrop.jpg`, `Film-banner.jpg`,
  `Film-logo.png`, `Film-gallery-01.jpg` …, `Film-cast-01.jpg` …
- Folder `Movies/Film (1999)/` → `folder.atlas.json`, `poster.jpg`,
  `backdrop.jpg`, `banner.jpg`, `logo.png`, `gallery-01.jpg` …,
  `cast-01.jpg` … inside that folder.
- Adult libraries organized by studio then scene: `Adult/<Studio>/`
  gets `studio.json`, `poster.jpg`, `backdrop.jpg`, `banner.jpg`,
  `logo.png`, `studio-logo.png`; each scene folder/file gets its own
  sidecars (`folder.atlas.json`/`Scene.atlas.json`, `Scene-poster.jpg`,
  gallery/cast photos) **in the studio/scene folder, with the movies**.

Sidecar files are hidden from the poster wall. Saved images load from the
share and are never refetched; writes use a temp file + rename.
**Atlas Media never creates folders on your share** — no `.atlas-media/`,
no gallery/cast/studio/scene folders; metadata downloads only into the
existing folder containing the content (or the existing studio folder),
and a missing folder makes the save fail instead of creating it. Scan
media follows the same rule. Metadata saved by older versions under
`.atlas-media/` at the share root is read as a fallback and
migrated/copied beside the content on first load; new writes are
sidecar-only.

## Build

```bash
gradle testDebugUnitTest assembleDebug
```

GitHub Actions: **Build and release APK** workflow (dispatch with a version,
or push a `v*` tag) runs tests, builds, and publishes the release APK.

## Support

[buymeacoffee.com/Superdrizzle](https://buymeacoffee.com/Superdrizzle)

Part of the Atlas Orbital family by Superdrizzle.
