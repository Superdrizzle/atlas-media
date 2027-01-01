package com.superdrizzle.atlasmedia;

import org.junit.Test;
import static org.junit.Assert.*;

public class MetaTest {
    @Test public void epornerTitleMatchScoring() {
        assertEquals(1.0, Meta.titleScore("Studio Scene Title", "Studio Scene Title HD"), 0.001);
        assertTrue(Meta.titleScore("Studio Scene Title", "Completely Different Video") < 0.5);
        assertEquals(0.0, Meta.titleScore("", "Anything"), 0.001);
    }
    @Test public void promoInfoJsonRoundtrip() throws Exception {
        Meta.Info i = new Meta.Info();
        i.title = "Film"; i.tagline = "Tag"; i.studio = "Studio"; i.runtime = "90 min";
        i.logoUrl = "https://x/logo.png"; i.bannerUrl = "https://x/banner.jpg";
        i.studioLogoUrl = "https://x/studio.png"; i.trailerUrl = "https://youtube.test/watch?v=1";
        i.addGallery("https://x/still1.jpg"); i.addGallery("https://x/still1.jpg");
        i.addCast("Actor One", "https://x/actor.jpg");
        Meta.Info back = Meta.infoFromJson(Meta.infoToJson(i));
        assertEquals("Tag", back.tagline);
        assertEquals("Studio", back.studio);
        assertEquals(1, back.galleryUrls.size());
        assertEquals("Actor One", back.castNames.get(0));
        assertEquals("https://x/actor.jpg", back.castImageUrls.get(0));
        assertTrue(back.logoUrl.endsWith("logo.png"));
    }
    @Test public void collectPromoImagesFindsEverything() throws Exception {
        org.json.JSONObject o = new org.json.JSONObject(
                "{\"poster\":\"https://x/p.jpg\",\"background\":\"https://x/bg.jpg\","
                + "\"site\":{\"logo\":\"https://x/logo.png\"},"
                + "\"images\":[{\"url\":\"https://x/s1.jpg\"},{\"url\":\"https://x/s2.jpg\"}],"
                + "\"thumbs\":[{\"src\":\"https://x/t1.jpg\"}]}");
        Meta.Info i = new Meta.Info();
        Meta.collectPromoImages(o, i, 0);
        assertEquals("https://x/p.jpg", i.posterUrl);
        assertEquals("https://x/bg.jpg", i.backdropUrl);
        assertEquals("https://x/logo.png", i.logoUrl);
        assertTrue(i.galleryUrls.size() >= 3);
    }
    @Test public void performerImagesLiveOnShare() {
        Smb.Entry e = new Smb.Entry();
        e.path = "Adult/Scene.mp4"; e.name = "Scene.mp4";
        e.parsed = new Parser.Parsed(); e.parsed.kind = Parser.Kind.ADULT;
        assertTrue(ShareMeta.performerFile(e, 0, "jpg").startsWith(".atlas-media/performers/"));
        assertTrue(ShareMeta.performerFile(e, 1, "png").endsWith("-1.png"));
    }
}
