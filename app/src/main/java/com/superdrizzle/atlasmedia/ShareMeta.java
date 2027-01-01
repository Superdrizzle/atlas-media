package com.superdrizzle.atlasmedia;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * All metadata lives on the SMB share, never on the device.
 *
 * Layout at the share root (hidden from the poster wall — dot-folders are skipped):
 *   .atlas-media/
 *     metadata/    <key>.json   one JSON per item/folder (title/year/overview/genres/
 *                               rating/source, parsed filename, resume position,
 *                               and the artwork filenames below)
 *     posters/     <key>.jpg    downloaded movie/TV/adult posters
 *     backdrops/   <key>.jpg    downloaded backdrops where the source provides one
 *     album-art/   <key>.jpg    downloaded or embedded music cover art
 *     thumbnails/  <key>.jpg    photo thumbnails, video frames, folder collages
 *     performers/  <key>-<n>.jpg cast/performer headshots
 *     banners/     <key>.jpg    banner artwork
 *     logos/       <key>.png    title logos
 *     studio-logos/<key>.png    studio/network logos (card icon/badge)
 *     gallery/     <key>-<n>.jpg screenshots/stills/extra posters/backdrops/booklet art
 *
 * <key> is the SHA-256 of the share-relative path, so it is stable across
 * devices/hosts and safe for any filename. Adult items use exactly the same
 * layout. The device keeps only a transient in-memory bitmap cache.
 *
 * All calls are blocking SMB I/O — run off the UI thread. Writes are
 * serialized and go through a temp file + rename (see Smb.writeShareBytes).
 * A read-only share makes save() return false; callers surface one clear
 * message and keep showing posters for the session only.
 */
public final class ShareMeta {
    private ShareMeta() {}

    public static final String ROOT = ".atlas-media";
    private static final Object WRITE_LOCK = new Object();
    private static final int MAX_JSON = 1024 * 1024;
    private static final int MAX_IMAGE = 24 * 1024 * 1024;

