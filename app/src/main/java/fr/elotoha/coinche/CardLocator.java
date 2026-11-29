package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Finds oriented indices even when the rest of a card is behind other cards. */
final class CardLocator {
    private static final int MIN_INK = 9;
    private static final int MAX_COMPONENTS = 260;
    private static final int[] EDGES = {-1, 1};
    private static final int[] ANGLE_OFFSETS = {0, -8, 8, -16, 16};
    private static final float[] SIN = new float[ANGLE_OFFSETS.length];
    private static final float[] COS = new float[ANGLE_OFFSETS.length];

    static {
        for (int i = 0; i < ANGLE_OFFSETS.length; i++) {
            double angle = Math.toRadians(ANGLE_OFFSETS[i]);
            SIN[i] = (float) Math.sin(angle);
            COS[i] = (float) Math.cos(angle);
        }
    }

    private final CardReader reader;
    private final int[] lightHistogram = new int[256];
    private final int[] level = new int[256];
    private final int[] mask = new int[CardReader.MASK_HEIGHT];
    private byte[] ink = new byte[0];
    private byte[] light = new byte[0];
    private int[] labels = new int[0];
    private int[] points = new int[0];
    private int width;
    private int height;
    private boolean aligned;

    CardLocator(CardReader reader) {
        this.reader = reader;
    }

