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
    private final float[] scores = new float[12];
    private final int[] exterior = new int[MASK_HEIGHT];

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
        Arrays.fill(scores, Float.POSITIVE_INFINITY);
        boolean hole = !suit && hasHole(mask);
        for (Template template : templates) {
            int label = template.label;
            if ((label >= 8) != suit || (suit && Game.red(label - 8) != red)) continue;
            float ratio = Math.max(aspect / template.aspect, template.aspect / aspect);
            float ratioPenalty = (ratio - 1) * .18f;
            if (!suit && ((label == 7 && !hole) || (label == 4 && hole))) ratioPenalty += .15f;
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
