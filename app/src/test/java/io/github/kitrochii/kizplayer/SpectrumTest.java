package io.github.kitrochii.kizplayer;

import org.junit.Test;
import static org.junit.Assert.*;

public class SpectrumTest {
    @Test public void toneIsLocatedAtTheSameFrequencyAcrossSampleRates() {
        for (int rate : new int[]{44100, 48000}) {
            float[] data = new float[2048], levels = new float[48];
            for (int i = 0; i < data.length; i++)
                data[i] = (float)(.02 * Math.sin(2 * Math.PI * 1000 * i / rate));
            new Signal.Spectrum(data, rate).compute(levels);
            int peak = 0;
            for (int i = 1; i < levels.length; i++) if (levels[i] > levels[peak]) peak = i;
            assertEquals(25, peak);
            assertTrue(levels[peak] > .5);
            assertEquals(0, levels[47], .001);
        }
    }
}
