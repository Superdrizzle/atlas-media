package com.superdrizzle.atlasmedia;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * On-device HTTP proxy: streams an SMB file to the player with Range support,
 * so VideoView/MediaPlayer/external players can seek without downloading.
 * Binds 127.0.0.1 only, unguessable token paths.
 */
public final class ProxyServer {
    private static ProxyServer instance;
    private ServerSocket server;
    private final Map<String, Object[]> items = new ConcurrentHashMap<>(); // token -> {Smb, url, mime}

    public static synchronized ProxyServer get() {
        if (instance == null) instance = new ProxyServer();
        return instance;
    }

    public synchronized String register(Smb smb, String url, String name) throws IOException {
        ensureRunning();
        String token = UUID.randomUUID().toString().replace("-", "");
        items.put(token, new Object[]{smb, url, mime(name)});
        return "http://127.0.0.1:" + server.getLocalPort() + "/" + token + "/" + Smb.encodePath(name);
    }

    private void ensureRunning() throws IOException {
        if (server != null && !server.isClosed()) return;
        server = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    Thread h = new Thread(() -> handle(s));
                    h.setDaemon(true);
                    h.start();
                } catch (IOException e) { break; }
            }
        }, "atlas-proxy");
        t.setDaemon(true);
        t.start();
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(30000);
            BufferedReader r = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], path = parts[1];
            long rangeStart = 0, rangeEnd = -1;
            String h;
            while ((h = r.readLine()) != null && !h.isEmpty()) {
                if (h.toLowerCase().startsWith("range:")) {
                    String v = h.substring(6).trim().replace("bytes=", "");
                    String[] ab = v.split("-", 2);
                    try { if (!ab[0].isEmpty()) rangeStart = Long.parseLong(ab[0]); } catch (Exception ignored) {}
                    try { if (ab.length > 1 && !ab[1].isEmpty()) rangeEnd = Long.parseLong(ab[1]); } catch (Exception ignored) {}
                }
            }
            String token = path.startsWith("/") ? path.substring(1).split("/")[0] : "";
            Object[] item = items.get(token);
            OutputStream out = sock.getOutputStream();
            if (item == null) { writeHead(out, 404, "Not Found", "text/plain", 0, -1, -1, -1); return; }
            Smb smb = (Smb) item[0];
            String url = (String) item[1], mime = (String) item[2];
            try (Smb.Reader reader = smb.openReader(url)) {
                long total = reader.length;
                long start = Math.min(rangeStart, Math.max(0, total - 1));
                long end = rangeEnd < 0 ? total - 1 : Math.min(rangeEnd, total - 1);
                long len = Math.max(0, end - start + 1);
                boolean partial = rangeStart > 0 || rangeEnd >= 0;
                writeHead(out, partial ? 206 : 200, partial ? "Partial Content" : "OK",
                        mime, len, partial ? start : -1, partial ? end : -1, total);
                if ("HEAD".equalsIgnoreCase(method)) return;
                byte[] buf = new byte[65536];
                long pos = start, remaining = len;
                while (remaining > 0) {
                    int want = (int) Math.min(buf.length, remaining);
                    int got = reader.readAt(pos, buf, 0, want);
                    if (got <= 0) break;
                    out.write(buf, 0, got);
                    pos += got; remaining -= got;
                }
                out.flush();
            }
        } catch (Exception ignored) {
            // client went away / seek abort — normal for media players
        }
    }

    private void writeHead(OutputStream out, int code, String msg, String mime,
                           long len, long start, long end, long total) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(' ').append(msg).append("\r\n");
        sb.append("Content-Type: ").append(mime).append("\r\n");
        sb.append("Accept-Ranges: bytes\r\n");
        sb.append("Content-Length: ").append(len).append("\r\n");
        if (start >= 0) sb.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    public static String mime(String name) {
        String e = Parser.ext(name);
        switch (e) {
            case "mp4": case "m4v": return "video/mp4";
            case "mkv": return "video/x-matroska";
            case "webm": return "video/webm";
            case "avi": return "video/x-msvideo";
            case "mov": return "video/quicktime";
            case "ts": case "m2ts": return "video/mp2t";
            case "mp3": return "audio/mpeg";
            case "flac": return "audio/flac";
            case "m4a": case "aac": return "audio/mp4";
            case "ogg": case "opus": return "audio/ogg";
            case "wav": return "audio/wav";
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            default: return "application/octet-stream";
        }
    }
}
