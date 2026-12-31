package com.superdrizzle.atlasmedia;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.OutputStream;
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
 *  - Adult: optional personal ThePornDB / StashDB API keys (poster/title/year/
 *    performers/performer images; publisher keys cannot be embedded), else the
 *    keyless public Eporner API v2 search (title/keywords/rating/thumbnail).
 *    Poster/title UI only.
 */
public final class Meta {
    private Meta() {}

    public static final class Info {
        public String title = "", year = "", overview = "", posterUrl = "", backdropUrl = "",
                genres = "", rating = "", source = "", extra = "";
        public java.util.List<String> performerImageUrls = new java.util.ArrayList<>();
        public boolean found() { return !posterUrl.isEmpty() || !overview.isEmpty(); }
    }

    public static final class Keys {
        public String tmdb = "", omdb = "", theporndb = "", stashdb = "";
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
                case ADULT: {
                    if (keys != null && !keys.theporndb.isEmpty()) {
                        Info i = thePornDb(p, keys.theporndb);
                        if (i.found()) return i;
                    }
                    if (keys != null && !keys.stashdb.isEmpty()) {
                        Info i = stashDb(p, keys.stashdb);
                        if (i.found()) return i;
                    }
                    return eporner(p); // keyless public fallback
                }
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
            for (int i = 0; i < perf.length(); i++) {
                JSONObject pr = perf.optJSONObject(i);
                if (pr == null) continue;
                String img = pr.optString("image", pr.optString("poster", ""));
                JSONObject inner = pr.optJSONObject("performer");
                if (img.isEmpty() && inner != null) img = inner.optString("image", "");
                if (!img.isEmpty()) inf.performerImageUrls.add(img);
            }
        }
        inf.source = "ThePornDB";
        return inf;
    }

    // ---- adult: keyless Eporner + personal-key StashDB ----

    /** Eporner API v2 (public, no key): search by parsed title. Best token-overlap
     *  match wins; weak matches are rejected so wrong posters are not saved. */
    private static Info eporner(Parser.Parsed p) throws Exception {
        if (p.title == null || p.title.trim().isEmpty()) return new Info();
        String u = "https://eporner.pornplanet.net/api/v2/video/search/?query=" + enc(p.title)
                + "&per_page=10&page=1&order=most-popular&thumbs=all&thumbsize=big"
                + "&fields=pornstars,categories&format=json";
        JSONObject root = getJson(u, "AtlasMedia/1.0.2 (https://github.com/Superdrizzle/atlas-media)");
        return parseEporner(root, p);
    }

    static Info parseEporner(JSONObject root, Parser.Parsed p) {
        Info best = new Info();
        double bestScore = 0;
        JSONArray vids = root == null ? null : root.optJSONArray("videos");
        if (vids == null) return best;
        for (int i = 0; i < vids.length(); i++) {
            JSONObject o = vids.optJSONObject(i);
            if (o == null) continue;
            double score = titleScore(p.title, o.optString("title", ""));
            if (score <= bestScore) continue;
            Info inf = new Info();
            inf.title = o.optString("title", "");
            String added = o.optString("added", "");
            inf.year = !p.year.isEmpty() ? p.year : (added.length() >= 4 ? added.substring(0, 4) : "");
            inf.genres = joinNames(o.optJSONArray("pornstars"));
            if (inf.genres.isEmpty()) inf.genres = o.optString("keywords", "");
            inf.extra = joinNames(o.optJSONArray("categories"));
            inf.rating = o.optString("rate", "");
            JSONObject thumb = o.optJSONObject("default_thumb");
            if (thumb != null) inf.posterUrl = thumb.optString("src", "");
            JSONArray thumbs = o.optJSONArray("thumbs");
            if (thumbs != null && thumbs.length() > 1) {
                JSONObject t2 = thumbs.optJSONObject(1);
                if (t2 != null) inf.backdropUrl = t2.optString("src", "");
            }
            inf.source = "Eporner";
            best = inf; bestScore = score;
        }
        // Require a real match: at least half the filename title tokens present.
        return bestScore >= 0.5 ? best : new Info();
    }

    static double titleScore(String want, String got) {
        java.util.Set<String> w = tokens(want), g = tokens(got);
        if (w.isEmpty() || g.isEmpty()) return 0;
        int hit = 0;
        for (String t : w) if (g.contains(t)) hit++;
        return (double) hit / w.size();
    }
    private static java.util.Set<String> tokens(String s) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (s == null) return out;
        for (String t : s.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+"))
            if (t.length() > 2) out.add(t);
        return out;
    }
    private static String joinNames(JSONArray a) {
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(6, a.length()); i++) {
            String n = a.optString(i, "");
            if (n.isEmpty()) { JSONObject o = a.optJSONObject(i); if (o != null) n = o.optString("name", ""); }
            if (n.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(n);
        }
        return sb.toString();
    }

    /** StashDB GraphQL (personal ApiKey header). */
    private static Info stashDb(Parser.Parsed p, String key) throws Exception {
        String q = "query($term:String!){searchScene(term:$term){id title details release_date "
                + "images{url} studio{name} tags{name} "
                + "performers{performer{name images{url}}}}}";
        JSONObject root = graphql("https://stashdb.org/graphql", key, q, p.title);
        Info inf = parseStashDb(root);
        if (!inf.found()) { // schema-drift fallback: core fields only
            String q2 = "query($term:String!){searchScene(term:$term){id title details release_date images{url} studio{name}}}";
            inf = parseStashDb(graphql("https://stashdb.org/graphql", key, q2, p.title));
        }
        return inf;
    }

    static Info parseStashDb(JSONObject root) {
        Info inf = new Info();
        JSONObject data = root == null ? null : root.optJSONObject("data");
        JSONArray scenes = data == null ? null : data.optJSONArray("searchScene");
        if (scenes == null || scenes.length() == 0) return inf;
        JSONObject o = scenes.optJSONObject(0);
        if (o == null) return inf;
        inf.title = o.optString("title", "");
        String date = o.optString("release_date", "");
        inf.year = date.length() >= 4 ? date.substring(0, 4) : "";
        inf.overview = o.optString("details", "");
        JSONArray imgs = o.optJSONArray("images");
        if (imgs != null && imgs.length() > 0) {
            inf.posterUrl = imgs.optJSONObject(0) == null ? "" : imgs.optJSONObject(0).optString("url", "");
            if (imgs.length() > 1 && imgs.optJSONObject(1) != null)
                inf.backdropUrl = imgs.optJSONObject(1).optString("url", "");
        }
        JSONObject studio = o.optJSONObject("studio");
        if (studio != null) inf.extra = studio.optString("name", "");
        JSONArray perf = o.optJSONArray("performers");
        if (perf != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < perf.length(); i++) {
                JSONObject ap = perf.optJSONObject(i);
                JSONObject pr = ap == null ? null : ap.optJSONObject("performer");
                if (pr == null) pr = ap;
                if (pr == null) continue;
                String n = pr.optString("name", "");
                if (!n.isEmpty()) { if (sb.length() > 0) sb.append(", "); sb.append(n); }
                JSONArray pi = pr.optJSONArray("images");
                if (pi != null && pi.length() > 0 && pi.optJSONObject(0) != null) {
                    String img = pi.optJSONObject(0).optString("url", "");
                    if (!img.isEmpty()) inf.performerImageUrls.add(img);
                }
            }
            inf.genres = sb.toString();
        }
        if (inf.genres.isEmpty()) inf.genres = joinNames(o.optJSONArray("tags"));
        inf.source = "StashDB";
        return inf;
    }

    private static JSONObject graphql(String url, String key, String query, String term) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("ApiKey", key.trim());
        c.setRequestProperty("Authorization", "Bearer " + key.trim());
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("User-Agent", "AtlasMedia/1.0.2");
        JSONObject body = new JSONObject();
        body.put("query", query);
        body.put("variables", new JSONObject().put("term", term == null ? "" : term));
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (c.getResponseCode() != 200) return new JSONObject();
        return new JSONObject(readAll(c));
    }

    /** Test a personal adult DB key. Returns a human result, never the key. */
    public static String testAdultKey(String service, String key) {
        if (key == null || key.trim().isEmpty()) return service + ": enter a key first.";
        try {
            if ("StashDB".equals(service)) {
                JSONObject r = graphql("https://stashdb.org/graphql", key,
                        "query($term:String!){searchScene(term:$term){id}}", "test");
                if (r.has("data") && !r.isNull("data")) return "StashDB key works ✓";
                return "StashDB key rejected — check the key from your stashdb.org profile.";
            }
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://api.theporndb.net/scenes?parse=test&limit=1").openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(15000);
            c.setRequestProperty("Authorization", "Bearer " + key.trim());
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "AtlasMedia/1.0.2");
            int code = c.getResponseCode();
            if (code == 200) return "ThePornDB key works ✓";
            return "ThePornDB key rejected (HTTP " + code + ") — check theporndb.net → API tokens.";
        } catch (Exception e) {
            return service + " test failed: " + e.getMessage();
        }
    }

    // ---- JSON (saved on the SMB share by ShareMeta, never on device) ----

    public static JSONObject infoToJson(Info i) throws Exception {
        JSONObject o = new JSONObject();
        if (i == null) return o;
        o.put("title", i.title); o.put("year", i.year); o.put("overview", i.overview);
        o.put("posterUrl", i.posterUrl); o.put("backdropUrl", i.backdropUrl);
        o.put("genres", i.genres); o.put("rating", i.rating);
        o.put("source", i.source); o.put("extra", i.extra);
        o.put("performerImageUrls", new JSONArray(i.performerImageUrls));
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
        JSONArray pu = o.optJSONArray("performerImageUrls");
        if (pu != null) for (int j = 0; j < pu.length(); j++) i.performerImageUrls.add(pu.optString(j));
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
