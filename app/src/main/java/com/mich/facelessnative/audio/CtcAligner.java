package com.mich.facelessnative.audio;

import java.util.Arrays;

/**
 * CTC forced alignment (Viterbi over blank-extended targets).
 * Pure Java, no Android dependencies, so it can be unit tested on the JVM.
 *
 * logProbs[t][v] is the model's log-probability of token v at frame t.
 * targets are token ids for the transcript, blank is the CTC blank id.
 */
public final class CtcAligner {
    private static final double NEG = -1e300;

    private CtcAligner() {}

    /** Per target token: first and last frame (inclusive) that it occupies. */
    public static int[][] alignTokens(float[][] logProbs, int[] targets, int blank) {
        int T = logProbs.length;
        int L = targets.length;
        if (L == 0) return new int[0][];
        int S = 2 * L + 1;
        int repeats = 0;
        for (int k = 1; k < L; k++) if (targets[k] == targets[k - 1]) repeats++;
        if (T < L + repeats) throw new IllegalArgumentException("Audio too short for this transcript");

        int[] ext = new int[S];
        for (int s = 0; s < S; s++) ext[s] = (s % 2 == 0) ? blank : targets[s / 2];

        double[][] dp = new double[T][S];
        int[][] back = new int[T][S];
        for (double[] row : dp) Arrays.fill(row, NEG);

        dp[0][0] = logProbs[0][blank];
        if (S > 1) dp[0][1] = logProbs[0][ext[1]];

        for (int t = 1; t < T; t++) {
            for (int s = 0; s < S; s++) {
                double best = dp[t - 1][s];
                int from = s;
                if (s >= 1 && dp[t - 1][s - 1] > best) { best = dp[t - 1][s - 1]; from = s - 1; }
                if (s >= 2 && ext[s] != blank && ext[s] != ext[s - 2] && dp[t - 1][s - 2] > best) {
                    best = dp[t - 1][s - 2];
                    from = s - 2;
                }
                back[t][s] = from;
                dp[t][s] = best <= NEG / 2 ? NEG : best + logProbs[t][ext[s]];
            }
        }

        int end = S - 1;
        if (S > 1 && dp[T - 1][S - 2] > dp[T - 1][S - 1]) end = S - 2;
        if (dp[T - 1][end] <= NEG / 2) throw new IllegalArgumentException("No valid alignment");

        int[] path = new int[T];
        path[T - 1] = end;
        for (int t = T - 1; t > 0; t--) path[t - 1] = back[t][path[t]];

        int[][] spans = new int[L][];
        for (int k = 0; k < L; k++) spans[k] = new int[] { -1, -1 };
        for (int t = 0; t < T; t++) {
            int s = path[t];
            if (s % 2 == 1) {
                int k = s / 2;
                if (spans[k][0] < 0) spans[k][0] = t;
                spans[k][1] = t;
            }
        }
        return spans;
    }

    /** Viterbi score of the best path (for tests). */
    public static double bestScore(float[][] logProbs, int[] targets, int blank) {
        int T = logProbs.length, L = targets.length, S = 2 * L + 1;
        int[] ext = new int[S];
        for (int s = 0; s < S; s++) ext[s] = (s % 2 == 0) ? blank : targets[s / 2];
        double[] prev = new double[S];
        Arrays.fill(prev, NEG);
        prev[0] = logProbs[0][blank];
        if (S > 1) prev[1] = logProbs[0][ext[1]];
        for (int t = 1; t < T; t++) {
            double[] cur = new double[S];
            for (int s = 0; s < S; s++) {
                double best = prev[s];
                if (s >= 1) best = Math.max(best, prev[s - 1]);
                if (s >= 2 && ext[s] != blank && ext[s] != ext[s - 2]) best = Math.max(best, prev[s - 2]);
                cur[s] = best <= NEG / 2 ? NEG : best + logProbs[t][ext[s]];
            }
            prev = cur;
        }
        return Math.max(prev[S - 1], S > 1 ? prev[S - 2] : NEG);
    }

    /**
     * Times for words. wordTokens[w] holds the token ids of word w; words are aligned in order.
     * Returns {start, end} in seconds per word. frameSeconds is the time per model frame.
     */
    public static double[][] alignWords(float[][] logProbs, int[][] wordTokens, int blank, double frameSeconds) {
        int count = 0;
        for (int[] w : wordTokens) count += w.length;
        int[] flat = new int[count];
        int[] owner = new int[count];
        int i = 0;
        for (int w = 0; w < wordTokens.length; w++)
            for (int id : wordTokens[w]) { flat[i] = id; owner[i] = w; i++; }

        int[][] spans = alignTokens(logProbs, flat, blank);
        double[][] out = new double[wordTokens.length][];
        for (int w = 0; w < wordTokens.length; w++) out[w] = new double[] { Double.NaN, Double.NaN };
        for (int k = 0; k < count; k++) {
            int w = owner[k];
            double start = spans[k][0] * frameSeconds;
            double end = (spans[k][1] + 1) * frameSeconds;
            if (Double.isNaN(out[w][0])) out[w][0] = start;
            out[w][1] = end;
        }
        return out;
    }
}
