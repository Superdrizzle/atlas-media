package com.superdrizzle.atlasmedia;

import org.junit.Test;
import static org.junit.Assert.*;

public class ShareMetaTest {
    @Test public void legacyKeyIsStableAndPathSpecific() {
        assertEquals(ShareMeta.keyFor("Movies/The Matrix (1999).mkv"),
                ShareMeta.keyFor("Movies/The Matrix (1999).mkv"));
        assertNotEquals(ShareMeta.keyFor("Movies/A.mkv"), ShareMeta.keyFor("Movies/B.mkv"));
        assertEquals(64, ShareMeta.keyFor("Movies/A.mkv").length());
        assertTrue(ShareMeta.legacyMetadataFile("Movies/A.mkv")
                .startsWith(".atlas-media/metadata/"));
    }

    @Test public void sidecarsLiveInContentFolder() {
        Smb.Entry movie = entry("Movies/The Matrix (1999).mkv", Parser.Kind.MOVIE, false);
        assertEquals("Movies/The Matrix (1999).atlas.json", ShareMeta.metadataFile(movie));
        assertEquals("Movies/The Matrix (1999)-poster.jpg", ShareMeta.artFile(movie, false, "jpg"));
        assertEquals("Movies/The Matrix (1999)-thumbnail.jpg", ShareMeta.artFile(movie, true, "jpg"));
        assertEquals("Movies/The Matrix (1999)-backdrop.jpg", ShareMeta.backdropFile(movie, "jpg"));
        assertEquals("Movies/The Matrix (1999)-banner.jpg", ShareMeta.bannerFile(movie, "jpg"));
        assertEquals("Movies/The Matrix (1999)-logo.png", ShareMeta.logoFile(movie, "png"));
        assertEquals("Movies/The Matrix (1999)-gallery-03.jpg", ShareMeta.galleryFile(movie, 2, "jpg"));
        assertEquals("Movies/The Matrix (1999)-cast-01.jpg", ShareMeta.performerFile(movie, 0, "jpg"));
        Smb.Entry music = entry("Music/Artist - Album/01.flac", Parser.Kind.MUSIC, false);
        assertEquals("Music/Artist - Album/01-poster.jpg", ShareMeta.artFile(music, false, "jpg"));
        Smb.Entry root = entry("Film.mkv", Parser.Kind.MOVIE, false);
        assertEquals("Film.atlas.json", ShareMeta.metadataFile(root));
        assertEquals("Film-poster.jpg", ShareMeta.artFile(root, false, "jpg"));
    }

    @Test public void folderSidecarsInsideFolder() {
        Smb.Entry folder = entry("Movies/Film (1999)", Parser.Kind.MOVIE, true);
        assertEquals("Movies/Film (1999)/folder.atlas.json", ShareMeta.metadataFile(folder));
        assertEquals("Movies/Film (1999)/poster.jpg", ShareMeta.artFile(folder, false, "jpg"));
        assertEquals("Movies/Film (1999)/backdrop.jpg", ShareMeta.backdropFile(folder, "jpg"));
        assertEquals("Movies/Film (1999)/logo.png", ShareMeta.logoFile(folder, "png"));
        assertEquals("Movies/Film (1999)/gallery-01.jpg", ShareMeta.galleryFile(folder, 0, "jpg"));
        assertEquals("Movies/Film (1999)/cast-02.jpg", ShareMeta.performerFile(folder, 1, "jpg"));
    }

