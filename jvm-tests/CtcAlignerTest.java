import com.mich.facelessnative.audio.CtcAligner;
import com.mich.facelessnative.audio.NemoFeatures;
import java.util.Arrays;

/**
 * Pure JVM unit tests for CTC Viterbi forced alignment and NeMo log-mel feature extraction.
 * Runs without Android SDK or external dependencies.
 */
public final class CtcAlignerTest {
    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
    }

    private static float[][] uniformLow(int frames, int vocab) {
        float[][] lp = new float[frames][vocab];
        for (int t = 0; t < frames; t++) Arrays.fill(lp[t], -5.0f);
        return lp;
    }

    public static void main(String[] args) {
        // 1. Simple exact forced alignment of 3 distinct tokens across 9 frames.
        {
            float[][] lp = uniformLow(9, 5);
            int blank = 0;
            // Blank at 0, token 1 at 1-2, blank at 3, token 2 at 4-5, blank at 6, token 3 at 7-8.
            lp[0][0] = -0.01f;
            lp[1][1] = -0.01f; lp[2][1] = -0.01f;
            lp[3][0] = -0.01f;
            lp[4][2] = -0.01f; lp[5][2] = -0.01f;
            lp[6][0] = -0.01f;
            lp[7][3] = -0.01f; lp[8][3] = -0.01f;

            int[][] spans = CtcAligner.alignTokens(lp, new int[] { 1, 2, 3 }, blank);
            check(spans.length == 3, "expected 3 spans");
            check(spans[0][0] == 1 && spans[0][1] == 2, "token 1 span mismatch: " + Arrays.toString(spans[0]));
            check(spans[1][0] == 4 && spans[1][1] == 5, "token 2 span mismatch: " + Arrays.toString(spans[1]));
            check(spans[2][0] == 7 && spans[2][1] == 8, "token 3 span mismatch: " + Arrays.toString(spans[2]));
        }

        // 2. Repeated consecutive token requires blank separation.
        {
            float[][] lp = uniformLow(5, 4);
            lp[0][0] = -0.01f;
            lp[1][2] = -0.01f;
            lp[2][0] = -0.01f;
            lp[3][2] = -0.01f;
            lp[4][0] = -0.01f;
            int[][] spans = CtcAligner.alignTokens(lp, new int[] { 2, 2 }, 0);
            check(spans[0][0] == 1 && spans[0][1] == 1, "first repeat span mismatch");
            check(spans[1][0] == 3 && spans[1][1] == 3, "second repeat span mismatch");
            check(spans[0][1] < spans[1][0], "repeated tokens must be separated by blank frame");
        }

        // 3. alignWords groups tokens into word timestamps in seconds.
        {
            float[][] lp = uniformLow(10, 6);
            for (int t = 0; t < 10; t++) lp[t][0] = -0.1f;
            lp[1][1] = -0.01f; lp[2][2] = -0.01f; // word 0: 1,2
            lp[5][3] = -0.01f; lp[6][4] = -0.01f; lp[7][5] = -0.01f; // word 1: 3,4,5
            double[][] words = CtcAligner.alignWords(lp, new int[][] { { 1, 2 }, { 3, 4, 5 } }, 0, 0.04);
            check(Math.abs(words[0][0] - 0.04) < 1e-6 && Math.abs(words[0][1] - 0.12) < 1e-6, "word 0 timing mismatch");
            check(Math.abs(words[1][0] - 0.20) < 1e-6 && Math.abs(words[1][1] - 0.32) < 1e-6, "word 1 timing mismatch");
        }

        // 4. Too-short audio raises IllegalArgumentException.
        {
            boolean threw = false;
            try {
                CtcAligner.alignTokens(uniformLow(2, 4), new int[] { 1, 1 }, 0);
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            check(threw, "expected IllegalArgumentException when T < L + repeats");
        }

        // 5. bestScore matches Viterbi path score for a simple alignment.
        {
            float[][] lp = uniformLow(4, 3);
            lp[0][0] = -0.1f;
            lp[1][1] = -0.2f;
            lp[2][2] = -0.3f;
            lp[3][0] = -0.4f;
            double score = CtcAligner.bestScore(lp, new int[] { 1, 2 }, 0);
            check(Math.abs(score - (-1.0)) < 1e-4, "expected score -1.0, got " + score);
        }

        // 6. NemoFeatures produces finite [80][frames] log-mel features for a 1-second 440 Hz tone.
        {
            float[] pcm = new float[NemoFeatures.RATE];
            for (int i = 0; i < pcm.length; i++) pcm[i] = (float) Math.sin(2 * Math.PI * 440 * i / NemoFeatures.RATE) * 0.5f;
            float[][] feats = NemoFeatures.compute(pcm);
            check(feats.length == NemoFeatures.MELS, "expected 80 mel bands");
            check(feats[0].length == 101, "expected 101 frames for 1s @ 10ms hop, got " + feats[0].length);
            for (int m = 0; m < feats.length; m++) {
                for (int f = 0; f < feats[m].length; f++) {
                    check(Float.isFinite(feats[m][f]), "non-finite feature value at [" + m + "][" + f + "]");
                }
            }
        }

        System.out.println("ALL " + passed + " JVM UNIT TESTS PASSED.");
    }
}
