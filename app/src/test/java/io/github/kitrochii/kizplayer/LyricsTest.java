package io.github.kitrochii.kizplayer;

import org.junit.Test;
import static org.junit.Assert.*;

public class LyricsTest {
    @Test public void desktopTiming() {
        Lyrics l = new Lyrics("\ufeff[00:09.2][00:01:50]chorus\n[00:04.005]verse\n[offset:+120]", 10000);
        assertEquals(-1, l.current(1379));
        assertEquals(0, l.current(1380));
        assertEquals(3885, l.lines.get(1).ms());
        assertEquals("chorus", l.lines.get(l.current(9080)).text());
    }

    @Test public void plainTextAndUnicode() {
        Lyrics l = new Lyrics("🎵 intro\nsecond", 6000);
        assertEquals("🎵▌", l.reveal(0, 0, 6000, 0));
        assertEquals(1, l.current(3000));
        assertEquals("second", l.reveal(1, 3000, 6000, 2));
    }
}
