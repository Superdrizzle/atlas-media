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
        // All promotional content the APIs offer (v1.0.3): every image kind
        // and text field, saved to the SMB share and shown in the UI.
        public String tagline = "", releaseDate = "", runtime = "", studio = "",
                network = "", cast = "", crew = "", tags = "", trailerUrl = "",
                logoUrl = "", bannerUrl = "", studioLogoUrl = "", contentRating = "";
        public java.util.List<String> galleryUrls = new java.util.ArrayList<>();      // screenshots/stills/extra posters/backdrops
        public java.util.List<String> castNames = new java.util.ArrayList<>();
        public java.util.List<String> castImageUrls = new java.util.ArrayList<>();    // cast/performer headshots
        public java.util.List<String> performerImageUrls = new java.util.ArrayList<>(); // legacy alias of castImageUrls
        public boolean found() { return !posterUrl.isEmpty() || !overview.isEmpty() || !galleryUrls.isEmpty(); }
        public void addGallery(String url) {
            if (url != null && !url.isEmpty() && !"null".equals(url)
                    && !url.equals(posterUrl) && !url.equals(backdropUrl)
                    && !galleryUrls.contains(url) && galleryUrls.size() < 24) galleryUrls.add(url);
        }
        public void addCast(String name, String imageUrl) {
            if (name != null && !name.isEmpty() && !castNames.contains(name) && castNames.size() < 20) {
                castNames.add(name);
                castImageUrls.add(imageUrl == null ? "" : imageUrl);
                if (performerImageUrls.size() < castImageUrls.size())
                    performerImageUrls.add(imageUrl == null ? "" : imageUrl);
            }
            if (cast.isEmpty() && !castNames.isEmpty()) cast = String.join(", ", castNames);
        }
    }

    /** Recursively collect every promotional image URL in an API payload:
     *  poster/background/backdrop/banner/logo/thumb/screenshot/still/cover
     *  fields and image arrays. Used so nothing the API offers is dropped. */
    static void collectPromoImages(Object node, Info inf, int depth) {
        if (node == null || depth > 6) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                Object v = o.opt(k);
                String lk = k.toLowerCase(java.util.Locale.ROOT);
                if (v instanceof String && isImageUrl((String) v)
                        && (lk.contains("image") || lk.contains("poster") || lk.contains("backdrop")
                        || lk.contains("background") || lk.contains("banner") || lk.contains("logo")
                        || lk.contains("thumb") || lk.contains("screenshot") || lk.contains("still")
                        || lk.contains("cover") || lk.contains("artwork") || lk.equals("url") || lk.equals("src"))) {
                    String url = (String) v;
                    if (lk.contains("logo") && inf.logoUrl.isEmpty()) inf.logoUrl = url;
                    else if (lk.contains("banner") && inf.bannerUrl.isEmpty()) inf.bannerUrl = url;
                    else if ((lk.contains("backdrop") || lk.contains("background")) && inf.backdropUrl.isEmpty()) inf.backdropUrl = url;
                    else if (lk.contains("poster") && inf.posterUrl.isEmpty()) inf.posterUrl = url;
                    else inf.addGallery(url);
                } else {
                    collectPromoImages(v, inf, depth + 1);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < Math.min(a.length(), 40); i++) collectPromoImages(a.opt(i), inf, depth + 1);
        }
    }
    static boolean isImageUrl(String u) {
        if (u == null || !u.startsWith("http")) return false;
        String l = u.toLowerCase(java.util.Locale.ROOT);
        int q = l.indexOf('?'); if (q >= 0) l = l.substring(0, q);
        return l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png")
                || l.endsWith(".webp") || l.contains("/image") || l.contains("artwork");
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
            inf.studio = o.optString("collectionName", o.optString("artistName", ""));
            inf.releaseDate = date.length() >= 10 ? date.substring(0, 10) : date;
            inf.contentRating = o.optString("contentAdvisoryRating", "");
            inf.trailerUrl = o.optString("previewUrl", "");
            long ms = o.optLong("trackTimeMillis", 0);
            if (ms > 0) inf.runtime = (ms / 60000) + " min";
            if (o.has("trackCount")) inf.tags = o.optInt("trackCount") + " tracks";
            String art = o.optString("artworkUrl100", "");
            inf.posterUrl = art.replace("100x100bb", "600x600bb").replace("100x100", "600x600");
            inf.addGallery(art.replace("100x100bb", "1200x1200bb").replace("100x100", "1200x1200"));
            inf.source = "iTunes";
            best = inf;
            break;
        }
        return best;
    }

    private static Info tvMaze(Parser.Parsed p) throws Exception {
        String u = "https://api.tvmaze.com/singlesearch/shows?q=" + enc(p.title) + "&embed[]=cast&embed[]=images";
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
        inf.releaseDate = prem;
        inf.runtime = o.isNull("runtime") ? "" : o.optInt("runtime") + " min";
        inf.tags = o.optString("status", "") + (o.optString("language", "").isEmpty() ? "" : " · " + o.optString("language"));
        JSONObject net = o.optJSONObject("network");
        if (net == null) net = o.optJSONObject("webChannel");
        if (net != null) inf.network = net.optString("name", "");
        JSONObject emb = o.optJSONObject("_embedded");
        if (emb != null) {
            JSONArray castArr = emb.optJSONArray("cast");
            if (castArr != null) for (int i = 0; i < castArr.length(); i++) {
                JSONObject c = castArr.optJSONObject(i);
                JSONObject person = c == null ? null : c.optJSONObject("person");
                if (person == null) continue;
                JSONObject pi = person.optJSONObject("image");
                inf.addCast(person.optString("name", ""),
                        pi == null ? "" : pi.optString("original", pi.optString("medium", "")));
            }
            JSONArray imgs = emb.optJSONArray("images");
            if (imgs != null) for (int i = 0; i < imgs.length(); i++) {
                JSONObject im = imgs.optJSONObject(i);
                if (im == null) continue;
                JSONObject res = im.optJSONObject("resolutions");
                JSONObject orig = res == null ? null : res.optJSONObject("original");
                String url = orig == null ? "" : orig.optString("url", "");
                String type = im.optString("type", "");
                if ("background".equals(type) && inf.backdropUrl.isEmpty()) inf.backdropUrl = url;
                else if ("banner".equals(type) && inf.bannerUrl.isEmpty()) inf.bannerUrl = url;
                else if ("typography".equals(type) && inf.logoUrl.isEmpty()) inf.logoUrl = url;
                else inf.addGallery(url);
            }
        }
        inf.source = "TVMaze";
        return inf;
    }

    private static Info music(Parser.Parsed p) throws Exception {
        Info i = itunes(p, "music");
        if (!i.posterUrl.isEmpty() && i.galleryUrls.size() > 1) return i;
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
            inf.releaseDate = date;
            inf.tags = joinNames(o.optJSONArray("tags"));
            JSONArray labels = o.optJSONArray("label-info");
            if (labels != null && labels.length() > 0 && labels.optJSONObject(0) != null) {
                JSONObject lab = labels.optJSONObject(0).optJSONObject("label");
                if (lab != null) inf.studio = lab.optString("name", "");
            }
            JSONArray credits = o.optJSONArray("artist-credit");
            if (credits != null && credits.length() > 0 && credits.optJSONObject(0) != null) {
                JSONObject art2 = credits.optJSONObject(0).optJSONObject("artist");
                if (art2 != null) inf.extra = art2.optString("name", "");
            }
            // Every Cover Art Archive image: front/back/booklet/medium/spine…
            if (!mbid.isEmpty()) {
                try {
                    JSONObject caa = getJson("https://coverartarchive.org/release/" + mbid,
                            "AtlasMedia/1.0.4 (https://github.com/Superdrizzle/atlas-media)");
                    JSONArray images = caa.optJSONArray("images");
                    if (images != null) for (int ci = 0; ci < images.length(); ci++) {
                        JSONObject im = images.optJSONObject(ci);
                        if (im == null) continue;
                        String full = im.optString("image", "");
                        if (im.optBoolean("front") && !full.isEmpty()) inf.posterUrl = full;
                        else inf.addGallery(full);
                        JSONObject th = im.optJSONObject("thumbnails");
                        if (th != null) inf.addGallery(th.optString("1200", th.optString("large", "")));
                    }
                } catch (Exception ignored) {}
            }
            inf.source = "MusicBrainz";
            if (!i.found()) return inf;
            // Merge: iTunes text/art + every MusicBrainz/CoverArt image.
            for (String g : inf.galleryUrls) i.addGallery(g);
            if (i.studio.isEmpty()) i.studio = inf.studio;
            if (i.tags.isEmpty()) i.tags = inf.tags;
            return i;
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
        inf.releaseDate = date;
        inf.source = "TMDB";
        // Full detail: credits, videos, ALL posters/backdrops/logos.
        try {
            int id = o.optInt("id", 0);
            if (id > 0) {
                JSONObject d = getJson("https://api.themoviedb.org/3/" + (tv ? "tv" : "movie") + "/" + id
                        + "?api_key=" + enc(key) + "&append_to_response=credits,videos,images"
                        + "&include_image_language=en,null", null);
                inf.tagline = d.optString("tagline", "");
                inf.overview = d.optString("overview", inf.overview);
                int rt = tv ? (d.optJSONArray("episode_run_time") != null && d.optJSONArray("episode_run_time").length() > 0
                        ? d.optJSONArray("episode_run_time").optInt(0) : 0) : d.optInt("runtime", 0);
                if (rt > 0) inf.runtime = rt + " min";
                inf.genres = joinNames(d.optJSONArray("genres"));
                JSONArray comps = d.optJSONArray("production_companies");
                if (comps != null && comps.length() > 0 && comps.optJSONObject(0) != null) {
                    inf.studio = comps.optJSONObject(0).optString("name", "");
                    String lp = comps.optJSONObject(0).optString("logo_path", "");
                    if (!lp.isEmpty() && !"null".equals(lp)) inf.studioLogoUrl = "https://image.tmdb.org/t/p/w500" + lp;
                }
                JSONArray nets = d.optJSONArray("networks");
                if (nets != null && nets.length() > 0 && nets.optJSONObject(0) != null) {
                    inf.network = nets.optJSONObject(0).optString("name", "");
                    String lp = nets.optJSONObject(0).optString("logo_path", "");
                    if (!lp.isEmpty() && !"null".equals(lp) && inf.studioLogoUrl.isEmpty())
                        inf.studioLogoUrl = "https://image.tmdb.org/t/p/w500" + lp;
                }
                JSONObject images = d.optJSONObject("images");
                if (images != null) {
                    addTmdbImages(images.optJSONArray("posters"), inf, "poster");
                    addTmdbImages(images.optJSONArray("backdrops"), inf, "backdrop");
                    addTmdbImages(images.optJSONArray("logos"), inf, "logo");
                }
                JSONObject credits = d.optJSONObject("credits");
                if (credits != null) {
                    JSONArray castArr = credits.optJSONArray("cast");
                    if (castArr != null) for (int i = 0; i < Math.min(castArr.length(), 20); i++) {
                        JSONObject c = castArr.optJSONObject(i);
                        if (c == null) continue;
                        String pp = c.optString("profile_path", "");
                        inf.addCast(c.optString("name", ""),
                                pp.isEmpty() || "null".equals(pp) ? "" : "https://image.tmdb.org/t/p/w500" + pp);
                    }
                    JSONArray crewArr = credits.optJSONArray("crew");
                    StringBuilder crew = new StringBuilder();
                    if (crewArr != null) for (int i = 0; i < crewArr.length() && crew.length() < 300; i++) {
                        JSONObject c = crewArr.optJSONObject(i);
                        if (c == null) continue;
                        String job = c.optString("job", "");
                        if (job.equals("Director") || job.equals("Writer") || job.equals("Producer")) {
                            if (crew.length() > 0) crew.append(" · ");
                            crew.append(job).append(": ").append(c.optString("name", ""));
                        }
                    }
                    inf.crew = crew.toString();
                }
                JSONObject vids = d.optJSONObject("videos");
                JSONArray vres = vids == null ? null : vids.optJSONArray("results");
                if (vres != null) for (int i = 0; i < vres.length(); i++) {
                    JSONObject v = vres.optJSONObject(i);
                    if (v != null && "YouTube".equals(v.optString("site"))
                            && "Trailer".equals(v.optString("type"))) {
                        inf.trailerUrl = "https://www.youtube.com/watch?v=" + v.optString("key", "");
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}
        return inf;
    }

    private static void addTmdbImages(JSONArray arr, Info inf, String kind) {
        if (arr == null) return;
        for (int i = 0; i < Math.min(arr.length(), 16); i++) {
            JSONObject im = arr.optJSONObject(i);
            if (im == null) continue;
            String fp = im.optString("file_path", "");
            if (fp.isEmpty() || "null".equals(fp)) continue;
            String url = "https://image.tmdb.org/t/p/" + ("logo".equals(kind) ? "w500" : "original") + fp;
            if ("logo".equals(kind) && inf.logoUrl.isEmpty()) inf.logoUrl = url;
            else if ("backdrop".equals(kind) && inf.backdropUrl.isEmpty()) inf.backdropUrl = url;
            else inf.addGallery(url);
        }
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
        inf.cast = o.optString("Actors", "");
        for (String n : inf.cast.split(",")) inf.addCast(n.trim(), "");
        inf.crew = "Director: " + o.optString("Director", "") + " · Writer: " + o.optString("Writer", "");
        inf.runtime = o.optString("Runtime", "");
        inf.releaseDate = o.optString("Released", "");
        inf.contentRating = o.optString("Rated", "");
        inf.tags = o.optString("Awards", "");
        inf.studio = o.optString("Production", "");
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
        // All promotional content: site/network logos, tags, duration,
        // trailer, and every image anywhere in the payload.
        if (site != null) {
            inf.studio = site.optString("name", "");
            inf.studioLogoUrl = site.optString("logo", site.optString("favicon", ""));
            JSONObject net = site.optJSONObject("network");
            if (net != null) {
                inf.network = net.optString("name", "");
                if (inf.studioLogoUrl.isEmpty()) inf.studioLogoUrl = net.optString("logo", "");
            }
        }
        inf.tags = joinNames(o.optJSONArray("tags"));
        if (o.has("duration")) inf.runtime = (o.optInt("duration") / 60) + " min";
        inf.releaseDate = date;
        inf.trailerUrl = o.optString("trailer", o.optString("preview", ""));
        if (inf.rating.isEmpty() && o.has("rating")) inf.rating = o.optString("rating", "");
        // Cast names/images from performers (also in genres for compat).
        if (perf != null) for (int i = 0; i < perf.length(); i++) {
            JSONObject pr = perf.optJSONObject(i);
            if (pr == null) continue;
            JSONObject inner = pr.optJSONObject("performer");
            String nm = pr.optString("name", inner == null ? "" : inner.optString("name", ""));
            String img = i < inf.performerImageUrls.size() ? inf.performerImageUrls.get(i) : "";
            inf.addCast(nm, img);
        }
        collectPromoImages(o, inf, 0);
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
        JSONObject root = getJson(u, "AtlasMedia/1.0.4 (https://github.com/Superdrizzle/atlas-media)");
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
            if (thumbs != null) for (int ti = 0; ti < thumbs.length(); ti++) {
                JSONObject t = thumbs.optJSONObject(ti);
                if (t == null) continue;
                String src = t.optString("src", "");
                if (ti == 1 && inf.backdropUrl.isEmpty()) inf.backdropUrl = src;
                else inf.addGallery(src); // every screenshot/still the API offers
            }
            inf.tags = o.optString("keywords", "");
            inf.cast = joinNames(o.optJSONArray("pornstars"));
            for (String n : inf.cast.split(",")) if (!n.trim().isEmpty()) inf.addCast(n.trim(), "");
            inf.releaseDate = added.length() >= 10 ? added.substring(0, 10) : added;
            if (o.has("length_sec")) inf.runtime = (o.optInt("length_sec") / 60) + " min";
            else if (!o.optString("length_min", "").isEmpty()) inf.runtime = o.optString("length_min") + " min";
            inf.trailerUrl = o.optString("embed", o.optString("url", ""));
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
                + "director duration urls{url} images{url} "
                + "studio{name images{url} parent{name images{url}}} tags{name} "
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
        if (studio != null) {
            inf.extra = studio.optString("name", "");
            inf.studio = inf.extra;
            JSONArray si = studio.optJSONArray("images");
            if (si != null && si.length() > 0 && si.optJSONObject(0) != null)
                inf.studioLogoUrl = si.optJSONObject(0).optString("url", "");
            JSONObject parent = studio.optJSONObject("parent");
            if (parent != null) inf.network = parent.optString("name", "");
        }
        inf.releaseDate = date;
        inf.crew = o.optString("director", "").isEmpty() ? "" : "Director: " + o.optString("director");
        if (o.has("duration")) inf.runtime = (o.optInt("duration") / 60) + " min";
        inf.tags = joinNames(o.optJSONArray("tags"));
        JSONArray urls = o.optJSONArray("urls");
        if (urls != null && urls.length() > 0 && urls.optJSONObject(0) != null)
            inf.trailerUrl = urls.optJSONObject(0).optString("url", "");
        // Every scene image beyond poster/backdrop goes to the gallery.
        if (imgs != null) for (int i = 2; i < imgs.length(); i++)
            if (imgs.optJSONObject(i) != null) inf.addGallery(imgs.optJSONObject(i).optString("url", ""));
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
                String firstImg = "";
                if (pi != null) for (int j = 0; j < pi.length(); j++) {
                    if (pi.optJSONObject(j) == null) continue;
                    String img = pi.optJSONObject(j).optString("url", "");
                    if (img.isEmpty()) continue;
                    if (firstImg.isEmpty()) { firstImg = img; inf.performerImageUrls.add(img); }
                    else inf.addGallery(img);
                }
                inf.addCast(n, firstImg);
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
        c.setRequestProperty("User-Agent", "AtlasMedia/1.0.4");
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
            c.setRequestProperty("User-Agent", "AtlasMedia/1.0.4");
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
        o.put("tagline", i.tagline); o.put("releaseDate", i.releaseDate);
        o.put("runtime", i.runtime); o.put("studio", i.studio); o.put("network", i.network);
        o.put("cast", i.cast); o.put("crew", i.crew); o.put("tags", i.tags);
        o.put("trailerUrl", i.trailerUrl); o.put("logoUrl", i.logoUrl);
        o.put("bannerUrl", i.bannerUrl); o.put("studioLogoUrl", i.studioLogoUrl);
        o.put("contentRating", i.contentRating);
        o.put("galleryUrls", new JSONArray(i.galleryUrls));
        o.put("castNames", new JSONArray(i.castNames));
        o.put("castImageUrls", new JSONArray(i.castImageUrls));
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
        i.tagline = o.optString("tagline"); i.releaseDate = o.optString("releaseDate");
        i.runtime = o.optString("runtime"); i.studio = o.optString("studio");
        i.network = o.optString("network"); i.cast = o.optString("cast");
        i.crew = o.optString("crew"); i.tags = o.optString("tags");
        i.trailerUrl = o.optString("trailerUrl"); i.logoUrl = o.optString("logoUrl");
        i.bannerUrl = o.optString("bannerUrl"); i.studioLogoUrl = o.optString("studioLogoUrl");
        i.contentRating = o.optString("contentRating");
        JSONArray gu = o.optJSONArray("galleryUrls");
        if (gu != null) for (int j = 0; j < gu.length(); j++) i.galleryUrls.add(gu.optString(j));
        JSONArray cn = o.optJSONArray("castNames");
        if (cn != null) for (int j = 0; j < cn.length(); j++) i.castNames.add(cn.optString(j));
        JSONArray ci = o.optJSONArray("castImageUrls");
        if (ci != null) for (int j = 0; j < ci.length(); j++) i.castImageUrls.add(ci.optString(j));
        if (i.castImageUrls.isEmpty() && !i.performerImageUrls.isEmpty())
            i.castImageUrls.addAll(i.performerImageUrls);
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
