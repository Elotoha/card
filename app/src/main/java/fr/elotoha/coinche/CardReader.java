package fr.elotoha.coinche;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;

/** Compares rectified glyphs with the bundled rank and suit masks. */
final class CardReader {
    static final int MASK_WIDTH = 24;
    static final int MASK_HEIGHT = 32;

    private final ArrayList<Template> templates = new ArrayList<>();
    private final float[] scores = new float[19];
    private final int[] exterior = new int[MASK_HEIGHT];
    private final int[] zero = new int[MASK_HEIGHT];
    private final int[] columns = new int[MASK_WIDTH];

    CardReader(InputStream stream) throws IOException {
        try (DataInputStream source = new DataInputStream(new BufferedInputStream(stream))) {
            for (int label; (label = source.read()) >= 0; ) {
                if (label >= scores.length) throw new IOException("Indice de carte invalide");
                float aspect = source.readFloat();
                int[] pixels = new int[MASK_HEIGHT];
                for (int y = 0; y < MASK_HEIGHT; y++) pixels[y] = source.readInt();
                templates.add(new Template(label, aspect, pixels));
            }
            if (templates.isEmpty()) throw new IOException("Aucun modèle de carte");
        }
    }

    Match match(int[] mask, float aspect, boolean suit, boolean red) {
        if (!suit && aspect >= .51f && isTen(mask)) return new Match(3, .085f, .15f);
        Arrays.fill(scores, Float.POSITIVE_INFINITY);
        boolean hole = !suit && hasHole(mask);
        boolean narrowStroke = !suit && aspect < .55f && !hasHook(mask);
        for (Template template : templates) {
            int label = template.label;
            boolean suitTemplate = label >= 8 && label < 12;
            if (suitTemplate != suit || (suit && Game.red(label - 8) != red)) continue;
            float ratio = Math.max(aspect / template.aspect, template.aspect / aspect);
            float ratioPenalty = (ratio - 1) * .18f;
            if (!suit && ((label == 7 && !hole) || (label == 4 && (hole || narrowStroke)))) ratioPenalty += .15f;
            if (ratioPenalty >= scores[label]) continue;
            int difference = 0;
            for (int y = 0; y < MASK_HEIGHT; y++) {
                difference += Integer.bitCount(mask[y] ^ template.rows[y]);
            }
            scores[label] = Math.min(scores[label], ratioPenalty + (float) difference / (MASK_WIDTH * MASK_HEIGHT));
        }
        int best = 0;
        for (int i = 1; i < scores.length; i++) {
            if (scores[i] < scores[best]) best = i;
        }
        float runnerUp = Float.POSITIVE_INFINITY;
        for (int i = 0; i < scores.length; i++) {
            if (i != best) runnerUp = Math.min(runnerUp, scores[i]);
        }
        return new Match(best, scores[best], runnerUp - scores[best]);
    }

    private boolean isTen(int[] mask) {
        Arrays.fill(columns, 0);
        for (int row : mask) {
            for (int bits = row; bits != 0; bits &= bits - 1) columns[Integer.numberOfTrailingZeros(bits)]++;
        }
        int tall = Math.max(columns[0], columns[1]);
        for (int split = 3; split <= MASK_WIDTH * .46f; split++) {
            tall = Math.max(tall, columns[split - 1]);
            if (tall < MASK_HEIGHT * .74f || columns[split] > MASK_HEIGHT * .17f) continue;
            int right = ~((1 << (split + 1)) - 1);
            int strokeHeight = 0;
            for (int y = 0; y < MASK_HEIGHT; y++) {
                zero[y] = mask[y] & right;
                if (zero[y] != 0) strokeHeight++;
            }
            if (strokeHeight >= MASK_HEIGHT * .84f && hasHole(zero)) return true;
        }
        return false;
    }

    private static boolean hasHook(int[] mask) {
        return meanColumn(mask, 8, 19) - meanColumn(mask, 22, 29) > 1.8f;
    }

    private static float meanColumn(int[] mask, int from, int to) {
        int sum = 0;
        int count = 0;
        for (int y = from; y < to; y++) {
            for (int row = mask[y]; row != 0; row &= row - 1) {
                sum += Integer.numberOfTrailingZeros(row);
                count++;
            }
        }
        return count == 0 ? MASK_WIDTH / 2f : (float) sum / count;
    }

    private boolean hasHole(int[] mask) {
        int full = (1 << MASK_WIDTH) - 1;
        int edges = 1 | 1 << (MASK_WIDTH - 1);
        for (int y = 0; y < MASK_HEIGHT; y++) {
            exterior[y] = (~mask[y]) & (y == 0 || y == MASK_HEIGHT - 1 ? full : edges);
        }
        boolean changed;
        do {
            changed = false;
            for (int y = 0; y < MASK_HEIGHT; y++) {
                int before = exterior[y];
                int reached = before | before << 1 | before >>> 1;
                if (y > 0) reached |= exterior[y - 1];
                if (y < MASK_HEIGHT - 1) reached |= exterior[y + 1];
                exterior[y] = reached & ~mask[y] & full;
                changed |= before != exterior[y];
            }
        } while (changed);
        int interior = 0;
        for (int y = 0; y < MASK_HEIGHT; y++) interior += Integer.bitCount(full & ~(mask[y] | exterior[y]));
        return interior >= 14;
    }

    private record Template(int label, float aspect, int[] rows) {}
    record Match(int label, float distance, float margin) {}
}
