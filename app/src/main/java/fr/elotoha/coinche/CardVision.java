package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import fr.elotoha.coinche.CardLocator.Corner;
import fr.elotoha.coinche.CardOutlines.Card;
import fr.elotoha.coinche.CardOutlines.Point;

/** Reads full faces from straightened outlines and exposed indices from overlapping cards. */
final class CardVision {
    private static final int CARD_WIDTH = 188;
    private static final int CARD_HEIGHT = 264;

    private final CardOutlines outlines = new CardOutlines();
    private final CardLocator exposed;
    private final CardLocator aligned;
    private final PrintedIndices printed;
    private int[] enlarged = new int[0];
    private final int[] rectified = new int[CARD_WIDTH * CARD_HEIGHT];
    private final int[] votes = new int[32];
    private final float[] scores = new float[32];
    private final Corner[] zones = new Corner[4];

    CardVision(CardReader reader) {
        exposed = new CardLocator(reader);
        aligned = new CardLocator(reader);
        printed = new PrintedIndices(reader);
    }

    List<Corner> locate(int[] pixels, int width, int height) {
        List<Corner> result = locateOnce(pixels, width, height);
        if (Math.max(width, height) <= 560 && result.stream().noneMatch(c -> c.card() >= 0)) {
            enlarge(pixels, width, height);
            List<Corner> retry = locateOnce(enlarged, width * 2, height * 2);
            if (retry.stream().anyMatch(c -> c.card() >= 0)) return retry;
        }
        return result;
    }

    private void enlarge(int[] pixels, int width, int height) {
        int stride = width * 2;
        int size = stride * height * 2;
        if (enlarged.length < size) enlarged = new int[size];
        for (int y = 0; y < height; y++) {
            int row = y * width;
            int next = Math.min(height - 1, y + 1) * width;
            int target = y * 2 * stride;
            for (int x = 0; x < width; x++) {
                int following = Math.min(width - 1, x + 1);
                int tl = pixels[row + x];
                int tr = pixels[row + following];
                int bl = pixels[next + x];
                int br = pixels[next + following];
                enlarged[target] = tl;
                enlarged[target + 1] = average(tl, tr);
                enlarged[target + stride] = average(tl, bl);
                enlarged[target + stride + 1] = average(average(tl, tr), average(bl, br));
                target += 2;
            }
        }
    }

    private static int average(int a, int b) {
        return ((a & 0x00fefefe) + (b & 0x00fefefe)) >>> 1;
    }

