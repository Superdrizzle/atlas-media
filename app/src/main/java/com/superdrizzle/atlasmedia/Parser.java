package com.superdrizzle.atlasmedia;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure filename parsing / classification. No Android deps so it is unit-testable. */
public final class Parser {
    private Parser() {}

    public enum Kind { FOLDER, MOVIE, TV, MUSIC, ADULT, PHOTO, OTHER }

    public static final class Parsed {
        public String title = "";
        public String year = "";
        public String artist = "";
        public String album = "";
        public int season = -1;
        public int episode = -1;
        public Kind kind = Kind.OTHER;
    }

    private static final String[] VIDEO = {"mkv","mp4","avi","mov","m4v","wmv","webm","mpg","mpeg","ts","m2ts","flv","3gp"};
    private static final String[] AUDIO = {"mp3","flac","m4a","aac","ogg","opus","wav","wma","aiff","alac"};
    private static final String[] IMAGE = {"jpg","jpeg","png","webp","gif","bmp","heic","avif"};

    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(19\\d{2}|20[0-3]\\d)(?!\\d)");
    private static final Pattern SXXEXX = Pattern.compile("(?i)\\bS(\\d{1,2})[ ._-]*E(\\d{1,3})\\b");
    private static final Pattern X_EP = Pattern.compile("(?i)\\b(\\d{1,2})x(\\d{1,3})\\b");
    private static final Pattern JUNK = Pattern.compile(
        "(?i)\\b(2160p|1080p|720p|480p|4k|uhd|hdr10\\+?|hdr|dolby[ ._-]?vision|dv|bluray|blu-ray|brrip|bdrip|webrip|web-dl|webdl|hdtv|dvdrip|remux|x264|x265|h264|h265|hevc|avc|av1|aac|ac3|dts|truehd|atmos|10bit|proper|repack|extended|unrated|directors[ ._-]?cut|theatrical|multi|subs?|dubbed|amzn|nf|dsnp|hmax|atvp|yts|rarbg|galaxyrg|etrg|fgt|evo|playweb|ntg|cmrg|flux|sigma|kogi|megusta|spooky|hdma|tigole|qxr|psa|joy|pahe|mkvcage|sample)\\b.*$");

