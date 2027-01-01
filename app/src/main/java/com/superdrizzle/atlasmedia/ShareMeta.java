package com.superdrizzle.atlasmedia;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * All metadata lives on the SMB share, directly in the folder of the
 * content — never on the device and no longer in a central folder.
 *
 * Sidecar layout (hidden from the poster wall, see isSidecarFile):
 *   Movie file   Movies/Film.mkv
 *                Movies/Film.atlas.json          metadata text
 *                Movies/Film-poster.jpg          poster / album art
 *                Movies/Film-backdrop.jpg, Film-banner.jpg, Film-logo.png
 *                Movies/Film-gallery-01.jpg …    screenshots/stills/extra art
 *                Movies/Film-cast-01.jpg …       cast/performer headshots
 *   Folder       Movies/Film (1999)/folder.atlas.json
 *                Movies/Film (1999)/poster.jpg, backdrop.jpg, banner.jpg,
 *                logo.png, gallery-01.jpg …, cast-01.jpg …
 *   Adult        Adult/<Studio>/studio.json      studio metadata text
 *                Adult/<Studio>/poster.jpg, backdrop.jpg, banner.jpg,
 *                logo.png, studio-logo.png
 *                Adult/<Studio>/<Scene>/folder.atlas.json + poster.jpg …
 *                Adult/<Studio>/Scene.mp4 + Scene.atlas.json,
 *                Scene-poster.jpg, Scene-gallery-01.jpg, Scene-cast-01.jpg …
 *                (photos + meta text sit in the studio/scene folder,
 *                with the movies/scenes themselves)
 *
 * Legacy central layout (.atlas-media/ at the share root, v1.0.1–v1.0.3)
 * is read as a fallback and migrated/copied to sidecars on first load;
 * new writes are sidecar-only. No folders are ever created on the share:
 * every write goes into an existing content/studio folder, and a missing
 * folder makes the write fail instead. The device keeps only a transient
 * in-memory bitmap cache.
 *
 * All calls are blocking SMB I/O — run off the UI thread. Writes are
 * serialized and go through a temp file + rename (see Smb.writeShareBytes).
 * A read-only share makes save() return false; callers surface one clear
 * message and keep showing posters for the session only.
 */
public final class ShareMeta {
    private ShareMeta() {}

    /** Legacy central metadata folder (read fallback / migration source). */
    public static final String ROOT = ".atlas-media";
    private static final Object WRITE_LOCK = new Object();
    private static final int MAX_JSON = 1024 * 1024;
    private static final int MAX_IMAGE = 24 * 1024 * 1024;
    private static final String[] ADULT_MARKERS =
            {"adult", "xxx", "18+", "nsfw", "porn", "erotic"};

    // ---------- path helpers ----------

    static String parentDir(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash < 0 ? "" : path.substring(0, slash);
    }

    static String join(String dir, String name) {
        return dir == null || dir.isEmpty() ? name : dir + "/" + name;
    }

    /** File base name without extension; folder name as-is. */
    static String baseName(Smb.Entry e) {
        if (e == null || e.name == null) return "";
        return e.dir ? e.name : Parser.stripExt(e.name);
    }

    /** Folder the sidecars live in: inside a folder, beside a file. */
    static String sidecarDir(Smb.Entry e) {
        return e.dir ? e.path : parentDir(e.path);
    }

    private static boolean isAdultMarker(String segment) {
        String s = segment == null ? "" : segment.toLowerCase(Locale.ROOT);
        for (String m : ADULT_MARKERS) if (s.equals(m)) return true;
        return false;
    }

    /**
     * Studio folder for adult content organized Studio/Scene, or "".
     * Adult/<Studio> (folder), Adult/<Studio>/scene.mp4 and
     * Adult/<Studio>/<Scene>/scene.mp4 all resolve to Adult/<Studio>.
     */
    public static String studioDirFor(Smb.Entry e) {
        if (e == null || e.path == null || e.path.isEmpty()) return "";
        String[] seg = e.path.split("/");
        for (int i = 0; i < seg.length; i++) {
            if (!isAdultMarker(seg[i])) continue;
            if (e.dir && seg.length == i + 2) return e.path;                 // the studio folder
            if (!e.dir && seg.length == i + 3) return parentDir(e.path);     // scene file in studio
            if (!e.dir && seg.length == i + 4) return parentDir(parentDir(e.path)); // scene folder in studio
            if (e.dir && seg.length == i + 3) return parentDir(e.path);      // scene folder
            return "";
        }
        return "";
    }