    /** Stable key for a share-relative path (no leading slash). */
    public static String keyFor(String sharePath) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((sharePath == null ? "" : sharePath).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((sharePath == null ? "" : sharePath).hashCode());
        }
    }

    public static String metadataFile(String sharePath) {
        return ROOT + "/metadata/" + keyFor(sharePath) + ".json";
    }

    /** Artwork folder for an item: music art, thumbnails, otherwise posters. */
    public static String artDir(Smb.Entry e, boolean thumbnail) {
        if (thumbnail) return ROOT + "/thumbnails";
        if (e != null && e.parsed != null && e.parsed.kind == Parser.Kind.MUSIC)
            return ROOT + "/album-art";
        return ROOT + "/posters";
    }

    public static String artFile(Smb.Entry e, boolean thumbnail, String ext) {
        return artDir(e, thumbnail) + "/" + keyFor(e.path) + "." + ext;
    }

    public static String performerFile(Smb.Entry e, int index, String ext) {
        return ROOT + "/performers/" + keyFor(e.path) + "-" + index + "." + ext;
    }

    public static String backdropFile(Smb.Entry e, String ext) {
        return ROOT + "/backdrops/" + keyFor(e.path) + "." + ext;
    }
    public static String bannerFile(Smb.Entry e, String ext) {
        return ROOT + "/banners/" + keyFor(e.path) + "." + ext;
    }
    public static String logoFile(Smb.Entry e, String ext) {
        return ROOT + "/logos/" + keyFor(e.path) + "." + ext;
    }
    public static String studioLogoFile(Smb.Entry e, String ext) {
        return ROOT + "/studio-logos/" + keyFor(e.path) + "." + ext;
    }
    public static String galleryFile(Smb.Entry e, int index, String ext) {
        return ROOT + "/gallery/" + keyFor(e.path) + "-" + index + "." + ext;
    }

    /** Image extension from a URL/content type, defaulting to jpg. */
    public static String imageExt(String url, String contentType) {
        String ct = contentType == null ? "" : contentType.toLowerCase();
        if (ct.contains("png")) return "png";
        if (ct.contains("webp")) return "webp";
        if (ct.contains("gif")) return "gif";
        String u = url == null ? "" : url.toLowerCase();
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        if (u.endsWith(".png")) return "png";
        if (u.endsWith(".webp")) return "webp";
        if (u.endsWith(".gif")) return "gif";
        return "jpg";
    }

    /**
     * Load saved metadata for an entry from the share. Fills e.meta,
     * e.shareImageFile / e.shareBackdropFile, e.resumeMs and the loaded/
     * fetched flags. Returns true if a JSON file existed on the share.
     */
    public static boolean load(Smb smb, Smb.Entry e) {
        if (smb == null || e == null || e.shareMetaLoaded) return e != null && e.shareMetaLoaded;
        e.shareMetaLoaded = true;
        try {
            String rel = metadataFile(e.path);
            if (!smb.existsUrl(smb.shareUrl(rel))) return false;
            byte[] data = smb.readBytes(smb.shareUrl(rel), MAX_JSON);
            JSONObject o = new JSONObject(new String(data, StandardCharsets.UTF_8));
            e.meta = Meta.infoFromJson(o.optJSONObject("meta"));
            e.shareImageFile = o.optString("imageFile", "");
            e.shareBackdropFile = o.optString("backdropFile", "");
            e.sharePerformerFiles = new java.util.ArrayList<>();
            org.json.JSONArray pf = o.optJSONArray("performerFiles");
            if (pf != null) for (int i = 0; i < pf.length(); i++) e.sharePerformerFiles.add(pf.optString(i));
            e.shareBannerFile = o.optString("bannerFile", "");
            e.shareLogoFile = o.optString("logoFile", "");
            e.shareStudioLogoFile = o.optString("studioLogoFile", "");
            e.shareGalleryFiles = new java.util.ArrayList<>();
            org.json.JSONArray gf = o.optJSONArray("galleryFiles");
            if (gf != null) for (int i = 0; i < gf.length(); i++) e.shareGalleryFiles.add(gf.optString(i));
            e.resumeMs = o.optLong("resumeMs", 0);
            e.shareMetaFetched = o.optBoolean("metadataFetched", false);
            // Embedded tags saved last time win over filename guesses.
            JSONObject parsed = o.optJSONObject("parsed");
            if (parsed != null && e.parsed != null) {
                if (e.parsed.artist.isEmpty()) e.parsed.artist = parsed.optString("artist", "");
                if (e.parsed.album.isEmpty()) e.parsed.album = parsed.optString("album", "");
            }
            return true;
        } catch (Exception ex) {
            return false;
        }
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

    /**
     * Save an entry's metadata JSON to the share. Returns false when the
     * share is read-only / unreachable — nothing falls back to the device.
     */
    public static boolean save(Smb smb, Smb.Entry e) {
        if (smb == null || e == null) return false;
        synchronized (WRITE_LOCK) {
            try {
                JSONObject o = new JSONObject();
                o.put("schema", 2);
                o.put("app", "Atlas Media");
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
                o.put("performerFiles", new org.json.JSONArray(e.sharePerformerFiles));
                o.put("bannerFile", e.shareBannerFile);
                o.put("logoFile", e.shareLogoFile);
                o.put("studioLogoFile", e.shareStudioLogoFile);
                o.put("galleryFiles", new org.json.JSONArray(e.shareGalleryFiles));
                o.put("resumeMs", e.resumeMs);
                o.put("savedAt", System.currentTimeMillis());
                smb.writeShareBytes(metadataFile(e.path),
                        o.toString(2).getBytes(StandardCharsets.UTF_8));
                return true;
            } catch (Exception ex) {
                return false;
            }
        }
    }

    /** Save downloaded/extracted artwork bytes to the share. False = read-only. */
    public static boolean saveImage(Smb smb, String relFile, byte[] data) {
        if (smb == null || relFile == null || relFile.isEmpty() || data == null || data.length == 0)
            return false;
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
