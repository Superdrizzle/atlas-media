package com.superdrizzle.atlasmedia;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShareMetaTest {
    @Test public void keyIsStableAndPathSpecific() {
        assertEquals(ShareMeta.keyFor("Movies/The Matrix (1999).mkv"),
                ShareMeta.keyFor("Movies/The Matrix (1999).mkv"));
        assertNotEquals(ShareMeta.keyFor("Movies/A.mkv"), ShareMeta.keyFor("Movies/B.mkv"));
        assertEquals(64, ShareMeta.keyFor("Movies/A.mkv").length());
    }

    @Test public void layoutLivesUnderDotAtlasMediaOnShare() {
        assertTrue(ShareMeta.metadataFile("Music/Artist - Album/01.flac")
                .startsWith(".atlas-media/metadata/"));
        assertTrue(ShareMeta.metadataFile("Adult/Scene.mp4").endsWith(".json"));
        Smb.Entry music = entry("Music/Artist - Album/01.flac", Parser.Kind.MUSIC);
        assertTrue(ShareMeta.artFile(music, false, "jpg").startsWith(".atlas-media/album-art/"));
        Smb.Entry movie = entry("Movies/Film.mkv", Parser.Kind.MOVIE);
        assertTrue(ShareMeta.artFile(movie, false, "jpg").startsWith(".atlas-media/posters/"));
        assertTrue(ShareMeta.artFile(movie, true, "jpg").startsWith(".atlas-media/thumbnails/"));
        assertTrue(ShareMeta.backdropFile(movie, "jpg").startsWith(".atlas-media/backdrops/"));
        Smb.Entry adult = entry("Adult/Scene.mp4", Parser.Kind.ADULT);
        assertTrue(ShareMeta.artFile(adult, false, "jpg").startsWith(".atlas-media/posters/"));
    }

    @Test public void promoLayoutOnShare() {
        Smb.Entry movie = entry("Movies/Film.mkv", Parser.Kind.MOVIE);
        assertTrue(ShareMeta.bannerFile(movie, "jpg").startsWith(".atlas-media/banners/"));
        assertTrue(ShareMeta.logoFile(movie, "png").startsWith(".atlas-media/logos/"));
        assertTrue(ShareMeta.studioLogoFile(movie, "png").startsWith(".atlas-media/studio-logos/"));
        assertTrue(ShareMeta.galleryFile(movie, 2, "jpg").startsWith(".atlas-media/gallery/"));
        assertTrue(ShareMeta.galleryFile(movie, 2, "jpg").endsWith("-2.jpg"));
    }
    @Test public void imageExtFromUrlAndContentType() {
        assertEquals("png", ShareMeta.imageExt("https://x.test/p.png?w=500", null));
        assertEquals("webp", ShareMeta.imageExt("https://x.test/p", "image/webp"));
        assertEquals("jpg", ShareMeta.imageExt("https://x.test/p.jpg", "image/jpeg"));
        assertEquals("jpg", ShareMeta.imageExt("", null));
    }

    private Smb.Entry entry(String path, Parser.Kind kind) {
        Smb.Entry e = new Smb.Entry();
        e.path = path;
        e.name = path.substring(path.lastIndexOf('/') + 1);
        e.parsed = new Parser.Parsed();
        e.parsed.kind = kind;
        return e;
    }
}