    public static boolean isStudioFolder(Smb.Entry e) {
        return e != null && e.dir && e.path != null && e.path.equals(studioDirFor(e));
    }

    // ---------- sidecar file paths (new writes) ----------

    /** Metadata text beside the content. */
    public static String metadataFile(Smb.Entry e) {
        if (isStudioFolder(e)) return join(e.path, "studio.json");
        if (e.dir) return join(e.path, "folder.atlas.json");
        return join(parentDir(e.path), baseName(e) + ".atlas.json");
    }

    /** Poster / album art / thumbnail beside the content. */
    public static String artFile(Smb.Entry e, boolean thumbnail, String ext) {
        if (e.dir) return join(e.path, "poster." + ext);
        return join(parentDir(e.path),
                baseName(e) + (thumbnail ? "-thumbnail." : "-poster.") + ext);
    }

    public static String backdropFile(Smb.Entry e, String ext) {
        return e.dir ? join(e.path, "backdrop." + ext)
                : join(parentDir(e.path), baseName(e) + "-backdrop." + ext);
    }
    public static String bannerFile(Smb.Entry e, String ext) {
        return e.dir ? join(e.path, "banner." + ext)
                : join(parentDir(e.path), baseName(e) + "-banner." + ext);
    }
    public static String logoFile(Smb.Entry e, String ext) {
        return e.dir ? join(e.path, "logo." + ext)
                : join(parentDir(e.path), baseName(e) + "-logo." + ext);
    }
    /** Studio/network logo: shared studio-logo in the studio folder for
     *  adult Studio/Scene libraries, otherwise beside the content. */
    public static String studioLogoFile(Smb.Entry e, String ext) {
        String studio = studioDirFor(e);
        if (!studio.isEmpty()) return join(studio, "studio-logo." + ext);
        return e.dir ? join(e.path, "studio-logo." + ext)
                : join(parentDir(e.path), baseName(e) + "-studio-logo." + ext);
    }
    public static String galleryFile(Smb.Entry e, int index, String ext) {
        String n = String.format(Locale.ROOT, "%02d", index + 1);
        return e.dir ? join(e.path, "gallery-" + n + "." + ext)
                : join(parentDir(e.path), baseName(e) + "-gallery-" + n + "." + ext);
    }
    public static String performerFile(Smb.Entry e, int index, String ext) {
        String n = String.format(Locale.ROOT, "%02d", index + 1);
        return e.dir ? join(e.path, "cast-" + n + "." + ext)
                : join(parentDir(e.path), baseName(e) + "-cast-" + n + "." + ext);
    }

    // ---------- legacy central layout (read fallback only) ----------

