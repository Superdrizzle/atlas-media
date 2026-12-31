package com.superdrizzle.atlasmedia;

import org.junit.Test;
import static org.junit.Assert.*;

public class MetaTest {
    @Test public void epornerTitleMatchScoring() {
        assertEquals(1.0, Meta.titleScore("Studio Scene Title", "Studio Scene Title HD"), 0.001);
        assertTrue(Meta.titleScore("Studio Scene Title", "Completely Different Video") < 0.5);
        assertEquals(0.0, Meta.titleScore("", "Anything"), 0.001);
    }
    @Test public void performerImagesLiveOnShare() {
        Smb.Entry e = new Smb.Entry();
        e.path = "Adult/Scene.mp4"; e.name = "Scene.mp4";
        e.parsed = new Parser.Parsed(); e.parsed.kind = Parser.Kind.ADULT;
        assertTrue(ShareMeta.performerFile(e, 0, "jpg").startsWith(".atlas-media/performers/"));
        assertTrue(ShareMeta.performerFile(e, 1, "png").endsWith("-1.png"));
    }
}
