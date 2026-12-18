package io.github.kitrochii.kizplayer;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingTest {
    @Test public void restrictLinksAndPreserveIds() {
        assertEquals("V7hbIzqxhaE",MusicSearch.videoId(java.net.URI.create("https://music.youtube.com/watch?v=V7hbIzqxhaE&list=abc")));
        assertEquals("",MusicSearch.videoId(java.net.URI.create("https://notyoutube.com/watch?v=V7hbIzqxhaE")));
        var album = new Playlists.Album("SC");
        album.direct("sc","45719017","channel","Band - Song",210,"");
        assertEquals("kiz://sc/45719017",album.tracks().get(0).key());
        assertFalse(Catalog.matches(album.tracks().get(0), Catalog.Song.match("Band","Song feat. Artist (Remix)",210)));
    }
    @Test public void scSearchRejectsSnippetsAndNormalizesCredits() {
        var songs = MusicSearch.soundcloudRows("""
                {"id":"1","artist":"Band","title":"Song","duration":30}
                {"id":"2","uploader":"channel","title":"Band - Song","duration":215.2}
                """);
        assertEquals(1,songs.size());
        assertEquals(new Catalog.Song("kiz://sc/2","Band","Song",215),songs.get(0));
    }

    @Test public void youtubeMusicRowsKeepRecordingIdsAndDuration() throws Exception {
        JSONObject data = new JSONObject("""
                {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{
                 "contents":[{"musicShelfRenderer":{"contents":[{"musicResponsiveListItemRenderer":{
                   "playlistItemData":{"videoId":"a1234567-X_"},
                   "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"}]}}},
                     {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Band"},{"text":"3:35"}]}}}],
                   "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://example.org/a"}]}}}
                }}]}}]}}}}]}}}
                """);
        assertEquals(new Catalog.Song("kiz://yt/a1234567-X_","Band","Song",215),MusicSearch.youtubeRows(data).get(0));
    }

    @Test public void preferTimeAlignedMatchesWithoutMixingVersions() throws Exception {
        var q = LrcLib.query("Песня (feat. Друг)","Имя - Topic",180000);
        JSONArray rows = new JSONArray("""
                [{"trackName":"Песня (live)","artistName":"Имя","duration":180,"syncedLyrics":"wrong version"},
                 {"trackName":"Песня","artistName":"Имя","duration":194,"syncedLyrics":"wrong timing","plainLyrics":"plain"},
                 {"trackName":"Песня","artistName":"Имя, Друг","duration":182.9,"syncedLyrics":"right"}]
                """);
        assertEquals("right",LrcLib.best(q,rows).text());
        rows.remove(2);
        assertEquals("plain",LrcLib.best(q,rows).text());
        rows.remove(1);
        assertNull(LrcLib.best(q,rows));
    }
    @Test public void rejectAmbiguousFileWithoutArtist() throws Exception {
        JSONArray rows = new JSONArray("""
                [{"trackName":"Song","artistName":"Artist","duration":180,"syncedLyrics":"one"},
                 {"trackName":"Song","artistName":"Other","duration":200,"syncedLyrics":null}]
                """);
        assertNull(LrcLib.best(LrcLib.query("Song.mp3","",180000),rows));
        assertEquals("one",LrcLib.best(LrcLib.query("Artist - Song.flac","",180000),rows).text());
    }
}