    /** Stable legacy key for a share-relative path (no leading slash). */
    public static String keyFor(String sharePath) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((sharePath == null ? "" : sharePath).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            return Integer.toHexString((sharePath == null ? "" : sharePath).hashCode());
        }
    }

    public static String legacyMetadataFile(String sharePath) {
        return ROOT + "/metadata/" + keyFor(sharePath) + ".json";
    }

    /** Sidecar files are hidden from the poster wall/grid. */
    public static boolean isSidecarFile(String name) {
        if (name == null || name.isEmpty()) return false;
        String n = name.toLowerCase(Locale.ROOT);
        if (n.contains(".tmp-")) return true;
        if (n.endsWith(".atlas.json") || n.equals("studio.json")) return true;
        if (!Parser.isImage(name)) return false;
        String base = Parser.stripExt(n);
        if (base.equals("poster") || base.equals("backdrop") || base.equals("banner")
                || base.equals("logo") || base.equals("studio-logo")
                || base.equals("studio-poster") || base.equals("studio-banner")
                || base.equals("cover") || base.equals("folder")
                || base.equals("folder-thumbnail")) return true;
        return base.matches(".*-(poster|backdrop|banner|logo|studio-logo|thumbnail|cover)$")
                || base.matches("(gallery|cast|performer)-\\d+")
                || base.matches(".*-(gallery|cast|performer)-\\d+$");
    }

    /** Image extension from a URL/content type, defaulting to jpg. */
    public static String imageExt(String url, String contentType) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (ct.contains("png")) return "png";
        if (ct.contains("webp")) return "webp";
        if (ct.contains("gif")) return "gif";
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        if (u.endsWith(".png")) return "png";
        if (u.endsWith(".webp")) return "webp";
        if (u.endsWith(".gif")) return "gif";
        return "jpg";
    }

    private static String extOf(String file) {
        String ext = Parser.ext(file == null ? "" : file);
        return ext.isEmpty() ? "jpg" : ext;
    }

    // ---------- load (sidecar first, legacy fallback + migration) ----------

    /**
     * Load saved metadata for an entry from the share. Fills e.meta,
     * artwork file fields, e.resumeMs and the loaded/fetched flags.
     * Sidecar JSON beside the content wins; legacy .atlas-media/ JSON is
     * the fallback and is migrated (copied) to sidecars. Returns true if
     * a JSON file existed on the share.
     */
    public static boolean load(Smb smb, Smb.Entry e) {
        if (smb == null || e == null || e.shareMetaLoaded) return e != null && e.shareMetaLoaded;
        e.shareMetaLoaded = true;
        try {
            String sidecar = metadataFile(e);
            if (smb.existsUrl(smb.shareUrl(sidecar))) {
                applyJson(e, readJson(smb, sidecar));
                probeSidecarArt(smb, e);
                return true;
            }
            String legacy = legacyMetadataFile(e.path);
            if (smb.existsUrl(smb.shareUrl(legacy))) {
                applyJson(e, readJson(smb, legacy));
                migrateLegacyToSidecars(smb, e); // copy art + write sidecar JSON
                probeSidecarArt(smb, e);
                return true;
            }
            // No JSON yet: artwork the user/app already placed beside the
            // content (poster.jpg, Film-poster.jpg…) still counts.
            probeSidecarArt(smb, e);
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    private static JSONObject readJson(Smb smb, String rel) throws Exception {
        byte[] data = smb.readBytes(smb.shareUrl(rel), MAX_JSON);
        return new JSONObject(new String(data, StandardCharsets.UTF_8));
    }

    private static void applyJson(Smb.Entry e, JSONObject o) {
        e.meta = Meta.infoFromJson(o.optJSONObject("meta"));
        e.shareImageFile = o.optString("imageFile", "");
        e.shareBackdropFile = o.optString("backdropFile", "");
        e.sharePerformerFiles = strings(o.optJSONArray("performerFiles"));
        e.shareBannerFile = o.optString("bannerFile", "");
        e.shareLogoFile = o.optString("logoFile", "");
        e.shareStudioLogoFile = o.optString("studioLogoFile", "");
        e.shareGalleryFiles = strings(o.optJSONArray("galleryFiles"));
        e.resumeMs = o.optLong("resumeMs", 0);
        e.shareMetaFetched = o.optBoolean("metadataFetched", false);
        // Embedded tags saved last time win over filename guesses.
        JSONObject parsed = o.optJSONObject("parsed");
        if (parsed != null && e.parsed != null) {
            if (e.parsed.artist.isEmpty()) e.parsed.artist = parsed.optString("artist", "");
            if (e.parsed.album.isEmpty()) e.parsed.album = parsed.optString("album", "");
        }
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    /** Fill empty artwork fields from sidecar pictures already on disk. */
    private static void probeSidecarArt(Smb smb, Smb.Entry e) {
        if (e.shareImageFile.isEmpty())
            e.shareImageFile = firstExisting(smb, e, false);
        if (e.shareBackdropFile.isEmpty())
            e.shareBackdropFile = firstExistingKind(smb, backdropFile(e, "jpg"),
                    backdropFile(e, "png"), backdropFile(e, "webp"));
        if (e.shareBannerFile.isEmpty())
            e.shareBannerFile = firstExistingKind(smb, bannerFile(e, "jpg"),
                    bannerFile(e, "png"), bannerFile(e, "webp"));
        if (e.shareLogoFile.isEmpty())
            e.shareLogoFile = firstExistingKind(smb, logoFile(e, "png"),
                    logoFile(e, "jpg"), logoFile(e, "webp"));
        if (e.shareStudioLogoFile.isEmpty())
            e.shareStudioLogoFile = firstExistingKind(smb, studioLogoFile(e, "png"),
                    studioLogoFile(e, "jpg"), studioLogoFile(e, "webp"));
    }

    private static String firstExisting(Smb smb, Smb.Entry e, boolean thumbnail) {
        String[] exts = {"jpg", "png", "webp"};
        for (String ext : exts) {
            String rel = artFile(e, thumbnail, ext);
            if (smb.existsUrl(smb.shareUrl(rel))) return rel;
        }
        if (e.dir) { // user-placed folder art names
            for (String n : new String[]{"cover.jpg", "folder.jpg", "front.jpg"}) {
                String rel = join(e.path, n);
                if (smb.existsUrl(smb.shareUrl(rel))) return rel;
            }
        }
        return "";
    }

    private static String firstExistingKind(Smb smb, String... candidates) {
        for (String rel : candidates)
            if (rel != null && !rel.isEmpty() && smb.existsUrl(smb.shareUrl(rel))) return rel;
        return "";
    }

    /** Copy legacy central artwork beside the content, then write the
     *  sidecar JSON. Read-only share: legacy fields stay for the session. */
    private static void migrateLegacyToSidecars(Smb smb, Smb.Entry e) {
        e.shareImageFile = migrateOne(smb, e.shareImageFile,
                artFile(e, e.shareImageFile.contains("/thumbnails/"), extOf(e.shareImageFile)));
        e.shareBackdropFile = migrateOne(smb, e.shareBackdropFile,
                backdropFile(e, extOf(e.shareBackdropFile)));
        e.shareBannerFile = migrateOne(smb, e.shareBannerFile,
                bannerFile(e, extOf(e.shareBannerFile)));
        e.shareLogoFile = migrateOne(smb, e.shareLogoFile,
                logoFile(e, extOf(e.shareLogoFile)));
        e.shareStudioLogoFile = migrateOne(smb, e.shareStudioLogoFile,
                studioLogoFile(e, extOf(e.shareStudioLogoFile)));
        for (int i = 0; i < e.shareGalleryFiles.size(); i++)
            e.shareGalleryFiles.set(i, migrateOne(smb, e.shareGalleryFiles.get(i),
                    galleryFile(e, i, extOf(e.shareGalleryFiles.get(i)))));
        for (int i = 0; i < e.sharePerformerFiles.size(); i++)
            e.sharePerformerFiles.set(i, migrateOne(smb, e.sharePerformerFiles.get(i),
                    performerFile(e, i, extOf(e.sharePerformerFiles.get(i)))));
        save(smb, e); // sidecar JSON; failure = read-only, legacy still readable
    }

    private static String migrateOne(Smb smb, String legacyRel, String sidecarRel) {
        if (legacyRel == null || legacyRel.isEmpty()) return "";
        if (legacyRel.equals(sidecarRel)) return legacyRel;
        try {
            if (smb.existsUrl(smb.shareUrl(sidecarRel))) return sidecarRel;
            byte[] data = loadImage(smb, legacyRel);
            if (data != null && saveImage(smb, sidecarRel, data)) return sidecarRel;
        } catch (Exception ignored) {}
        return legacyRel; // keep showing the legacy copy this session
    }

    /** Saved artwork bytes from the share, or null if none saved yet. */
    public static byte[] loadImage(Smb smb, String relFile) {
        if (smb == null || relFile == null || relFile.isEmpty()) return null;
        try {
            if (!smb.existsUrl(smb.shareUrl(relFile))) return null;
            return smb.readBytes(smb.shareUrl(relFile), MAX_IMAGE);
        } catch (Exception ex) {
            return null;
        }
    }

    // ---------- save (sidecar only) ----------

    /**
     * Save an entry's metadata JSON beside the content (studio.json in a
     * studio folder, folder.atlas.json in a folder, <name>.atlas.json
     * beside a file). Adult scenes also refresh studio.json in their
     * studio folder. Returns false when the share is read-only /
     * unreachable — nothing falls back to the device or .atlas-media/.
     */
    public static boolean save(Smb smb, Smb.Entry e) {
        if (smb == null || e == null) return false;
        synchronized (WRITE_LOCK) {
            try {
                JSONObject o = new JSONObject();
                o.put("schema", 3);
                o.put("app", "Atlas Media");
                o.put("layout", "sidecar");
                o.put("path", e.path);
                o.put("name", e.name);
                o.put("dir", e.dir);
                o.put("size", e.size);
                o.put("modified", e.modified);
                o.put("kind", e.parsed == null ? "" : e.parsed.kind.name());
                JSONObject parsed = new JSONObject();
                if (e.parsed != null) {
                    parsed.put("title", e.parsed.title);
                    parsed.put("year", e.parsed.year);
                    parsed.put("artist", e.parsed.artist);
                    parsed.put("album", e.parsed.album);
                    parsed.put("season", e.parsed.season);
                    parsed.put("episode", e.parsed.episode);
                }
                o.put("parsed", parsed);
                o.put("meta", Meta.infoToJson(e.meta));
                o.put("metadataFetched", e.shareMetaFetched);
                o.put("imageFile", e.shareImageFile);
                o.put("backdropFile", e.shareBackdropFile);
                o.put("performerFiles", new JSONArray(e.sharePerformerFiles));
                o.put("bannerFile", e.shareBannerFile);
                o.put("logoFile", e.shareLogoFile);
                o.put("studioLogoFile", e.shareStudioLogoFile);
                o.put("galleryFiles", new JSONArray(e.shareGalleryFiles));
                o.put("resumeMs", e.resumeMs);
                String studio = studioDirFor(e);
                if (!studio.isEmpty()) o.put("studioDir", studio);
                o.put("savedAt", System.currentTimeMillis());
                smb.writeShareBytes(metadataFile(e),
                        o.toString(2).getBytes(StandardCharsets.UTF_8));
                if (!studio.isEmpty() && !isStudioFolder(e)) saveStudioJson(smb, e, studio);
                return true;
            } catch (Exception ex) {
                return false;
            }
        }
    }

    /** Merge studio text/logo/banner into <Studio>/studio.json without
     *  clobbering a full studio-folder metadata file already there. */
    private static void saveStudioJson(Smb smb, Smb.Entry e, String studioDir) {
        try {
            String rel = join(studioDir, "studio.json");
            JSONObject o = new JSONObject();
            if (smb.existsUrl(smb.shareUrl(rel))) {
                try { o = readJson(smb, rel); } catch (Exception ignored) {}
            }
            String folderName = studioDir.substring(studioDir.lastIndexOf('/') + 1);
            o.put("schema", Math.max(3, o.optInt("schema", 3)));
            o.put("app", "Atlas Media");
            o.put("layout", "sidecar");
            o.put("studioDir", studioDir);
            o.put("studio", e.meta != null && !e.meta.studio.isEmpty()
                    ? e.meta.studio : folderName);
            if (e.meta != null && !e.meta.network.isEmpty()) o.put("network", e.meta.network);
            if (!e.shareStudioLogoFile.isEmpty()) o.put("studioLogoFile", e.shareStudioLogoFile);
            if (!e.shareBannerFile.isEmpty() && o.optString("bannerFile", "").isEmpty())
                o.put("bannerFile", e.shareBannerFile);
            if (e.meta != null && !e.meta.source.isEmpty()) o.put("source", e.meta.source);
            o.put("savedAt", System.currentTimeMillis());
            smb.writeShareBytes(rel, o.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // Scene sidecar already saved; studio.json refresh is best-effort.
        }
    }

    /** True for the legacy central layout — read-only, never written/created. */
    public static boolean isLegacyCentralPath(String relFile) {
        if (relFile == null) return false;
        String rel = relFile.replaceAll("^/+", "");
        return rel.equals(ROOT) || rel.startsWith(ROOT + "/");
    }

    /** Save downloaded/extracted artwork bytes beside the content, into its
     *  existing folder only. False = read-only / folder missing. */
    public static boolean saveImage(Smb smb, String relFile, byte[] data) {
        if (smb == null || relFile == null || relFile.isEmpty() || data == null || data.length == 0)
            return false;
        if (isLegacyCentralPath(relFile)) return false; // never create .atlas-media/
        synchronized (WRITE_LOCK) {
            try {
                smb.writeShareBytes(relFile, data);
                return true;
            } catch (Exception ex) {
                return false;
            }
        }
    }
}