    public static String ext(String name) {
        if (name == null) return "";
        int d = name.lastIndexOf('.');
        return d < 0 ? "" : name.substring(d + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isVideo(String name) { return in(ext(name), VIDEO); }
    public static boolean isAudio(String name) { return in(ext(name), AUDIO); }
    public static boolean isImage(String name) { return in(ext(name), IMAGE); }
    private static boolean in(String e, String[] a) { for (String s : a) if (s.equals(e)) return true; return false; }

    public static String stripExt(String name) {
        int d = name.lastIndexOf('.');
        return d > 0 ? name.substring(0, d) : name;
    }

    /** Clean a release-style name into a display/search title. */
    public static String cleanTitle(String raw) {
        String s = stripExt(raw == null ? "" : raw);
        s = s.replaceAll("(?i)\\[[^\\]]*\\]", " ");
        s = JUNK.matcher(s).replaceAll(" ");
        s = s.replaceAll("[._]+", " ").replaceAll("\\s+-\\s+", " - ");
        s = s.replaceAll("\\(\\s*\\)", " ").replaceAll("\\s+", " ").trim();
        s = s.replaceAll("[-–—:,]+$", "").trim();
        return s;
    }

    public static Parsed parse(String name, String parentPath, boolean adultEnabled) {
        Parsed p = new Parsed();
        String path = (parentPath == null ? "" : parentPath).toLowerCase(Locale.ROOT);
        String lower = (name == null ? "" : name).toLowerCase(Locale.ROOT);
        boolean adultPath = path.matches(".*\\b(adult|xxx|18\\+|nsfw|porn|erotic)\\b.*")
                || lower.matches(".*\\b(xxx|nsfw)\\b.*");

        if (isImage(name)) { p.kind = Kind.PHOTO; p.title = cleanTitle(name); return p; }
        if (isAudio(name)) {
            p.kind = Kind.MUSIC;
            String base = cleanTitle(name).replaceFirst("^\\d{1,3}[ ._-]+", "");
            String[] parts = base.split("\\s+-\\s+", 2);
            if (parts.length == 2) { p.artist = parts[0].trim(); p.title = parts[1].trim(); }
            else p.title = base;
            Matcher y = YEAR.matcher(name); if (y.find()) p.year = y.group(1);
            // Album guess from parent folder "Artist - Album (Year)" or "Album"
            String parent = parentPath == null ? "" : parentPath.replaceAll("/+$", "");
            int slash = parent.lastIndexOf('/');
            String folder = slash >= 0 ? parent.substring(slash + 1) : parent;
            if (!folder.isEmpty()) {
                String[] fp = cleanTitle(folder).split("\\s+-\\s+", 2);
                if (fp.length == 2) { if (p.artist.isEmpty()) p.artist = fp[0].trim(); p.album = fp[1].trim(); }
                else p.album = cleanTitle(folder);
                Matcher fy = YEAR.matcher(folder); if (fy.find()) { if (p.year.isEmpty()) p.year = fy.group(1); p.album = p.album.replace("(" + fy.group(1) + ")", "").replace(fy.group(1), "").replace("  ", " ").trim(); }
            }
            return p;
        }
        if (isVideo(name)) {
            Matcher se = SXXEXX.matcher(name);
            Matcher xe = X_EP.matcher(name);
            String cleaned = cleanTitle(name);
            Matcher y = YEAR.matcher(name);
            if (y.find()) p.year = y.group(1);
            if (se.find() || xe.find()) {
                Matcher m = se.reset().find() ? se : xe;
                p.kind = Kind.TV;
                p.season = Integer.parseInt(m.group(1));
                p.episode = Integer.parseInt(m.group(2));
                String before = name.substring(0, m.start());
                p.title = cleanTitle(before);
                if (p.title.isEmpty()) p.title = cleaned;
            } else {
                p.kind = (adultEnabled && adultPath) ? Kind.ADULT : Kind.MOVIE;
                String t = cleaned;
                if (!p.year.isEmpty()) t = t.replaceAll("\\(?\\b" + p.year + "\\b\\)?", " ").replaceAll("\\s+", " ").trim();
                p.title = t.isEmpty() ? cleaned : t;
            }
            if (adultEnabled && adultPath && p.kind == Kind.TV) p.kind = Kind.ADULT;
            return p;
        }
        p.title = cleanTitle(name);
        Matcher y = YEAR.matcher(name); if (y.find()) p.year = y.group(1);
        if (!p.year.isEmpty()) p.title = p.title.replaceAll("\\(?\\b" + p.year + "\\b\\)?", " ").replaceAll("\\s+", " ").trim();
        if (adultEnabled && adultPath) p.kind = Kind.ADULT;
        return p;
    }

    /** Folder kind guess from its name/path (for poster lookup). */
    public static Kind folderKind(String name, String parentPath, boolean adultEnabled) {
        String all = ((parentPath == null ? "" : parentPath) + "/" + (name == null ? "" : name)).toLowerCase(Locale.ROOT);
        if (adultEnabled && all.matches(".*\\b(adult|xxx|18\\+|nsfw|porn|erotic)\\b.*")) return Kind.ADULT;
        if (all.matches(".*\\b(music|albums?|songs?|mp3|flac)\\b.*")) return Kind.MUSIC;
        if (all.matches(".*\\b(tv|shows?|series|episodes?)\\b.*")) return Kind.TV;
        if (all.matches(".*\\b(photos?|pictures?|images?|camera)\\b.*")) return Kind.PHOTO;
        if (all.matches(".*\\b(movies?|films?|cinema)\\b.*")) return Kind.MOVIE;
        return Kind.FOLDER;
    }

    public static String kindLabel(Kind k) {
        switch (k) {
            case MOVIE: return "Movie";
            case TV: return "TV";
            case MUSIC: return "Music";
            case ADULT: return "Adult";
            case PHOTO: return "Photo";
            case FOLDER: return "Folder";
            default: return "File";
        }
    }
}
