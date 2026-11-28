package fr.elotoha.coinche;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;

/** Reads the two printed indices in an upright card corner. */
final class CardReader {
    static final int WIDTH = 96;
    static final int HEIGHT = 112;
    private static final int MASK_WIDTH = 24;
    private static final int MASK_HEIGHT = 32;
    private static final int BLACK = 1;
    private static final int RED = 2;

    private final ArrayList<Template> templates = new ArrayList<>();
    private final byte[] ink = new byte[WIDTH * HEIGHT];
    private final int[] histogram = new int[256];
    private final int[] rows = new int[HEIGHT];
    private final int[] mask = new int[MASK_HEIGHT];
    private final float[] scores = new float[12];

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

    int read(int[] pixels) {
        Arrays.fill(histogram, 0);
        for (int pixel : pixels) histogram[luma(pixel)]++;
        int background = 255;
        int above = 0;
        while (background > 0 && (above += histogram[background]) < pixels.length / 5) background--;
        if (background < 145) return -1;
        int dark = Math.min(150, background - 65);
        Arrays.fill(rows, 0);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int index = y * WIDTH + x;
                int pixel = pixels[index];
                int r = pixel >> 16 & 255;
                int g = pixel >> 8 & 255;
                int b = pixel & 255;
                boolean red = r - g >= 28 && r - b >= 22 && Math.min(g, b) < background - 48;
                ink[index] = (byte) (red ? RED : luma(pixel) < dark ? BLACK : 0);
                if (ink[index] != 0) rows[y]++;
            }
        }
        ArrayList<Glyph> glyphs = new ArrayList<>(4);
        for (int y = 1; y < HEIGHT - 1; y++) {
            if (rows[y] == 0) continue;
            int top = y;
            while (y + 1 < HEIGHT && rows[y + 1] != 0) y++;
            Glyph glyph = bounds(top, y);
            if (glyph != null) glyphs.add(glyph);
        }
        int bestCard = -1;
        float bestPair = 0.31f;
        for (int index = 1; index < glyphs.size(); index++) {
            Glyph rank = glyphs.get(index - 1);
            Glyph suit = glyphs.get(index);
            if (rank.color != suit.color || rank.bottom >= HEIGHT * .62
                    || suit.top < HEIGHT * .38 || suit.bottom - rank.top < HEIGHT * .34
                    || suit.top - rank.bottom > HEIGHT * .23
                    || Math.abs(rank.center() - suit.center()) > WIDTH * .14
                    || Math.abs((rank.center() + suit.center()) / 2 - WIDTH / 2f) > WIDTH * .22) {
                continue;
            }
            Match rankMatch = match(rank, false);
            Match suitMatch = match(suit, true);
            if (rankMatch == null || suitMatch == null) continue;
            float confidence = rankMatch.distance + suitMatch.distance;
            if (confidence < bestPair) {
                bestPair = confidence;
                bestCard = (suitMatch.label - 8) * 8 + rankMatch.label;
            }
        }
        return bestCard;
    }

    private static int luma(int pixel) {
        return (54 * (pixel >> 16 & 255) + 183 * (pixel >> 8 & 255) + 19 * (pixel & 255)) >> 8;
    }

    private Glyph bounds(int top, int bottom) {
        if (bottom - top < 9 || bottom - top > HEIGHT * .5 || top < 2 || bottom > HEIGHT - 3) return null;
        int left = WIDTH;
        int right = 0;
        int red = 0;
        int black = 0;
        for (int y = top; y <= bottom; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int color = ink[y * WIDTH + x];
                if (color == 0) continue;
                left = Math.min(left, x);
                right = Math.max(right, x);
                if (color == RED) red++;
                else black++;
            }
        }
        if (right - left < 5 || left < 3 || right > WIDTH - 4 || right - left > WIDTH * .86) return null;
        int total = red + black;
        int color = red > black ? RED : BLACK;
        if (Math.min(red, black) > total * .45 || total < 0.12 * (right - left + 1) * (bottom - top + 1)) return null;
        return new Glyph(left, right, top, bottom, color);
    }

    private Match match(Glyph glyph, boolean suit) {
        int width = glyph.right - glyph.left + 1;
        int height = glyph.bottom - glyph.top + 1;
        float aspect = (float) width / height;
        for (int y = 0; y < MASK_HEIGHT; y++) {
            int sourceY = glyph.top + (2 * y + 1) * height / (2 * MASK_HEIGHT);
            int row = 0;
            for (int x = 0; x < MASK_WIDTH; x++) {
                int sourceX = glyph.left + (2 * x + 1) * width / (2 * MASK_WIDTH);
                if (ink[sourceY * WIDTH + sourceX] != 0) row |= 1 << x;
            }
            mask[y] = row;
        }
        Arrays.fill(scores, Float.POSITIVE_INFINITY);
        for (Template template : templates) {
            int label = template.label;
            if ((label >= 8) != suit) continue;
            if (suit && Game.red(label - 8) != (glyph.color == RED)) continue;
            float ratioPenalty = (float) Math.abs(Math.log(aspect / template.aspect)) * .22f;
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
        float distance = scores[best];
        return distance <= .205f && runnerUp - distance >= .026f ? new Match(best, distance) : null;
    }

    private record Glyph(int left, int right, int top, int bottom, int color) {
        float center() {
            return (left + right) / 2f;
        }
    }

    private record Template(int label, float aspect, int[] rows) {}
    private record Match(int label, float distance) {}
}
