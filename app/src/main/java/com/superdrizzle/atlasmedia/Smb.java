package com.superdrizzle.atlasmedia;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import jcifs.CIFSContext;
import jcifs.CIFSException;
import jcifs.config.PropertyConfiguration;
import jcifs.context.BaseContext;
import jcifs.smb.NtlmPasswordAuthenticator;
import jcifs.smb.SmbFile;
import jcifs.smb.SmbRandomAccessFile;

/** SMB2/3 client over jcifs-ng. All calls are blocking — run off the UI thread. */
public final class Smb {
    public static final class Creds {
        public String host = "", share = "", user = "", pass = "", domain = "";
        public boolean guest = false;
        public String label() { return (share.isEmpty() ? host : host + " / " + share); }
        public String rootUrl() {
            String h = host.trim().replaceAll("^smb://", "").replaceAll("/+$", "");
            String s = share.trim().replaceAll("^/+|/+$", "");
            return "smb://" + h + "/" + (s.isEmpty() ? "" : encodePath(s) + "/");
        }
    }

    public static final class Entry {
        public String name, url, path; // path = share-relative, no leading slash
        public boolean dir;
        public long size, modified;
        public Parser.Parsed parsed;
        public Meta.Info meta;
        // Share-saved artwork/metadata state (transient in memory; files live on the SMB share).
        public String shareImageFile = "", shareBackdropFile = "";
        // All promotional artwork saved on the share (v1.0.3).
        public String shareBannerFile = "", shareLogoFile = "", shareStudioLogoFile = "";
        public java.util.List<String> shareGalleryFiles = new ArrayList<>(); // screenshots/stills/extra art
        public java.util.List<String> sharePerformerFiles = new ArrayList<>();
        public boolean shareMetaLoaded = false, shareMetaFetched = false;
        public long resumeMs = 0;
        public String posterKey() { return url; }
    }

    private final Creds creds;
    private final CIFSContext ctx;

    public Smb(Creds c) throws CIFSException {
        this.creds = c;
        Properties p = new Properties();
        p.setProperty("jcifs.smb.client.minVersion", "SMB202");
        p.setProperty("jcifs.smb.client.maxVersion", "SMB311");
        p.setProperty("jcifs.smb.client.useSMB2Negotiation", "true");
        p.setProperty("jcifs.smb.client.responseTimeout", "15000");
        p.setProperty("jcifs.smb.client.soTimeout", "30000");
        p.setProperty("jcifs.resolveOrder", "DNS");
        BaseContext base = new BaseContext(new PropertyConfiguration(p));
        if (c.guest || c.user == null || c.user.trim().isEmpty()) {
            ctx = base.withAnonymousCredentials();
        } else {
            ctx = base.withCredentials(new NtlmPasswordAuthenticator(
                    c.domain == null || c.domain.trim().isEmpty() ? null : c.domain.trim(),
                    c.user.trim(), c.pass == null ? "" : c.pass));
        }
    }

    public Creds creds() { return creds; }
    public String rootUrl() { return creds.rootUrl(); }

    /** Throws with a human message if the share/host cannot be reached or auth fails. */
    public void test() throws IOException {
        SmbFile f = new SmbFile(rootUrl(), ctx);
        try {
            if (!f.exists()) throw new IOException("Share not found: " + creds.label());
        } finally { f.close(); }
    }

    public List<String> listShares() throws IOException {
        String h = creds.host.trim().replaceAll("^smb://", "").replaceAll("/+$", "");
        List<String> out = new ArrayList<>();
        try (SmbFile f = new SmbFile("smb://" + h + "/", ctx)) {
            for (SmbFile s : f.listFiles()) {
                String n = trimSlash(s.getName());
                if (!n.isEmpty() && !n.endsWith("$")) out.add(n);
            }
        }
        return out;
    }

    public List<Entry> list(String dirUrl, String dirPath, boolean adultEnabled) throws IOException {
        List<Entry> out = new ArrayList<>();
        // jcifs-ng needs a trailing slash to treat a URL as a directory;
        // folder URLs from listFiles() don't always carry one, which made
        // tapping a folder silently fail to enter it.
        String url = dirUrl.endsWith("/") ? dirUrl : dirUrl + "/";
        try (SmbFile dir = new SmbFile(url, ctx)) {
            SmbFile[] kids = dir.listFiles();
            if (kids == null) return out;
            for (SmbFile k : kids) {
                String name = trimSlash(k.getName());
                if (name.isEmpty() || name.startsWith(".")) continue;
                if (ShareMeta.isSidecarFile(name)) continue; // metadata sidecars beside content
                Entry e = new Entry();
                e.name = name;
                e.url = k.getURL().toString();
                e.path = dirPath.isEmpty() ? name : dirPath + "/" + name;
                try { e.dir = k.isDirectory() || e.url.endsWith("/"); }
                catch (Exception ex) { e.dir = e.url.endsWith("/"); }
                if (e.dir && !e.url.endsWith("/")) e.url += "/";
                try { e.size = e.dir ? 0 : k.length(); } catch (Exception ignored) {}
                try { e.modified = k.lastModified(); } catch (Exception ignored) {}
                e.parsed = Parser.parse(name, dirPath, adultEnabled);
                if (e.dir) {
                    Parser.Kind fk = Parser.folderKind(name, dirPath, adultEnabled);
                    e.parsed.kind = fk == Parser.Kind.FOLDER ? Parser.Kind.FOLDER : fk;
                }
                out.add(e);
            }
        }
        return out;
    }

