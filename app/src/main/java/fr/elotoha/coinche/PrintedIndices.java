package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.List;

import fr.elotoha.coinche.CardLocator.Corner;

/** Reads the printed index strips after the entire card has been straightened. */
final class PrintedIndices {
    private static final float[] STRIPS = {.155f, .19f, .225f};
    private final CardReader reader;
    private final int[] mask = new int[CardReader.MASK_HEIGHT];
    private byte[] ink = new byte[0];

    PrintedIndices(CardReader reader) {
        this.reader = reader;
    }

    List<Corner> locate(int[] pixels, int width, int height) {
        var found = new ArrayList<Corner>(4);
        for (int end = 0; end < 2; end++) {
            for (int side = 0; side < 2; side++) {
                Corner best = null;
                for (float fraction : STRIPS) {
                    Corner candidate = read(pixels, width, height, end != 0, side != 0, fraction);
                    if (candidate != null && (best == null || candidate.score() < best.score())) best = candidate;
                }
                if (best != null) found.add(best);
            }
        }
        return found;
    }

    private Corner read(int[] pixels, int width, int height, boolean reverse, boolean right, float fraction) {
        int w = Math.round(width * fraction);
        int h = Math.round(height * .251f);
        int startX = right ? width - w : 0;
        if (ink.length < w * h) ink = new byte[w * h];
        int paper = background(pixels, width, height, reverse, startX, w, h);
        if (paper < 115) return null;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int pixel = pixel(pixels, width, height, reverse, startX + x, y);
                int r = pixel >> 16 & 255;
                int g = pixel >> 8 & 255;
                int b = pixel & 255;
                boolean red = r - g >= 22 && r - b >= 18 && g < paper - 24;
                int gray = (54 * r + 183 * g + 19 * b) >> 8;
                ink[y * w + x] = red ? (byte) 2 : gray < Math.min(151, paper - 42) ? (byte) 1 : 0;
            }
        }

        Corner best = null;
        for (int color = 1; color <= 2; color++) {
            var bands = new ArrayList<Band>(4);
            for (int y = 3; y < h - 2; y++) {
                if (count(y, w, color) < 2) continue;
                int top = y;
                while (y + 1 < h && count(y + 1, w, color) >= 2) y++;
                Band band = bounds(top, y, w, color);
                if (band != null && band.height() >= 6) bands.add(band);
            }
            for (int i = 1; i < bands.size(); i++) {
                Band rank = bands.get(i - 1);
                Band suit = bands.get(i);
                int gap = suit.top - rank.bottom;
                if (rank.top > height * .106f || rank.height() < suit.height() * .87f
                        || rank.height() > suit.height() * 3.1f || gap > suit.height() * 1.16f
                        || suit.aspect() < .53f || suit.aspect() > 1.57f
                        || Math.abs(rank.center() - suit.center()) > Math.max(3, suit.width() * .55f)) continue;
                var rankMatch = match(rank, w, color, false);
                if (rankMatch.label() >= 8 || rankMatch.distance() > .275f || rankMatch.margin() < .015f) continue;
                var suitMatch = match(suit, w, color, true);
                if (suitMatch.distance() > .245f || suitMatch.margin() < .016f) continue;
                float score = rankMatch.distance() + suitMatch.distance();
                if (score > .435f || (best != null && best.score() <= score)) continue;
                float x = (startX + (rank.center() + suit.center()) / 2) / width;
                float y = (rank.top + suit.bottom) / (2f * height);
                best = new Corner((suitMatch.label() - 8) * 8 + rankMatch.label(),
                        reverse ? 1 - x : x, reverse ? 1 - y : y, 0, reverse ? -1 : 1,
                        (float) (suit.bottom - rank.top + 1) / width, score, 0, 0, 0);
            }
        }
        return best;
    }

    private Band bounds(int top, int bottom, int width, int color) {
        int left = width;
        int right = -1;
        int pixels = 0;
        for (int y = top; y <= bottom; y++) {
            for (int x = 1; x < width - 1; x++) {
                if (ink[y * width + x] != color) continue;
                left = Math.min(left, x);
                right = Math.max(right, x);
                pixels++;
            }
        }
        if (left < 2 || right > width - 3 || right - left < 3 || pixels < 12) return null;
        return new Band(left, top, right, bottom);
    }

    private int count(int y, int width, int color) {
        int count = 0;
        for (int x = 1; x < width - 1; x++) if (ink[y * width + x] == color) count++;
        return count;
    }

    private CardReader.Match match(Band band, int width, int color, boolean suit) {
        for (int y = 0; y < CardReader.MASK_HEIGHT; y++) {
            int sourceY = band.top + (2 * y + 1) * band.height() / (2 * CardReader.MASK_HEIGHT);
            int bits = 0;
            for (int x = 0; x < CardReader.MASK_WIDTH; x++) {
                int sourceX = band.left + (2 * x + 1) * band.width() / (2 * CardReader.MASK_WIDTH);
                if (ink[sourceY * width + sourceX] == color) bits |= 1 << x;
            }
            mask[y] = bits;
        }
        return reader.match(mask, band.aspect(), suit, color == 2);
    }

    private static int background(int[] pixels, int width, int height, boolean reverse, int left, int w, int h) {
        int[] samples = new int[25];
        int at = 0;
        for (int y = 1; y <= 5; y++) {
            for (int x = 1; x <= 5; x++) {
                int pixel = pixel(pixels, width, height, reverse, left + x * w / 6, y * h / 6);
                samples[at++] = (54 * (pixel >> 16 & 255) + 183 * (pixel >> 8 & 255) + 19 * (pixel & 255)) >> 8;
            }
        }
        java.util.Arrays.sort(samples);
        return samples[20];
    }

    private static int pixel(int[] pixels, int width, int height, boolean reverse, int x, int y) {
        return reverse ? pixels[(height - 1 - y) * width + width - 1 - x] : pixels[y * width + x];
    }

    private record Band(int left, int top, int right, int bottom) {
        int width() { return right - left + 1; }
        int height() { return bottom - top + 1; }
        float center() { return (left + right) / 2f; }
        float aspect() { return (float) width() / height(); }
    }
}
