package io.github.kitrochii.kizplayer;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;
import static io.github.kitrochii.kizplayer.Catalog.Song;

public class OnlineTest {
    @Test public void csvQuotingAndTime() throws Exception {
        List<Song> rows = Playlists.file("\ufeffTrack Name;Artist Name(s);Duration (ms)\r\n"
                +"\"A; \"\"song\"\"\";\"Artist, Guest\";130200\r\nNext;Group;").get(0).tracks();
        assertEquals(2,rows.size());
        assertEquals("A; \"song\"",rows.get(0).title());
        assertEquals("Artist, Guest",rows.get(0).artist());
        assertEquals(130,rows.get(0).seconds());
    }

    @Test public void accountExportKeepsSeparateListsAndIgnoresEpisodes() throws Exception {
        List<Playlists.Album> lists = Playlists.file("""
                {"playlists":[{"name":"First","items":[{"episode":{}},
                  {"track":{"artistName":"Группа","trackName":"Песня"}}]},
                  {"name":"Second","items":[{"track":{"artistName":"artist","trackName":"track"}}]}]}
                """);
        assertEquals(2, lists.size());
        assertEquals("Песня",lists.get(0).tracks().get(0).title());
        assertEquals("Second",lists.get(1).name());
    }

    @Test public void avoidsDifferentVersions() {
        Song original = Song.match("Ёж, Гость","Дождь (feat. Гость)",210);
        assertTrue(Catalog.matches(original,Song.match("еж","Дождь",209)));
        assertFalse(Catalog.matches(original,Song.match("еж","Дождь (live)",209)));
        assertFalse(Catalog.matches(original,Song.match("еж","Дождь",55)));
        assertFalse(Catalog.matches(original,Song.match("ежик","Дождь",209)));
    }

    @Test public void spotifyEmbed() throws Exception {
        Playlists.Album list = Playlists.spotify("""
              <script id="__NEXT_DATA__" type="application/json">
              {"props":{"pageProps":{"state":{"data":{"entity":{"name":"Top","trackList":[
              {"subtitle":"An artist","title":"A song","duration":230000},null]}}}}}}
              </script>
              """);
        assertEquals("Top",list.name());
        assertEquals(230,list.tracks().get(0).seconds());
    }
}
