package io.github.kitrochii.kizplayer;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import java.nio.ByteBuffer;
import static java.lang.Math.*;

/** PCM path: desktop peaking filters, then a mono tap. Never waits for rendering. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class Signal extends BaseAudioProcessor {
    static final int[] HZ = {60, 250, 1000, 4000, 12000};
    static volatile int[] gains = new int[5];
    static volatile boolean visible;
    static volatile Spectrum latest;
    private int[] applied;
    private double[][] history;
    private final double[][] filters = new double[5][4];
    private static final int N = 2048;
    private final float[] mono = new float[N];
    private int index;

    @Override protected AudioFormat onConfigure(AudioFormat in) {
        return in.encoding == C.ENCODING_PCM_16BIT ? in : AudioFormat.NOT_SET;
    }

    @Override protected void onFlush() {
        applied = null;
        index = 0;
        latest = null;
    }

    private void update(int[] db) {
        applied = db;
        history = new double[inputAudioFormat.channelCount][10];
        for (int i = 0; i < HZ.length; i++) {
            double w = 2 * PI * HZ[i] / inputAudioFormat.sampleRate;
            if (db[i] == 0 || w >= .98 * PI) {
                filters[i] = null;
                continue;
            }
            double a = pow(10, db[i] / 40.), alpha = sin(w) / 1.8, k = 1 / (1 + alpha / a);
            filters[i] = new double[]{(1 + alpha * a) * k, -2 * cos(w) * k,
                    (1 - alpha * a) * k, (1 - alpha / a) * k};
        }
    }

    @Override public void queueInput(ByteBuffer input) {
        if (applied != gains) update(gains);
        ByteBuffer output = replaceOutputBuffer(input.remaining());
        int channels = inputAudioFormat.channelCount;
        while (input.hasRemaining()) {
            float sum = 0;
            for (int c = 0; c < channels; c++) {
                double x = input.getShort();
                double[] state = history[c];
                for (int i = 0; i < filters.length; i++) {
                    double[] f = filters[i];
                    if (f == null) continue;
                    double y = f[0] * x + state[2*i];
                    state[2*i] = f[1] * (x - y) + state[2*i+1];
                    state[2*i+1] = f[2] * x - f[3] * y;
                    x = y;
                }
                short sample = (short)max(-32768, min(32767, round(x)));
                output.putShort(sample);
                sum += sample;
            }
            mono[index++] = sum / (32768f * channels);
            if (index == N) {
                if (visible) latest = new Spectrum(mono.clone(), inputAudioFormat.sampleRate);
                index = 0;
            }
        }
        output.flip();
    }

    record Spectrum(float[] samples, int rate) {
        private int bin(int i) {
            return max(1, min(N/2 - 1, (int)(45 * pow(360, i / 48.) * N / rate)));
        }

        void compute(float[] levels) {
            double[] re = new double[N], im = new double[N];
            for (int i = 0; i < N; i++)
                re[Integer.reverse(i) >>> 21] = samples[i] * (.5 - .5 * cos(2 * PI * i / N));
            for (int width = 2; width <= N; width *= 2) {
                for (int k = 0; k < width / 2; k++) {
                    double a = cos(-2 * PI * k / width), b = sin(-2 * PI * k / width);
                    for (int p = k; p < N; p += width) {
                        int q = p + width / 2;
                        double x = a * re[q] - b * im[q], y = b * re[q] + a * im[q];
                        re[q] = re[p] - x;
                        im[q] = im[p] - y;
                        re[p] += x;
                        im[p] += y;
                    }
                }
            }
            for (int i = 0; i < levels.length; i++) {
                int lo = bin(i), hi = max(lo + 1, bin(i + 1));
                double peak = 0;
                for (int k = lo; k < hi; k++) peak = max(peak, re[k]*re[k] + im[k]*im[k]);
                levels[i] = (float)max(levels[i] * .82, min(1, log1p(sqrt(peak) * (1 + .07*i)) / 5.4));
            }
        }
    }
}
