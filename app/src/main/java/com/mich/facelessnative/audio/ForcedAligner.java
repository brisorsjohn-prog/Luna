package com.mich.facelessnative.audio;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Word-level forced alignment of a known script against narration audio.
 * Model: NeMo Conformer-CTC small (English, 1025 SentencePiece BPE tokens), run with ONNX Runtime.
 * Output: for every whitespace-separated word, {start, end} in seconds (NaN when it has no speakable letters).
 */
public final class ForcedAligner {
    private static final String BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-ctc-en-conformer-small/resolve/main/";
    private static final String DIR = "nemo-ctc-en-conformer-small";
    /** Single-pass limit (45s at 16 kHz); longer audio is aligned in overlapping chunks to bound memory. */
    private static final int CHUNK_MAX_SAMPLES = 45 * NemoFeatures.RATE;
    private static final int CHUNK_TARGET_SAMPLES = 30 * NemoFeatures.RATE;
    private static final String WORD_PREFIX = "\u2581";

    private final File model;
    private final Map<String, Integer> vocab = new HashMap<>();
    private final int maxTokenLen;
    private final int blank;
    private final int space;

    public ForcedAligner(File modelsDir) throws IOException {
        File dir = new File(modelsDir, DIR);
        model = new File(dir, "model.onnx");
        File tokensFile = new File(dir, "tokens.txt");
        int b = -1, s = -1, maxLen = 1;
        for (String line : Files.readAllLines(tokensFile.toPath(), StandardCharsets.UTF_8)) {
            int sp = line.lastIndexOf(' ');
            if (sp <= 0) continue;
            String symbol = line.substring(0, sp);
            int id = Integer.parseInt(line.substring(sp + 1).trim());
            vocab.put(symbol, id);
            if (!symbol.startsWith("<") && symbol.length() > maxLen) maxLen = symbol.length();
            if (symbol.equals("<blk>")) b = id;
            if (symbol.equals(" ")) s = id;
        }
        if (b < 0) throw new IOException("tokens.txt has no <blk> entry");
        blank = b;
        space = s;
        maxTokenLen = maxLen;
    }

    public static boolean installed(File modelsDir) {
        File dir = new File(modelsDir, DIR);
        return new File(dir, "model.onnx").length() > 0 && new File(dir, "tokens.txt").length() > 0;
    }

    /** Downloads the model files into modelsDir. Only needed once. */
    public static void download(File modelsDir, Consumer<String> status) throws IOException {
        File dir = new File(modelsDir, DIR);
        dir.mkdirs();
        for (String name : new String[] { "tokens.txt", "model.onnx" }) {
            status.accept("Downloading alignment model: " + name + "…");
            File temp = new File(dir, name + ".part");
            URL url = new URL(BASE + name);
            try (InputStream in = url.openStream(); OutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[1 << 16];
                int n;
                while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n);
            }
            if (temp.length() == 0) throw new IOException("Download of " + name + " was empty.");
            Files.move(temp.toPath(), new File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Tokenizes a word against a SentencePiece BPE or character vocabulary using greedy longest-match.
     * Exposed as a pure static helper so it can be unit tested on the JVM without Android/ONNX.
     */
    public static int[] tokenizeWord(String word, Map<String, Integer> vocab, int maxLen) {
        StringBuilder clean = new StringBuilder();
        String lower = word.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '\'') {
                clean.append(c);
            }
        }
        if (clean.length() == 0) return new int[0];

        // Prefer SentencePiece word-start marker (▁) when the vocabulary uses it.
        boolean usesWordMarker = false;
        for (String key : vocab.keySet()) {
            if (key.startsWith(WORD_PREFIX)) { usesWordMarker = true; break; }
        }
        String text = usesWordMarker ? (WORD_PREFIX + clean) : clean.toString();

        List<Integer> ids = new ArrayList<>();
        int pos = 0;
        int len = text.length();
        while (pos < len) {
            int limit = Math.min(len, pos + Math.max(1, maxLen));
            int matchedId = -1;
            int matchedEnd = pos;
            for (int end = limit; end > pos; end--) {
                Integer id = vocab.get(text.substring(pos, end));
                if (id != null) {
                    matchedId = id;
                    matchedEnd = end;
                    break;
                }
            }
            if (matchedId >= 0) {
                ids.add(matchedId);
                pos = matchedEnd;
            } else {
                // Skip unmatched marker or punctuation character cleanly (e.g., lone ▁).
                pos++;
            }
        }
        // If SentencePiece prefix lookup skipped everything, fall back to plain characters.
        if (ids.isEmpty() && usesWordMarker) {
            for (int i = 0; i < clean.length(); i++) {
                Integer id = vocab.get(String.valueOf(clean.charAt(i)));
                if (id != null) ids.add(id);
            }
        }
        int[] out = new int[ids.size()];
        for (int i = 0; i < out.length; i++) out[i] = ids.get(i);
        return out;
    }

