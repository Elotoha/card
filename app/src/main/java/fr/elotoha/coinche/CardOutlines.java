package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Locates the paper outline independently of the artwork and corner indices. */
final class CardOutlines {
    private static final int[] LEVELS = {145, 164, 181, 197, 213, 228};
    private final ArrayList<Card> cards = new ArrayList<>();
    private byte[] light = new byte[0];
    private boolean[] neutral = new boolean[0];
    private boolean[] paperInterior = new boolean[0];
    private int[] marks = new int[0];
    private int[] queue = new int[0];
    private int[] top = new int[0];
    private int[] bottom = new int[0];
    private int width;
    private int height;
    private int step;

    List<Card> find(int[] pixels, int columns, int rows) {
        step = Math.max(columns, rows) >= 480 ? 2 : 1;
        width = columns / step;
        height = rows / step;
        int size = width * height;
        if (light.length < size) {
            light = new byte[size];
            neutral = new boolean[size];
            paperInterior = new boolean[size];
            marks = new int[size];
            queue = new int[size];
        }
        if (top.length < width) {
            top = new int[width];
            bottom = new int[width];
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = pixels[y * step * columns + x * step];
                int r = pixel >> 16 & 255;
                int g = pixel >> 8 & 255;
                int b = pixel & 255;
                int point = y * width + x;
                light[point] = (byte) ((54 * r + 183 * g + 19 * b) >> 8);
                neutral[point] = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 47;
            }
        }
        Arrays.fill(paperInterior, 0, size, false);
        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                int point = y * width + x;
                int center = light[point] & 255;
                paperInterior[point] = neutral[point] && Math.abs(center - (light[point - 1] & 255)) < 15
                        && Math.abs(center - (light[point + 1] & 255)) < 15
                        && Math.abs(center - (light[point - width] & 255)) < 15
                        && Math.abs(center - (light[point + width] & 255)) < 15;
            }
        }
        cards.clear();
        Arrays.fill(marks, 0, size, 0);
        for (int index = 0; index < LEVELS.length; index++) {
            collect(LEVELS[index], 255, index + 1, size, null);
        }
        // A card can also be darker than a white sheet or a reflection behind it.
        collect(157, 190, LEVELS.length + 1, size, null);
        collect(173, 207, LEVELS.length + 2, size, null);
        collect(136, 255, LEVELS.length + 3, size, neutral);
        collect(158, 255, LEVELS.length + 4, size, paperInterior);
        cards.sort(Comparator.comparingDouble(Card::quality).reversed());
        return cards;
    }

    private void collect(int threshold, int ceiling, int scan, int size, boolean[] filter) {
        for (int index = 0; index < size; index++) {
            if (marks[index] == scan || !inRange(index, threshold, ceiling, filter)) continue;
            marks[index] = scan;
            queue[0] = index;
            int end = 1;
            int lowX = width;
            int highX = 0;
            int lowY = height;
            int highY = 0;
            for (int cursor = 0; cursor < end; cursor++) {
                int point = queue[cursor];
                int x = point % width;
                int y = point / width;
                lowX = Math.min(lowX, x);
                highX = Math.max(highX, x);
                lowY = Math.min(lowY, y);
                highY = Math.max(highY, y);
                if (x > 0) end = visit(point - 1, threshold, ceiling, scan, end, filter);
                if (x < width - 1) end = visit(point + 1, threshold, ceiling, scan, end, filter);
                if (y > 0) end = visit(point - width, threshold, ceiling, scan, end, filter);
                if (y < height - 1) end = visit(point + width, threshold, ceiling, scan, end, filter);
            }
            if (end < Math.max(170, size / 520) || end > size * .88
                    || highX - lowX < 17 || highY - lowY < 22 || lowX == 0 || lowY == 0
                    || highX >= width - 1 || highY >= height - 1) continue;
            Arrays.fill(top, lowX, highX + 1, height);
            Arrays.fill(bottom, lowX, highX + 1, -1);
            for (int i = 0; i < end; i++) {
                int x = queue[i] % width;
                int y = queue[i] / width;
                top[x] = Math.min(top[x], y);
                bottom[x] = Math.max(bottom[x], y);
            }
            var card = fit(hull(lowX, highX), end);
            if (card != null) remember(card);
        }
    }

    private int visit(int index, int threshold, int ceiling, int scan, int end, boolean[] filter) {
        if (marks[index] != scan && inRange(index, threshold, ceiling, filter)) {
            marks[index] = scan;
            queue[end++] = index;
        }
        return end;
    }

    private boolean inRange(int index, int threshold, int ceiling, boolean[] filter) {
        int level = light[index] & 255;
        return level >= threshold && level <= ceiling && (filter == null || filter[index]);
    }

    private ArrayList<Point> hull(int minX, int maxX) {
        var hull = new ArrayList<Point>();
        for (int x = minX; x <= maxX; x++) {
            if (top[x] < height) append(hull, new Point(x, top[x]), 0);
        }
        int chainStart = hull.size() - 1;
        for (int x = maxX; x >= minX; x--) {
            if (bottom[x] >= 0) append(hull, new Point(x, bottom[x]), chainStart);
        }
        return hull;
    }

    private static void append(ArrayList<Point> hull, Point next, int start) {
        while (hull.size() >= start + 2
                && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), next) <= 0) {
            hull.remove(hull.size() - 1);
        }
        hull.add(next);
    }

    private Card fit(List<Point> hull, int paper) {
        if (hull.size() < 4) return null;
        Point a = hull.get(0);
        Point c = a;
        float diagonal = 0;
        for (int i = 0; i < hull.size(); i++) {
            for (int j = i + 1; j < hull.size(); j++) {
                Point p = hull.get(i);
                Point q = hull.get(j);
                float length = p.distance2(q);
                if (length > diagonal) {
                    diagonal = length;
                    a = p;
                    c = q;
                }
            }
        }
        Point b = a;
        Point d = c;
        for (Point p : hull) {
            if (cross(a, c, p) < cross(a, c, b)) b = p;
            if (cross(a, c, p) > cross(a, c, d)) d = p;
        }
        float area = (cross(a, b, c) + cross(a, c, d)) / 2;
        if (area <= 0 || paper / area < .23f || paper / area > 1.13f) return null;
        Point[] points = {a, b, c, d};
        float[] side = {a.distance(b), b.distance(c), c.distance(d), d.distance(a)};
        float w = (side[0] + side[2]) / 2;
        float h = (side[1] + side[3]) / 2;
        float ratio = Math.min(w, h) / Math.max(w, h);
        if (ratio < .31f || ratio > .99f || Math.min(w, h) < 21
                || Math.max(side[0], side[2]) > Math.min(side[0], side[2]) * 1.60f
                || Math.max(side[1], side[3]) > Math.min(side[1], side[3]) * 1.60f) return null;
        int totalEdge = 0;
        int sides = 0;
        Point center = a.mix(c, .5f);
        float offset = Math.max(2.1f, Math.min(w, h) * .043f);
        for (int i = 0; i < 4; i++) {
            Point p = points[i];
            Point q = points[(i + 1) % 4];
            Point r = points[(i + 2) % 4];
            float dot = ((p.x - q.x) * (r.x - q.x) + (p.y - q.y) * (r.y - q.y))
                    / (side[i] * side[(i + 1) % 4]);
            if (Math.abs(dot) > .57f) return null;
            int votes = edge(p, q, center, offset);
            if (votes >= 5) sides++;
            totalEdge += votes;
        }
        if (sides < 2 || totalEdge < 17) return null;
        int start = w <= h ? 0 : 1;
        return new Card(points[start].scale(step), points[(start + 1) % 4].scale(step),
                points[(start + 2) % 4].scale(step), points[(start + 3) % 4].scale(step),
                Math.min(w, h) * step, area * step * step, totalEdge - Math.abs(ratio - .69f) * 15);
    }

    private int edge(Point a, Point b, Point center, float offset) {
        int votes = 0;
        for (int i = 1; i <= 10; i++) {
            Point p = a.mix(b, .10f + .073f * i);
            float fraction = offset / Math.max(1, p.distance(center));
            Point inside = p.mix(center, fraction);
            Point outside = p.mix(center, -fraction);
            int paper = lightAt(inside);
            if (paper >= 138 && Math.abs(paper - lightAt(outside)) >= 8) votes++;
        }
        return votes;
    }

    private int lightAt(Point p) {
        int x = Math.max(0, Math.min(width - 1, Math.round(p.x)));
        int y = Math.max(0, Math.min(height - 1, Math.round(p.y)));
        return light[y * width + x] & 255;
    }

    private void remember(Card card) {
        for (int i = 0; i < cards.size(); i++) {
            Card previous = cards.get(i);
            float ratio = card.area / previous.area;
            if (ratio > .73f && ratio < 1.37f
                    && card.center().distance(previous.center()) < Math.min(card.shortSide, previous.shortSide) * .21f) {
                if (card.quality > previous.quality) cards.set(i, card);
                return;
            }
        }
        if (cards.size() < 40) cards.add(card);
    }

    static float cross(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    record Point(float x, float y) {
        Point mix(Point to, float fraction) {
            return new Point(x + (to.x - x) * fraction, y + (to.y - y) * fraction);
        }

        Point scale(float scale) { return new Point(x * scale, y * scale); }
        float distance2(Point other) { return (x - other.x) * (x - other.x) + (y - other.y) * (y - other.y); }
        float distance(Point other) { return (float) Math.sqrt(distance2(other)); }
    }

    record Card(Point a, Point b, Point c, Point d, float shortSide, float area, float quality) {
        Point center() { return a.mix(c, .5f); }

        boolean nearSquare() {
            return a.distance(b) + c.distance(d) > .76f * (b.distance(c) + d.distance(a));
        }

        Card rotate() { return new Card(b, c, d, a, shortSide, area, quality); }

        boolean contains(Point p) {
            return cross(a, b, p) >= 0 && cross(b, c, p) >= 0
                    && cross(c, d, p) >= 0 && cross(d, a, p) >= 0;
        }
    }
}
