package com.superdrizzle.atlasmedia;

import org.junit.Test;
import static org.junit.Assert.*;

public class ParserTest {
    @Test public void movieReleaseName() {
        Parser.Parsed p = Parser.parse("The.Matrix.1999.2160p.BluRay.x265.mkv", "Movies", false);
        assertEquals(Parser.Kind.MOVIE, p.kind);
        assertEquals("The Matrix", p.title);
        assertEquals("1999", p.year);
    }
    @Test public void tvEpisode() {
        Parser.Parsed p = Parser.parse("Breaking.Bad.S01E05.1080p.WEB-DL.mkv", "TV", false);
        assertEquals(Parser.Kind.TV, p.kind);
        assertEquals("Breaking Bad", p.title);
        assertEquals(1, p.season);
        assertEquals(5, p.episode);
    }
    @Test public void tvXEpisode() {
        Parser.Parsed p = Parser.parse("Show Name 2x03 HDTV.mp4", "TV", false);
        assertEquals(Parser.Kind.TV, p.kind);
        assertEquals(2, p.season);
        assertEquals(3, p.episode);
    }
    @Test public void musicArtistTitleAlbum() {
        Parser.Parsed p = Parser.parse("03 - Pink Floyd - Time.flac", "Music/Pink Floyd - The Dark Side of the Moon (1973)", false);
        assertEquals(Parser.Kind.MUSIC, p.kind);
        assertEquals("Pink Floyd", p.artist);
        assertEquals("Time", p.title);
        assertEquals("The Dark Side of the Moon", p.album);
        assertEquals("1973", p.year);
    }
    @Test public void adultOnlyWhenEnabledAndInAdultPath() {
        assertEquals(Parser.Kind.ADULT,
                Parser.parse("Some Scene 2024.mp4", "Adult/Studio", true).kind);
        assertEquals(Parser.Kind.MOVIE,
                Parser.parse("Some Scene 2024.mp4", "Adult/Studio", false).kind);
        assertEquals(Parser.Kind.MOVIE,
                Parser.parse("Normal Movie 2024.mkv", "Movies", true).kind);
    }
    @Test public void photoAndFolderKinds() {
        assertEquals(Parser.Kind.PHOTO, Parser.parse("IMG_0001.jpg", "Photos", false).kind);
        assertEquals(Parser.Kind.MUSIC, Parser.folderKind("Albums", "", false));
        assertEquals(Parser.Kind.TV, Parser.folderKind("Shows", "", false));
        assertEquals(Parser.Kind.FOLDER, Parser.folderKind("Random Stuff", "", false));
    }
    @Test public void cleanTitleStripsJunk() {
        assertEquals("Dune Part Two", Parser.cleanTitle("Dune.Part.Two.2024.1080p.WEBRip.x264-GROUP.mkv")
                .replace(" 2024", ""));
    }
}