    @Test public void adultStudioSceneLayout() {
        Smb.Entry studio = entry("Adult/StudioName", Parser.Kind.ADULT, true);
        assertTrue(ShareMeta.isStudioFolder(studio));
        assertEquals("Adult/StudioName/studio.json", ShareMeta.metadataFile(studio));
        assertEquals("Adult/StudioName/poster.jpg", ShareMeta.artFile(studio, false, "jpg"));
        assertEquals("Adult/StudioName/banner.jpg", ShareMeta.bannerFile(studio, "jpg"));
        assertEquals("Adult/StudioName/studio-logo.png", ShareMeta.studioLogoFile(studio, "png"));

        Smb.Entry sceneFolder = entry("Adult/StudioName/Scene One", Parser.Kind.ADULT, true);
        assertFalse(ShareMeta.isStudioFolder(sceneFolder));
        assertEquals("Adult/StudioName", ShareMeta.studioDirFor(sceneFolder));
        assertEquals("Adult/StudioName/Scene One/folder.atlas.json",
                ShareMeta.metadataFile(sceneFolder));
        assertEquals("Adult/StudioName/Scene One/poster.jpg",
                ShareMeta.artFile(sceneFolder, false, "jpg"));
        assertEquals("Adult/StudioName/studio-logo.png",
                ShareMeta.studioLogoFile(sceneFolder, "png"));

        Smb.Entry sceneFile = entry("Adult/StudioName/Scene One.mp4", Parser.Kind.ADULT, false);
        assertEquals("Adult/StudioName/Scene One.atlas.json", ShareMeta.metadataFile(sceneFile));
        assertEquals("Adult/StudioName/Scene One-poster.jpg",
                ShareMeta.artFile(sceneFile, false, "jpg"));
        assertEquals("Adult/StudioName/Scene One-gallery-01.jpg",
                ShareMeta.galleryFile(sceneFile, 0, "jpg"));
        assertEquals("Adult/StudioName/Scene One-cast-01.jpg",
                ShareMeta.performerFile(sceneFile, 0, "jpg"));
        assertEquals("Adult/StudioName/studio-logo.png",
                ShareMeta.studioLogoFile(sceneFile, "png"));

        Smb.Entry nested = entry("Adult/StudioName/Scene One/scene.mp4", Parser.Kind.ADULT, false);
        assertEquals("Adult/StudioName/Scene One/scene.atlas.json",
                ShareMeta.metadataFile(nested));
        assertEquals("Adult/StudioName/Scene One/scene-poster.jpg",
                ShareMeta.artFile(nested, false, "jpg"));
        assertEquals("Adult/StudioName/studio-logo.png",
                ShareMeta.studioLogoFile(nested, "png"));
    }

    @Test public void sidecarsHiddenFromGrid() {
        assertTrue(ShareMeta.isSidecarFile("Film.atlas.json"));
        assertTrue(ShareMeta.isSidecarFile("folder.atlas.json"));
        assertTrue(ShareMeta.isSidecarFile("studio.json"));
        assertTrue(ShareMeta.isSidecarFile("Film-poster.jpg"));
        assertTrue(ShareMeta.isSidecarFile("poster.jpg"));
        assertTrue(ShareMeta.isSidecarFile("backdrop.jpg"));
        assertTrue(ShareMeta.isSidecarFile("logo.png"));
        assertTrue(ShareMeta.isSidecarFile("studio-logo.png"));
        assertTrue(ShareMeta.isSidecarFile("Scene-gallery-01.jpg"));
        assertTrue(ShareMeta.isSidecarFile("cast-02.jpg"));
        assertTrue(ShareMeta.isSidecarFile("Film-poster.jpg.tmp-3"));
        assertFalse(ShareMeta.isSidecarFile("Film.mkv"));
        assertFalse(ShareMeta.isSidecarFile("Holiday photo.jpg"));
        assertFalse(ShareMeta.isSidecarFile("notes.json"));
    }

    @Test public void legacyCentralPathsAreNeverWritten() {
        assertTrue(ShareMeta.isLegacyCentralPath(".atlas-media/posters/x.jpg"));
        assertTrue(ShareMeta.isLegacyCentralPath("/.atlas-media/metadata/x.json"));
        assertTrue(ShareMeta.isLegacyCentralPath(".atlas-media"));
        assertFalse(ShareMeta.isLegacyCentralPath("Movies/Film-poster.jpg"));
        assertFalse(ShareMeta.isLegacyCentralPath("Adult/Studio/Scene-gallery-01.jpg"));
        // Gallery/cast art is a sidecar file in the existing folder, not a folder.
        Smb.Entry movie = entry("Movies/Film.mkv", Parser.Kind.MOVIE, false);
        assertEquals("Movies", ShareMeta.galleryFile(movie, 0, "jpg")
                .substring(0, ShareMeta.galleryFile(movie, 0, "jpg").lastIndexOf('/')));
        assertEquals("Movies", ShareMeta.performerFile(movie, 0, "jpg")
                .substring(0, ShareMeta.performerFile(movie, 0, "jpg").lastIndexOf('/')));
    }

    @Test public void imageExtFromUrlAndContentType() {
        assertEquals("png", ShareMeta.imageExt("https://x.test/p.png?w=500", null));
        assertEquals("webp", ShareMeta.imageExt("https://x.test/p", "image/webp"));
        assertEquals("jpg", ShareMeta.imageExt("https://x.test/p.jpg", "image/jpeg"));
        assertEquals("jpg", ShareMeta.imageExt("", null));
    }

    private Smb.Entry entry(String path, Parser.Kind kind, boolean dir) {
        Smb.Entry e = new Smb.Entry();
        e.path = path;
        e.name = path.substring(path.lastIndexOf('/') + 1);
        e.dir = dir;
        e.parsed = new Parser.Parsed();
        e.parsed.kind = kind;
        return e;
    }
}
