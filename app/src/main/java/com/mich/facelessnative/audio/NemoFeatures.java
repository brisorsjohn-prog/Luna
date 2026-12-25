package com.mich.facelessnative.audio;

/**
 * NeMo-style log-mel features for the CTC model: 16 kHz mono float samples in [-1, 1],
 * pre-emphasis 0.97, 25 ms Hann window (400 samples, padded to 512), 10 ms hop,
 * 80 Slaney mel bands, log(x + 2^-24), then per-feature mean/variance normalisation.
 * Output is [80][frames].
 */
public final class NemoFeatures {
    public static final int RATE = 16000;
    public static final int N_FFT = 512;
    public static final int WIN = 400;
    public static final int HOP = 160;
    public static final int MELS = 80;
    private static final double PREEMPH = 0.97;
    private static final double LOG_GUARD = 5.960464477539063e-08; // 2^-24

    private static final double[] WINDOW = new double[N_FFT];
    private static final double[][] FILTERS = buildFilters();

    static {
        // Periodic Hann window of length WIN, zero-padded to N_FFT (centred).
        int left = (N_FFT - WIN) / 2;
        for (int i = 0; i < WIN; i++) WINDOW[left + i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / WIN);
    }

    private NemoFeatures() {}

    /** Hz -> mel, Slaney (linear below 1 kHz, log above). */
    static double hzToMel(double hz) {
        double fSp = 200.0 / 3;
        double minLogHz = 1000.0, minLogMel = minLogHz / fSp;
        double logStep = Math.log(6.4) / 27.0;
        return hz < minLogHz ? hz / fSp : minLogMel + Math.log(hz / minLogHz) / logStep;
    }

    static double melToHz(double mel) {
        double fSp = 200.0 / 3;
        double minLogHz = 1000.0, minLogMel = minLogHz / fSp;
        double logStep = Math.log(6.4) / 27.0;
        return mel < minLogMel ? mel * fSp : minLogHz * Math.exp(logStep * (mel - minLogMel));
    }

    private static double[][] buildFilters() {
        int bins = N_FFT / 2 + 1;
        double[] fftFreqs = new double[bins];
        for (int i = 0; i < bins; i++) fftFreqs[i] = i * (double) RATE / N_FFT;
        double melMin = hzToMel(0), melMax = hzToMel(RATE / 2.0);
        double[] hz = new double[MELS + 2];
        for (int i = 0; i < hz.length; i++) hz[i] = melToHz(melMin + (melMax - melMin) * i / (MELS + 1));
        double[][] f = new double[MELS][bins];
        for (int m = 0; m < MELS; m++) {
            double lo = hz[m], mid = hz[m + 1], hi = hz[m + 2];
            double norm = 2.0 / (hi - lo); // Slaney area normalisation
            for (int b = 0; b < bins; b++) {
                double x = fftFreqs[b];
                double up = (x - lo) / (mid - lo), down = (hi - x) / (hi - mid);
                f[m][b] = Math.max(0, Math.min(up, down)) * norm;
            }
        }
        return f;
    }

    /** In-place iterative radix-2 FFT. re and im have length N_FFT. */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            for (int i = 0; i < n; i += len) {
                for (int k = 0; k < len / 2; k++) {
                    double wr = Math.cos(ang * k), wi = Math.sin(ang * k);
                    int a = i + k, b = i + k + len / 2;
                    double xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                }
            }
        }
    }

    /** Returns features[80][frames]. */
    public static float[][] compute(float[] samples) {
        int n = samples.length;
        // Pre-emphasis.
        double[] x = new double[n];
        for (int i = 0; i < n; i++) x[i] = samples[i] - (i == 0 ? 0 : PREEMPH * samples[i - 1]);
        // Centre with reflection padding of N_FFT / 2 on each side.
        int pad = N_FFT / 2;
        double[] padded = new double[n + 2 * pad];
        for (int i = 0; i < padded.length; i++) {
            int src = i - pad;
            if (src < 0) src = -src;
            if (src >= n) src = 2 * (n - 1) - src;
            padded[i] = (n == 0) ? 0 : x[Math.max(0, Math.min(n - 1, src))];
        }
        int frames = n == 0 ? 0 : 1 + n / HOP;
        int bins = N_FFT / 2 + 1;
        double[][] logMel = new double[MELS][frames];
        double[] re = new double[N_FFT], im = new double[N_FFT];
        double[] power = new double[bins];
        for (int t = 0; t < frames; t++) {
            int start = t * HOP;
            for (int i = 0; i < N_FFT; i++) {
                int idx = start + i;
                re[i] = idx < padded.length ? padded[idx] * WINDOW[i] : 0;
                im[i] = 0;
            }
            fft(re, im);
            for (int b = 0; b < bins; b++) power[b] = re[b] * re[b] + im[b] * im[b];
            for (int m = 0; m < MELS; m++) {
                double sum = 0;
                for (int b = 0; b < bins; b++) sum += FILTERS[m][b] * power[b];
                logMel[m][t] = Math.log(sum + LOG_GUARD);
            }
        }
        // Per-feature normalisation over time.
        float[][] out = new float[MELS][frames];
        for (int m = 0; m < MELS; m++) {
            double mean = 0;
            for (int t = 0; t < frames; t++) mean += logMel[m][t];
            mean /= Math.max(1, frames);
            double var = 0;
            for (int t = 0; t < frames; t++) var += (logMel[m][t] - mean) * (logMel[m][t] - mean);
            double std = Math.sqrt(var / Math.max(1, frames - 1));
            for (int t = 0; t < frames; t++) out[m][t] = (float) ((logMel[m][t] - mean) / (std + 1e-5));
        }
        return out;
    }
}