    int[] tokenIds(String word) {
        return tokenizeWord(word, vocab, maxTokenLen);
    }

    /** Runs the CTC model on a single chunk of 16 kHz mono samples and returns [frames][vocab] log-probs. */
    private float[][] logProbs(OrtSession session, OrtEnvironment env, float[] samples16k) throws OrtException {
        float[][] feats = NemoFeatures.compute(samples16k);
        int frames = feats.length > 0 ? feats[0].length : 0;
        if (frames == 0) return new float[0][];

        Iterator<String> names = session.getInputNames().iterator();
        String signalName = names.next();
        String lengthName = names.hasNext() ? names.next() : null;

        float[][][] signal = new float[1][NemoFeatures.MELS][frames];
        for (int m = 0; m < NemoFeatures.MELS; m++) {
            System.arraycopy(feats[m], 0, signal[0][m], 0, frames);
        }

        OnnxTensor lengthTensor = null;
        try (OnnxTensor signalTensor = OnnxTensor.createTensor(env, signal)) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put(signalName, signalTensor);
            if (lengthName != null) {
                lengthTensor = OnnxTensor.createTensor(env, new long[] { frames });
                inputs.put(lengthName, lengthTensor);
            }
            try (OrtSession.Result result = session.run(inputs)) {
                Object value = result.get(0).getValue();
                float[][] raw = toFrames(value);
                return logSoftmax(raw);
            }
        } finally {
            if (lengthTensor != null) lengthTensor.close();
        }
    }

    /** Normalizes [1, frames, vocab], [1, vocab, frames], or [frames, vocab] into [frames][vocab]. */
    private float[][] toFrames(Object value) {
        float[][] first;
        if (value instanceof float[][][]) {
            first = ((float[][][]) value)[0];
        } else if (value instanceof float[][]) {
            first = (float[][]) value;
        } else {
            throw new IllegalStateException("Unexpected aligner output type: " + value);
        }
        if (first.length == 0) return first;
        int vocabSize = vocab.size();
        boolean transposed = first.length == vocabSize && first[0].length != vocabSize;
        if (!transposed) return first;
        int t = first[0].length;
        float[][] out = new float[t][first.length];
        for (int v = 0; v < first.length; v++) {
            for (int f = 0; f < t; f++) out[f][v] = first[v][f];
        }
        return out;
    }

    private static float[][] logSoftmax(float[][] x) {
        float[][] out = new float[x.length][];
        for (int t = 0; t < x.length; t++) {
            double max = Double.NEGATIVE_INFINITY;
            for (float v : x[t]) max = Math.max(max, v);
            double sum = 0;
            for (float v : x[t]) sum += Math.exp(v - max);
            double lse = max + Math.log(sum);
            out[t] = new float[x[t].length];
            for (int v = 0; v < x[t].length; v++) out[t][v] = (float) (x[t][v] - lse);
        }
        return out;
    }

    /** Aligns one slice of words to one slice of audio using an open OrtSession. */
    private double[][] alignChunk(OrtSession session, OrtEnvironment env, float[] samples16k, List<String> words, double offsetSec) throws OrtException {
        double seconds = samples16k.length / (double) NemoFeatures.RATE;
        double[][] out = new double[words.size()][];
        for (int w = 0; w < words.size(); w++) out[w] = new double[] { Double.NaN, Double.NaN };

        List<Integer> flat = new ArrayList<>();
        List<Integer> owner = new ArrayList<>();
        for (int w = 0; w < words.size(); w++) {
            int[] ids = tokenIds(words.get(w));
            for (int k = 0; k < ids.length; k++) {
                if (!flat.isEmpty() && owner.get(owner.size() - 1) != w && space >= 0) {
                    flat.add(space);
                    owner.add(-1);
                }
                flat.add(ids[k]);
                owner.add(w);
            }
        }
        if (flat.isEmpty()) return out;

        float[][] lp = logProbs(session, env, samples16k);
        if (lp.length == 0) return out;
        int[] targets = new int[flat.size()];
        for (int i = 0; i < targets.length; i++) targets[i] = flat.get(i);

        int repeats = 0;
        for (int k = 1; k < targets.length; k++) if (targets[k] == targets[k - 1]) repeats++;
        if (lp.length < targets.length + repeats) return out;

        int[][] spans = CtcAligner.alignTokens(lp, targets, blank);
        double frameSeconds = seconds / lp.length;
        for (int k = 0; k < targets.length; k++) {
            int w = owner.get(k);
            if (w < 0) continue;
            double start = offsetSec + spans[k][0] * frameSeconds;
            double end = offsetSec + (spans[k][1] + 1) * frameSeconds;
            if (Double.isNaN(out[w][0])) out[w][0] = start;
            out[w][1] = end;
        }
        return out;
    }

    /**
     * Aligns the script words to 16 kHz mono samples.
     * Note: OrtEnvironment.getEnvironment() is a process singleton and is intentionally NOT closed here.
     */
    public double[][] align(float[] samples16k, List<String> words) throws OrtException {
        double[][] out = new double[words.size()][];
        for (int w = 0; w < words.size(); w++) out[w] = new double[] { Double.NaN, Double.NaN };
        if (words.isEmpty() || samples16k.length == 0) return out;

        OrtEnvironment env = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            try (OrtSession session = env.createSession(model.getAbsolutePath(), options)) {
                if (samples16k.length <= CHUNK_MAX_SAMPLES) {
                    return alignChunk(session, env, samples16k, words, 0.0);
                }
                // For long narrations, split proportionally into ~30s chunks to keep peak memory low.
                int chunks = (int) Math.ceil(samples16k.length / (double) CHUNK_TARGET_SAMPLES);
                for (int c = 0; c < chunks; c++) {
                    int s0 = (int) ((long) c * samples16k.length / chunks);
                    int s1 = (int) ((long) (c + 1) * samples16k.length / chunks);
                    int w0 = (int) ((long) c * words.size() / chunks);
                    int w1 = (int) ((long) (c + 1) * words.size() / chunks);
                    if (w1 <= w0 || s1 <= s0) continue;
                    float[] slice = new float[s1 - s0];
                    System.arraycopy(samples16k, s0, slice, 0, s1 - s0);
                    double[][] part = alignChunk(session, env, slice, words.subList(w0, w1), s0 / (double) NemoFeatures.RATE);
                    System.arraycopy(part, 0, out, w0, part.length);
                }
                return out;
            }
        }
    }

    /** Atomic cache write: one "start end" line per word (NaN NaN when unknown). */
    public static void saveCache(File file, double[][] times) throws IOException {
        file.getParentFile().mkdirs();
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (PrintWriter writer = new PrintWriter(tmp, "UTF-8")) {
            for (double[] t : times) writer.println(t[0] + " " + t[1]);
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    public static double[][] loadCache(File file, int words) throws IOException {
        if (!file.isFile()) return null;
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        if (lines.size() != words) return null;
        double[][] out = new double[words][];
        for (int i = 0; i < words; i++) {
            String[] parts = lines.get(i).trim().split("\\s+");
            if (parts.length < 2) return null;
            out[i] = new double[] { Double.parseDouble(parts[0]), Double.parseDouble(parts[1]) };
        }
        return out;
    }

    /** Reads interleaved 16-bit little-endian PCM and returns 16 kHz mono floats (linear resampling). */
    public static float[] toMono16k(File pcm, int rate, int channels) throws IOException {
        long frames = pcm.length() / (2L * channels);
        if (frames <= 0) return new float[0];
        if (frames > Integer.MAX_VALUE) throw new IOException("Audio file is too large to align.");
        float[] mono = new float[(int) frames];
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(pcm)))) {
            byte[] buf = new byte[2 * channels];
            ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
            for (int f = 0; f < frames; f++) {
                in.readFully(buf);
                float sum = 0;
                for (int c = 0; c < channels; c++) sum += bb.getShort(2 * c) / 32768f;
                mono[f] = sum / channels;
            }
        }
        if (rate == NemoFeatures.RATE) return mono;
        int out = (int) (frames * (double) NemoFeatures.RATE / rate);
        float[] res = new float[out];
        double step = rate / (double) NemoFeatures.RATE;
        for (int i = 0; i < out; i++) {
            double pos = i * step;
            int a = (int) pos;
            int b = Math.min(a + 1, mono.length - 1);
            double frac = pos - a;
            res[i] = (float) (mono[a] * (1 - frac) + mono[b] * frac);
        }
        return res;
    }
}