    private List<Corner> locateOnce(int[] pixels, int width, int height) {
        List<Card> faces = outlines.find(pixels, width, height);
        List<Corner> loose = exposed.locate(pixels, width, height, false);
        var results = new ArrayList<Corner>();
        var accepted = new ArrayList<Card>();
        for (Card candidate : faces) {
            Card face = candidate;
            Warp warp = new Warp(face);
            rectify(pixels, width, height, warp);
            Corner reading = readFace(face.quality());
            if (reading == null && face.nearSquare()) {
                face = face.rotate();
                warp = new Warp(face);
                rectify(pixels, width, height, warp);
                reading = readFace(face.quality());
            }
            if (reading == null) {
                // Border geometry is still useful when the index cannot be read.
                if (face.quality() >= 23 && loose.stream()
                        .noneMatch(c -> c.card() >= 0 && inside(candidate, c, width, height))) {
                    results.add(map(face, warp, new Corner(-1, .10f, .12f, 0, 1, .29f, .9f, 0, 0, 0),
                            width, height));
                }
                continue;
            }
            accepted.add(face);
            results.add(map(face, warp, reading, width, height));
        }
        for (Corner corner : loose) {
            boolean matched = false;
            for (Card face : accepted) {
                if (inside(face, corner, width, height)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) results.add(corner);
        }
        results.sort(Comparator.comparingDouble(Corner::score));
        return results;
    }

    private static boolean inside(Card face, Corner corner, int width, int height) {
        return face.contains(new Point(corner.x() * width, corner.y() * height));
    }

    private Corner readFace(float outlineQuality) {
        List<Corner> strips = printed.locate(rectified, CARD_WIDTH, CARD_HEIGHT);
        List<Corner> components = aligned.locate(rectified, CARD_WIDTH, CARD_HEIGHT, true);
        strips.addAll(components);
        strips.sort(Comparator.comparingDouble(Corner::score));
        return consensus(strips, outlineQuality);
    }

    private Corner consensus(List<Corner> corners, float outlineQuality) {
        Arrays.fill(zones, null);
        Arrays.fill(votes, 0);
        Arrays.fill(scores, 0);
        for (Corner corner : corners) {
            if (corner.card() < 0) continue;
            int zone = (corner.x() < .5 ? 0 : 1) + (corner.y() < .5 ? 0 : 2);
            if (zones[zone] == null) zones[zone] = corner;
        }
        for (Corner corner : zones) {
            if (corner == null) continue;
            votes[corner.card()]++;
            scores[corner.card()] += corner.score();
        }
        int best = -1;
        for (int card = 0; card < votes.length; card++) {
            if (votes[card] == 0) continue;
            if (best < 0 || votes[card] > votes[best]
                    || (votes[card] == votes[best] && scores[card] < scores[best])) best = card;
        }
        if (best < 0) return null;
        for (int card = 0; card < votes.length; card++) {
            if (card != best && votes[card] == votes[best] && scores[card] - scores[best] < .13f) return null;
        }
        if (votes[best] == 1 && scores[best] > (outlineQuality >= 28 ? .34f : .27f)) return null;
        Corner preferred = null;
        for (Corner corner : zones) {
            if (corner != null && corner.card() == best && (preferred == null || corner.score() < preferred.score())) {
                preferred = corner;
            }
        }
        return preferred;
    }

    private void rectify(int[] pixels, int width, int height, Warp warp) {
        float dx = warp.ax / CARD_WIDTH;
        float dy = warp.ay / CARD_WIDTH;
        float dz = warp.g / CARD_WIDTH;
        for (int row = 0; row < CARD_HEIGHT; row++) {
            float y = (row + .5f) / CARD_HEIGHT;
            float numeratorX = warp.origin.x() + warp.bx * y + .5f * dx;
            float numeratorY = warp.origin.y() + warp.by * y + .5f * dy;
            float denominator = 1 + warp.h * y + .5f * dz;
            for (int column = 0; column < CARD_WIDTH; column++) {
                int px = Math.max(0, Math.min(width - 1, Math.round(numeratorX / denominator)));
                int py = Math.max(0, Math.min(height - 1, Math.round(numeratorY / denominator)));
                rectified[row * CARD_WIDTH + column] = pixels[py * width + px];
                numeratorX += dx;
                numeratorY += dy;
                denominator += dz;
            }
        }
    }

    private static Corner map(Card face, Warp warp, Corner index, int width, int height) {
        float x = index.x();
        float y = index.y();
        Point center = warp.at(x, y);
        boolean top = y < .5f;
        boolean left = x < .5f;
        Point edge = top ? (left ? face.a() : face.b()) : (left ? face.d() : face.c());
        Point sample = warp.at(x, y + (top ? .10f : -.10f));
        float length = sample.distance(center);
        float dx = (sample.x() - center.x()) / length;
        float dy = (sample.y() - center.y()) / length;
        float span = index.span() * length / width * CARD_WIDTH / CARD_HEIGHT * 10;
        int outside = left == top ? -1 : 1;
        return new Corner(index.card(), center.x() / width, center.y() / height, dx, dy, span,
                index.score() - .12f, edge.x() / width, edge.y() / height, outside);
    }

    /** Maps the unit rectangle onto the observed card under perspective. */
    private static final class Warp {
        private final Point origin;
        private final float ax;
        private final float ay;
        private final float bx;
        private final float by;
        private final float g;
        private final float h;

        Warp(Card card) {
            origin = card.a();
            Point b = card.b();
            Point c = card.c();
            Point d = card.d();
            float x1 = b.x() - c.x();
            float x2 = d.x() - c.x();
            float y1 = b.y() - c.y();
            float y2 = d.y() - c.y();
            float x3 = origin.x() - b.x() + c.x() - d.x();
            float y3 = origin.y() - b.y() + c.y() - d.y();
            float determinant = x1 * y2 - x2 * y1;
            g = (x3 * y2 - x2 * y3) / determinant;
            h = (x1 * y3 - x3 * y1) / determinant;
            ax = b.x() - origin.x() + g * b.x();
            ay = b.y() - origin.y() + g * b.y();
            bx = d.x() - origin.x() + h * d.x();
            by = d.y() - origin.y() + h * d.y();
        }

        Point at(float x, float y) {
            float denominator = g * x + h * y + 1;
            return new Point((ax * x + bx * y + origin.x()) / denominator,
                    (ay * x + by * y + origin.y()) / denominator);
        }
    }
}
