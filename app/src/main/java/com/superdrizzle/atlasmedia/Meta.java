package com.superdrizzle.atlasmedia;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Internet metadata, no key required by default:
 *  - Movies: iTunes Search API (poster, year, genre, synopsis) + optional TMDB / OMDb key
 *  - TV: TVMaze (poster, rating, genres, summary) + optional TMDB key
 *  - Music: iTunes Search + MusicBrainz / Cover Art Archive (album art)
 *  - Adult: optional ThePornDB API key (poster/title/year/performers) — without a key,
 *    embedded tags + filename parsing only. Poster/title UI only, nothing explicit.
 */
public final class Meta {
    private Meta() {}

    public static final class Info {
        public String title = "", year = "", overview = "", posterUrl = "", backdropUrl = "",
                genres = "", rating = "", source = "", extra = "";
        public boolean found() { return !posterUrl.isEmpty() || !overview.isEmpty(); }
    }

    public static final class Keys {
        public String tmdb = "", omdb = "", theporndb = "";
    }

    public static Info fetch(Parser.Parsed p, Keys keys) {
        try {
            switch (p.kind) {
                case TV: {
                    Info i = tvMaze(p);
                    if (!i.found() && keys != null && !keys.tmdb.isEmpty()) i = tmdb(p, keys.tmdb, true);
                    if (!i.found()) i = itunes(p, "tvShow");
                    return i;
                }
                case MUSIC: return music(p);
                case ADULT:
                    if (keys != null && !keys.theporndb.isEmpty()) {
                        Info i = thePornDb(p, keys.theporndb);
                        if (i.found()) return i;
                    }
                    return new Info();
                case MOVIE:
                case FOLDER:
                default: {
                    if (keys != null && !keys.tmdb.isEmpty()) {
                        Info i = tmdb(p, keys.tmdb, false);
                        if (i.found()) return i;
                    }
                    Info i = itunes(p, "movie");
                    if (!i.found() && keys != null && !keys.omdb.isEmpty()) i = omdb(p, keys.omdb);
                    return i;
                }
            }
        } catch (Exception e) {
            return new Info();
        }
    }

    // ---- sources ----

    private static Info itunes(Parser.Parsed p, String media) throws Exception {
        String term = (p.kind == Parser.Kind.MUSIC && !p.artist.isEmpty())
                ? p.artist + " " + (p.album.isEmpty() ? p.title : p.album) : p.title;
        String u = "https://itunes.apple.com/search?limit=5&media=" + media
                + "&term=" + enc(term);
        JSONObject root = getJson(u, null);
        JSONArray r = root.optJSONArray("results");
        Info best = new Info();
        if (r == null) return best;
        for (int i = 0; i < r.length(); i++) {
            JSONObject o = r.getJSONObject(i);
            String name = o.optString("trackName", o.optString("collectionName", ""));
            String date = o.optString("releaseDate", "");
            String yr = date.length() >= 4 ? date.substring(0, 4) : "";
            if (!p.year.isEmpty() && !yr.isEmpty() && !p.year.equals(yr) && i < r.length() - 1) continue;
            Info inf = new Info();
            inf.title = name;
            inf.year = yr;
            inf.genres = o.optString("primaryGenreName", "");
            inf.overview = o.optString("longDescription", o.optString("shortDescription", ""));
            inf.extra = o.optString("artistName", "");
            String art = o.optString("artworkUrl100", "");
            inf.posterUrl = art.replace("100x100bb", "600x600bb").replace("100x100", "600x600");
            inf.source = "iTunes";
            best = inf;
            break;
        }
        return best;
    }