    List<Corner> locate(int[] pixels, int width, int height, boolean aligned) {
        this.aligned = aligned;
        this.width = width;
        this.height = height;
        int size = width * height;
        if (labels.length < size) {
            ink = new byte[size];
            light = new byte[size];
            labels = new int[size];
            points = new int[size];
        }
        Arrays.fill(labels, 0, size, 0);
        Arrays.fill(lightHistogram, 0);
        for (int i = 0; i < size; i++) {
            int pixel = pixels[i];
            int r = pixel >> 16 & 255;
            int g = pixel >> 8 & 255;
            int b = pixel & 255;
            lightHistogram[luma(r, g, b)]++;
        }
        int white = 255;
        int brightest = 0;
        while (white > 0 && (brightest += lightHistogram[white]) < size / 30) white--;
        // Lift underexposed paper while keeping the normal thresholds for printed ink.
        float gain = white >= 110 && white < 192 ? Math.min(1.5f, 237f / white) : 1;
        for (int i = 0; i < level.length; i++) level[i] = Math.min(255, Math.round(i * gain));
        for (int i = 0; i < size; i++) {
            int pixel = pixels[i];
            int r = level[pixel >> 16 & 255];
            int g = level[pixel >> 8 & 255];
            int b = level[pixel & 255];
            int value = luma(r, g, b);
            light[i] = (byte) value;
            boolean red = r - g >= 25 && r - b >= 20 && Math.min(g, b) < 165;
            ink[i] = red ? (byte) 2 : value < 132 ? (byte) 1 : 0;
        }

        if (aligned) {
            // On a rectified face only the outside columns can contain printed indices.
            int edge = Math.round(width * .215f);
            int depth = Math.round(height * .24f);
            for (int y = 0; y < height; y++) {
                if (y >= depth && y < height - depth) Arrays.fill(ink, y * width, (y + 1) * width, (byte) 0);
                else Arrays.fill(ink, y * width + edge, (y + 1) * width - edge, (byte) 0);
            }
        }
        var components = components(size);
        var candidates = new ArrayList<Candidate>();
        for (Component suit : components) {
            if (suit.span() < 6 || suit.count() < 20 || (!aligned && !hasLightMargin(suit))) continue;
            for (Component rank : components) {
                if (rank == suit || rank.color != suit.color || (aligned && !sameIndex(rank, suit))) continue;
                float x = rank.centerX - suit.centerX;
                float y = rank.centerY - suit.centerY;
                float d2 = x * x + y * y;
                if (d2 < square(suit.span() * .66f) || d2 > square(suit.span() * 3.15f)
                        || rank.span() < suit.span() * .56f || rank.span() > suit.span() * 2.6f
                        || rank.count() > suit.count() * 3) continue;
                Candidate simple = evaluate(rank, null, suit);
                if (simple != null) candidates.add(simple);
                if (rank.count() > suit.count() * 1.4f) continue;
                // The ten can have disconnected digits. Try both strokes as one rank.
                for (Component other : components) {
                    if (other.id <= rank.id || other.id == suit.id || other.color != rank.color
                            || other.span() < rank.span() * .64f || other.span() > rank.span() * 1.56f
                            || other.count() > suit.count() * 1.4f
                            || (aligned && !sameIndex(other, suit))
                            || distanceSquared(rank, other) > square(rank.span() * 1.16f)
                            || distanceSquared(suit, other) > square(suit.span() * 3.15f)) continue;
                    Candidate ten = evaluate(rank, other, suit);
                    if (ten != null) candidates.add(ten);
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score));
        var corners = new ArrayList<Corner>();
        boolean[] used = new boolean[components.stream().mapToInt(Component::id).max().orElse(0) + 1];
        for (Candidate candidate : candidates) {
            if (used[candidate.rank] || used[candidate.suit] || used[candidate.secondRank]) continue;
            used[candidate.rank] = true;
            used[candidate.suit] = true;
            if (candidate.secondRank != 0) used[candidate.secondRank] = true;
            corners.add(candidate.corner);
            if (corners.size() == 48) break;
        }
        return corners;
    }

    private ArrayList<Component> components(int size) {
        var result = new ArrayList<Component>();
        int end = 0;
        int id = 0;
        int limit = Math.min(width, height) / 5;
        for (int index = 0; index < size; index++) {
            byte color = ink[index];
            if (color == 0 || labels[index] != 0) continue;
            int start = end;
            labels[index] = ++id;
            points[end++] = index;
            int left = width;
            int top = height;
            int right = 0;
            int bottom = 0;
            long sumX = 0;
            long sumY = 0;
            for (int cursor = start; cursor < end; cursor++) {
                int point = points[cursor];
                int x = point % width;
                int y = point / width;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
                sumX += x;
                sumY += y;
                // Eight neighbors keep diagonal strokes connected at small scales.
                for (int dy = Math.max(-1, -y); dy <= Math.min(1, height - 1 - y); dy++) {
                    for (int dx = Math.max(-1, -x); dx <= Math.min(1, width - 1 - x); dx++) {
                        int neighbor = point + dy * width + dx;
                        if (ink[neighbor] == color && labels[neighbor] == 0) {
                            labels[neighbor] = id;
                            points[end++] = neighbor;
                        }
                    }
                }
            }
            int count = end - start;
            int w = right - left + 1;
            int h = bottom - top + 1;
            if (count >= MIN_INK && Math.min(w, h) >= 1 && Math.max(w, h) <= limit
                    && left > 0 && top > 0 && right < width - 1 && bottom < height - 1) {
                result.add(new Component(id, start, end, (float) sumX / count, (float) sumY / count,
                        left, top, right, bottom, color));
            }
        }
        if (result.size() > MAX_COMPONENTS) {
            result.sort(Comparator.comparingInt(Component::count).reversed());
            result.subList(MAX_COMPONENTS, result.size()).clear();
        }
        return result;
    }

    private boolean hasLightMargin(Component component) {
        int margin = Math.max(2, Math.round(component.span() * .18f));
        int left = component.left - margin;
        int right = component.right + margin;
        int top = component.top - margin;
        int bottom = component.bottom + margin;
        int bright = 0;
        for (int i = 0; i <= 4; i++) {
            int x = left + (right - left) * i / 4;
            int y = top + (bottom - top) * i / 4;
            if (brightness(x, top) >= 149) bright++;
            if (brightness(x, bottom) >= 149) bright++;
            if (brightness(left, y) >= 149) bright++;
            if (brightness(right, y) >= 149) bright++;
        }
        return bright >= 11;
    }

    private boolean sameIndex(Component rank, Component suit) {
        boolean upper = suit.centerY < height / 2f;
        return (rank.centerX < width / 2f) == (suit.centerX < width / 2f)
                && (upper ? rank.centerY < suit.centerY : rank.centerY > suit.centerY);
    }

    private Candidate evaluate(Component rank, Component other, Component suit) {
        float rankX = other == null ? rank.centerX : (rank.centerX + other.centerX) / 2f;
        float rankY = other == null ? rank.centerY : (rank.centerY + other.centerY) / 2f;
        float dx = suit.centerX - rankX;
        float dy = suit.centerY - rankY;
        float distance = (float) Math.hypot(dx, dy);
        if (distance < 8) return null;
        if (aligned) {
            dx = 0;
            dy = Math.signum(dy);
        } else {
            dx /= distance;
            dy /= distance;
        }
        if (other != null && Math.abs(dx * (other.centerX - rank.centerX) + dy * (other.centerY - rank.centerY))
                > rank.span() * .52f) return null;

        Candidate best = null;
        for (int angle = 0; angle < (aligned ? 3 : ANGLE_OFFSETS.length); angle++) {
            float downX = dx * COS[angle] - dy * SIN[angle];
            float downY = dx * SIN[angle] + dy * COS[angle];
            Bounds rankBox = project(rank, downX, downY);
            if (other != null) {
                Bounds second = project(other, downX, downY);
                if (Math.min(rankBox.height(), second.height()) / Math.max(rankBox.height(), second.height()) < .72f
                        || Math.abs(rankBox.centerY() - second.centerY()) > rankBox.height() * .25f) continue;
                rankBox = rankBox.union(second);
            }
            Bounds suitBox = project(suit, downX, downY);
            float symbolHeight = suitBox.height();
            float gap = suitBox.top - rankBox.bottom;
            if (rankBox.height() < symbolHeight * .89f || rankBox.height() > symbolHeight * 2.9f
                    || gap < -symbolHeight * .08f || gap > symbolHeight * 1.10f
                    || Math.abs(rankBox.centerX() - suitBox.centerX()) > symbolHeight * (aligned ? .58f : .40f)
                    || suitBox.aspect() < .54f || suitBox.aspect() > 1.52f
                    || rankBox.aspect() < .22f || rankBox.aspect() > 1.95f) continue;

            int secondId = other == null ? 0 : other.id;
            int rankInk = rank.count() + (other == null ? 0 : other.count());
            if (rankInk > .65f * rankBox.height() * rankBox.width()) continue;
            boolean red = suit.color == 2;
            CardReader.Match suitMatch = match(suitBox, downX, downY, suit.id, 0, true, red);
            boolean suitRecognized = suitMatch.distance() <= (aligned ? .265f : .23f)
                    && suitMatch.margin() >= (aligned ? .013f : .023f);
            Border border = aligned ? Border.NONE : findBorder(rankBox, symbolHeight, downX, downY);
            boolean shapeLocated = border.endSupport >= 6 && border.sideSupport >= 6;
            if (!suitRecognized && (!shapeLocated || other != null)) continue;
            CardReader.Match rankMatch = match(rankBox, downX, downY, rank.id, secondId, false, red);
            if (rankMatch.label() >= 8 || (other != null && rankMatch.label() != 3)) continue;
            float score = rankMatch.distance() + suitMatch.distance();
            float centerX = (rankBox.centerX() + suitBox.centerX()) / 2;
            float centerY = (rankBox.top + suitBox.bottom) / 2;
            // Interior suit artwork can resemble a rank. Require a nearby end of the
            // card for filled shapes or weaker readings.
            float fill = rankInk / (rankBox.height() * rankBox.width());
            boolean composedTen = other != null && rankMatch.margin() >= .09f;
            boolean reliableShape = score < .32f && fill < .57f && rankMatch.distance() < .205f;
            // A fragment of a ten can look like a narrow jack.
            float maxRankDistance = composedTen ? .31f
                    : rankMatch.label() == 4 && rankBox.aspect() < .76f ? .22f : (aligned ? .29f : .26f);
            boolean recognized = suitRecognized && (aligned || reliableShape || border.endSupport >= 4)
                    && rankMatch.distance() <= maxRankDistance
                    && rankMatch.margin() >= (aligned ? .015f : .024f)
                    && score < (aligned || composedTen ? .49f : .43f);
            if (!recognized && (other != null || !shapeLocated)) continue;
            float px = centerX * downY + centerY * downX;
            float py = -centerX * downX + centerY * downY;
            float span = suitBox.bottom - rankBox.top + 1;
            score += .035f * Math.abs(1.38f - rankBox.height() / symbolHeight) + .007f * angle
                    - .008f * (border.endSupport + border.sideSupport) - (composedTen ? .065f : 0);
            if (!recognized) score += .3f;
            boolean hasEdges = border.endSupport >= 4 && border.sideSupport >= 4;
            Corner corner = new Corner(recognized ? (suitMatch.label() - 8) * 8 + rankMatch.label() : -1,
                    px / width, py / height, downX, downY, span / width, score,
                    hasEdges ? (border.x * downY + border.y * downX) / width : 0,
                    hasEdges ? (-border.x * downX + border.y * downY) / height : 0,
                    hasEdges ? border.outside : 0);
            if (best == null || score < best.score) best = new Candidate(corner, rank.id, secondId, suit.id, score);
        }
        return best;
    }

    private Border findBorder(Bounds rank, float scale, float dx, float dy) {
        Border best = new Border(0, 0, 0, 0, 0);
        float delta = Math.max(1.2f, .14f * scale);
        for (int outside : EDGES) {
            int endSupport = 0;
            float end = 0;
            for (float offset = .16f; offset <= 1.15f; offset += .16f) {
                float y = rank.top - offset * scale;
                int votes = 0;
                for (int step = 0; step < 7; step++) {
                    float x = rank.centerX() - outside * scale * (.15f + step * .32f);
                    if (edge(x, y + delta, x, y - delta, dx, dy)) votes++;
                }
                if (votes > endSupport) {
                    endSupport = votes;
                    end = y;
                }
            }
            int sideSupport = 0;
            float side = 0;
            for (float offset = .65f; offset <= 2.0f; offset += .16f) {
                float x = rank.centerX() + outside * offset * scale;
                int votes = 0;
                for (int step = 0; step < 7; step++) {
                    float y = rank.top + scale * (.3f + step * .44f);
                    if (edge(x - outside * delta, y, x + outside * delta, y, dx, dy)) votes++;
                }
                if (votes > sideSupport) {
                    sideSupport = votes;
                    side = x;
                }
            }
            if (endSupport + sideSupport > best.endSupport + best.sideSupport) {
                best = new Border(side, end, outside, endSupport, sideSupport);
            }
        }
        return best;
    }

    private boolean edge(float insideX, float insideY, float outsideX, float outsideY, float dx, float dy) {
        int inside = brightness(Math.round(insideX * dy + insideY * dx), Math.round(-insideX * dx + insideY * dy));
        int outside = brightness(Math.round(outsideX * dy + outsideY * dx), Math.round(-outsideX * dx + outsideY * dy));
        return inside >= 147 && outside >= 0 && inside - outside >= 10;
    }

    private Bounds project(Component component, float dx, float dy) {
        float left = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        float top = left;
        float bottom = right;
        for (int i = component.start; i < component.end; i++) {
            int pixel = points[i];
            int x = pixel % width;
            int y = pixel / width;
            float transverse = x * dy - y * dx;
            float longitudinal = x * dx + y * dy;
            left = Math.min(left, transverse);
            right = Math.max(right, transverse);
            top = Math.min(top, longitudinal);
            bottom = Math.max(bottom, longitudinal);
        }
        return new Bounds(left, top, right, bottom);
    }

    private CardReader.Match match(Bounds bounds, float dx, float dy, int first, int second,
                                   boolean suit, boolean red) {
        float stepX = bounds.width() / CardReader.MASK_WIDTH;
        float stepY = bounds.height() / CardReader.MASK_HEIGHT;
        for (int row = 0; row < CardReader.MASK_HEIGHT; row++) {
            float y = bounds.top - .5f + (row + .5f) * stepY;
            float x = bounds.left - .5f + .5f * stepX;
            float imageX = x * dy + y * dx;
            float imageY = -x * dx + y * dy;
            int bits = 0;
            for (int column = 0; column < CardReader.MASK_WIDTH; column++) {
                int px = Math.round(imageX);
                int py = Math.round(imageY);
                if (px >= 0 && px < width && py >= 0 && py < height) {
                    int label = labels[py * width + px];
                    if (label == first || (second != 0 && label == second)) bits |= 1 << column;
                }
                imageX += stepX * dy;
                imageY -= stepX * dx;
            }
            mask[row] = bits;
        }
        return reader.match(mask, bounds.aspect(), suit, red);
    }

    private int brightness(int x, int y) {
        return x < 0 || x >= width || y < 0 || y >= height ? -1 : light[y * width + x] & 255;
    }

    private static int luma(int red, int green, int blue) {
        return (54 * red + 183 * green + 19 * blue) >> 8;
    }

    private static float distanceSquared(Component a, Component b) {
        return square(a.centerX - b.centerX) + square(a.centerY - b.centerY);
    }

    private static float square(float value) {
        return value * value;
    }

    /** x and y are normalized preview coordinates; span is measured relative to the preview width. */
    record Corner(int card, float x, float y, float downX, float downY, float span, float score,
                  float edgeX, float edgeY, int outside) {}

    private record Border(float x, float y, int outside, int endSupport, int sideSupport) {
        static final Border NONE = new Border(0, 0, 0, 0, 0);
    }

    private record Candidate(Corner corner, int rank, int secondRank, int suit, float score) {}

    private record Component(int id, int start, int end, float centerX, float centerY,
                             int left, int top, int right, int bottom, int color) {
        int count() { return end - start; }
        int span() { return Math.max(right - left + 1, bottom - top + 1); }
    }

    private record Bounds(float left, float top, float right, float bottom) {
        float width() { return right - left + 1; }
        float height() { return bottom - top + 1; }
        float centerX() { return (left + right) / 2; }
        float centerY() { return (top + bottom) / 2; }
        float aspect() { return width() / height(); }

        Bounds union(Bounds other) {
            return new Bounds(Math.min(left, other.left), Math.min(top, other.top),
                    Math.max(right, other.right), Math.max(bottom, other.bottom));
        }
    }
}