    /** First image/poster-looking file directly inside a folder, or null. */
    public Entry firstArtwork(String dirUrl, String dirPath, boolean adultEnabled) {
        try {
            List<Entry> kids = list(dirUrl, dirPath, adultEnabled);
            Entry best = null;
            for (Entry k : kids) {
                if (k.dir) continue;
                String n = k.name.toLowerCase();
                if (Parser.isImage(k.name)) {
                    if (n.contains("poster") || n.contains("cover") || n.contains("folder") || n.contains("front")) return k;
                    if (best == null) best = k;
                }
            }
            if (best != null) return best;
            for (Entry k : kids) if (!k.dir && (Parser.isVideo(k.name) || Parser.isAudio(k.name))) return k;
        } catch (Exception ignored) {}
        return null;
    }

    /** URL for a share-relative path such as Adult/Studio/Scene-poster.jpg. */
    public String shareUrl(String relPath) {
        return rootUrl() + encodePath(relPath.replaceAll("^/+", ""));
    }

    public boolean existsUrl(String url) {
        try (SmbFile f = new SmbFile(url, ctx)) { return f.exists(); }
        catch (Exception e) { return false; }
    }

    public byte[] readBytes(String url, int maxBytes) throws IOException {
        try (SmbFile f = new SmbFile(url, ctx); InputStream in = f.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > maxBytes) throw new IOException("File too large: " + url);
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /**
     * The destination folder must already exist. Atlas Media never creates
     * folders on the SMB share — metadata is downloaded only into the
     * existing folder that contains the content (or the existing studio
     * folder). A missing folder is an error, never a reason to create one.
     */
    public void requireExistingParent(String relPath) throws IOException {
        String rel = relPath == null ? "" : relPath.replaceAll("^/+", "");
        if (rel.isEmpty() || rel.endsWith("/"))
            throw new IOException("No destination file: " + relPath);
        int slash = rel.lastIndexOf('/');
        String parent = slash < 0 ? "" : rel.substring(0, slash);
        String url = parent.isEmpty() ? rootUrl() : shareUrl(parent) + "/";
        try (SmbFile f = new SmbFile(url, ctx)) {
            if (!f.exists() || !f.isDirectory())
                throw new IOException("Folder does not exist (not creating it): "
                        + (parent.isEmpty() ? creds.label() : parent));
        }
    }

    /**
     * Write bytes to a share-relative path via a temp file + rename, so a dropped
     * connection never leaves a half-written poster/JSON behind. The parent
     * folder must already exist; this never creates folders on the share.
     */
    public void writeShareBytes(String relPath, byte[] data) throws IOException {
        requireExistingParent(relPath);
        String tmpRel = relPath + ".tmp-" + Thread.currentThread().getId();
        SmbFile tmp = new SmbFile(shareUrl(tmpRel), ctx);
        try {
            try (OutputStream out = tmp.getOutputStream()) { out.write(data); }
            SmbFile dest = new SmbFile(shareUrl(relPath), ctx);
            try {
                if (dest.exists()) dest.delete();
                tmp.renameTo(dest);
            } finally { dest.close(); }
        } finally {
            try { if (tmp.exists()) tmp.delete(); } catch (Exception ignored) {}
            tmp.close();
        }
    }

    public InputStream openStream(String url) throws IOException {
        return new SmbFile(url, ctx).getInputStream();
    }

    public long length(String url) throws IOException {
        try (SmbFile f = new SmbFile(url, ctx)) { return f.length(); }
    }

    /** Random-access reader for the streaming proxy / thumbnails. Caller closes. */
    public static final class Reader implements AutoCloseable {
        private final SmbRandomAccessFile raf;
        public final long length;
        Reader(SmbRandomAccessFile r, long len) { raf = r; length = len; }
        public synchronized int readAt(long pos, byte[] buf, int off, int len) throws IOException {
            raf.seek(pos);
            return raf.read(buf, off, len);
        }
        @Override public void close() { try { raf.close(); } catch (Exception ignored) {} }
    }

    public Reader openReader(String url) throws IOException {
        SmbFile f = new SmbFile(url, ctx);
        long len = f.length();
        return new Reader(new SmbRandomAccessFile(f, "r"), len);
    }

    public byte[] readHead(String url, int max) throws IOException {
        try (Reader r = openReader(url)) {
            int n = (int) Math.min(max, r.length);
            byte[] b = new byte[n];
            int got = 0;
            while (got < n) {
                int rd = r.readAt(got, b, got, n - got);
                if (rd <= 0) break;
                got += rd;
            }
            if (got == n) return b;
            byte[] t = new byte[got];
            System.arraycopy(b, 0, t, 0, got);
            return t;
        }
    }

    static String trimSlash(String s) { return s == null ? "" : s.replaceAll("/+$", ""); }

    public static String encodePath(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20").replace("%2F", "/");
        } catch (Exception e) { return s; }
    }
}