    private static Info tvMaze(Parser.Parsed p) throws Exception {
        String u = "https://api.tvmaze.com/singlesearch/shows?q=" + enc(p.title);
        JSONObject o = getJson(u, null);
        Info inf = new Info();
        if (o.length() == 0) return inf;
        inf.title = o.optString("name", "");
        String prem = o.optString("premiered", "");
        inf.year = prem.length() >= 4 ? prem.substring(0, 4) : "";
        inf.overview = stripHtml(o.optString("summary", ""));
        JSONArray g = o.optJSONArray("genres");
        if (g != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < g.length(); i++) { if (i > 0) sb.append(" · "); sb.append(g.optString(i)); }
            inf.genres = sb.toString();
        }
        JSONObject rating = o.optJSONObject("rating");
        if (rating != null && !rating.isNull("average")) inf.rating = String.valueOf(rating.optDouble("average"));
        JSONObject img = o.optJSONObject("image");
        if (img != null) inf.posterUrl = img.optString("original", img.optString("medium", ""));
        inf.source = "TVMaze";
        return inf;
    }

    private static Info music(Parser.Parsed p) throws Exception {
        Info i = itunes(p, "music");
        if (!i.posterUrl.isEmpty()) return i;
        // MusicBrainz release search -> Cover Art Archive front cover
        String q = "release:" + (p.album.isEmpty() ? p.title : p.album)
                + (p.artist.isEmpty() ? "" : " AND artist:" + p.artist);
        String u = "https://musicbrainz.org/ws/2/release/?fmt=json&limit=3&query=" + enc(q);
        JSONObject root = getJson(u, "AtlasMedia/1.0 (https://github.com/Superdrizzle/atlas-media)");
        JSONArray rel = root.optJSONArray("releases");
        if (rel != null && rel.length() > 0) {
            JSONObject o = rel.getJSONObject(0);
            Info inf = new Info();
            inf.title = o.optString("title", p.title);
            String date = o.optString("date", "");
            inf.year = date.length() >= 4 ? date.substring(0, 4) : p.year;
            String mbid = o.optString("id", "");
            if (!mbid.isEmpty()) inf.posterUrl = "https://coverartarchive.org/release/" + mbid + "/front-500";
            inf.source = "MusicBrainz";
            return inf;
        }
        return i;
    }

    private static Info tmdb(Parser.Parsed p, String key, boolean tv) throws Exception {
        String u = "https://api.themoviedb.org/3/search/" + (tv ? "tv" : "movie")
                + "?api_key=" + enc(key) + "&query=" + enc(p.title)
                + (p.year.isEmpty() || tv ? "" : "&year=" + p.year);
        JSONObject root = getJson(u, null);
        JSONArray r = root.optJSONArray("results");
        Info inf = new Info();
        if (r == null || r.length() == 0) return inf;
        JSONObject o = r.getJSONObject(0);
        inf.title = o.optString(tv ? "name" : "title", "");
        String date = o.optString(tv ? "first_air_date" : "release_date", "");
        inf.year = date.length() >= 4 ? date.substring(0, 4) : "";
        inf.overview = o.optString("overview", "");
        if (!o.isNull("vote_average")) inf.rating = String.valueOf(o.optDouble("vote_average"));
        String poster = o.optString("poster_path", "");
        if (!poster.isEmpty() && !"null".equals(poster)) inf.posterUrl = "https://image.tmdb.org/t/p/w500" + poster;
        String backdrop = o.optString("backdrop_path", "");
        if (!backdrop.isEmpty() && !"null".equals(backdrop)) inf.backdropUrl = "https://image.tmdb.org/t/p/w1280" + backdrop;
        inf.source = "TMDB";
        return inf;
    }

    private static Info omdb(Parser.Parsed p, String key) throws Exception {
        String u = "https://www.omdbapi.com/?apikey=" + enc(key) + "&t=" + enc(p.title)
                + (p.year.isEmpty() ? "" : "&y=" + p.year);
        JSONObject o = getJson(u, null);
        Info inf = new Info();
        if (!"True".equals(o.optString("Response"))) return inf;
        inf.title = o.optString("Title", "");
        inf.year = o.optString("Year", "");
        inf.overview = o.optString("Plot", "");
        inf.genres = o.optString("Genre", "");
        inf.rating = o.optString("imdbRating", "");
        String poster = o.optString("Poster", "");
        if (!"N/A".equals(poster)) inf.posterUrl = poster;
        inf.source = "OMDb";
        return inf;
    }

    /** ThePornDB (api.theporndb.net) — user-supplied Bearer key. Poster/title/year only. */
    private static Info thePornDb(Parser.Parsed p, String key) throws Exception {
        String u = "https://api.theporndb.net/scenes?parse=" + enc(p.title) + "&limit=3";
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        c.setRequestProperty("Authorization", "Bearer " + key.trim());
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "AtlasMedia/1.0");
        Info inf = new Info();
        if (c.getResponseCode() != 200) return inf;
        JSONObject root = new JSONObject(readAll(c));
        JSONArray data = root.optJSONArray("data");
        if (data == null || data.length() == 0) return inf;
        JSONObject o = data.getJSONObject(0);
        inf.title = o.optString("title", "");
        String date = o.optString("date", "");
        inf.year = date.length() >= 4 ? date.substring(0, 4) : "";
        inf.overview = o.optString("description", "");
        inf.posterUrl = o.optString("image", o.optString("poster", ""));
        inf.backdropUrl = o.optString("background", o.optString("backdrop", ""));
        JSONObject site = o.optJSONObject("site");
        if (site != null) inf.extra = site.optString("name", "");
        JSONArray perf = o.optJSONArray("performers");
        if (perf != null && perf.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(4, perf.length()); i++) {
                JSONObject pr = perf.optJSONObject(i);
                if (pr == null) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(pr.optString("name", ""));
            }
            if (sb.length() > 0) inf.genres = sb.toString();
        }
        inf.source = "ThePornDB";
        return inf;
    }

    // ---- JSON (saved on the SMB share by ShareMeta, never on device) ----

    public static JSONObject infoToJson(Info i) throws Exception {
        JSONObject o = new JSONObject();
        if (i == null) return o;
        o.put("title", i.title); o.put("year", i.year); o.put("overview", i.overview);
        o.put("posterUrl", i.posterUrl); o.put("backdropUrl", i.backdropUrl);
        o.put("genres", i.genres); o.put("rating", i.rating);
        o.put("source", i.source); o.put("extra", i.extra);
        return o;
    }

    public static Info infoFromJson(JSONObject o) {
        Info i = new Info();
        if (o == null) return i;
        i.title = o.optString("title"); i.year = o.optString("year");
        i.overview = o.optString("overview"); i.posterUrl = o.optString("posterUrl");
        i.backdropUrl = o.optString("backdropUrl"); i.genres = o.optString("genres");
        i.rating = o.optString("rating"); i.source = o.optString("source");
        i.extra = o.optString("extra");
        return i;
    }

    // ---- http helpers ----

    static JSONObject getJson(String url, String userAgent) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", userAgent == null ? "AtlasMedia/1.0" : userAgent);
        c.setRequestProperty("Accept", "application/json");
        if (c.getResponseCode() != 200) return new JSONObject();
        return new JSONObject(readAll(c));
    }

    private static String readAll(HttpURLConnection c) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    static String stripHtml(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8.name());
    }
}
