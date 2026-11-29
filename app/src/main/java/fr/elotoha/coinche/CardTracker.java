package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Follows visible anchors and separates chronological observations from unordered ones. */
final class CardTracker {
    private static final int STABLE_FRAMES = 3;
    private static final int MAX_MISSED = 2;

    private final ArrayList<Track> tracks = new ArrayList<>();
    private final int[] absent = new int[32];
    private int suppressed;
    private int pending;
    private int alone = -1;
    private int aloneFrames;

    Update update(List<CardLocator.Corner> observations, float aspect, int played) {
        for (Track track : tracks) track.seen = false;
        int visibleCards = 0;
        for (CardLocator.Corner corner : observations) {
            if (corner.card() >= 0) visibleCards |= 1 << corner.card();
            Track best = null;
            float bestDistance = Float.POSITIVE_INFINITY;
            for (Track track : tracks) {
                if (track.seen) continue;
                float distance = track.distance(corner, aspect);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = track;
                }
            }
            if (best == null) tracks.add(new Track(corner));
            else best.see(corner);
        }
        int stableCards = 0;
        int recentCards = visibleCards;
        var overlay = new ArrayList<CardLocator.Corner>();
        for (Iterator<Track> iterator = tracks.iterator(); iterator.hasNext(); ) {
            Track track = iterator.next();
            if (!track.seen && ++track.missed > MAX_MISSED) {
                iterator.remove();
                continue;
            }
            int card = track.corner.card();
            if (track.hits >= 2) overlay.add(track.corner);
            if (card < 0) continue;
            recentCards |= 1 << card;
            if (track.seen && track.reads >= STABLE_FRAMES) stableCards |= 1 << card;
        }

        updateSuppression(visibleCards);
        int excluded = played | suppressed;
        stableCards &= ~excluded;
        recentCards &= ~excluded;
        pending &= ~excluded;
        int automatic = -1;
        if (pending != 0 || Integer.bitCount(stableCards) > 1) {
            pending |= stableCards;
            alone = -1;
            aloneFrames = 0;
        } else if (stableCards != 0 && recentCards == stableCards) {
            int card = Integer.numberOfTrailingZeros(stableCards);
            if (card != alone) {
                alone = card;
                aloneFrames = 0;
            }
            if (++aloneFrames >= 3) automatic = card;
        } else {
            aloneFrames = 0;
        }
        return new Update(overlay, pending, automatic);
    }

    void resetPositions() {
        tracks.clear();
        alone = -1;
        aloneFrames = 0;
    }

    void reset() {
        resetPositions();
        suppressed = 0;
        pending = 0;
    }

    int pending() {
        return pending;
    }

    void recorded(int card) {
        pending &= ~(1 << card);
        alone = -1;
        aloneFrames = 0;
    }

    void suppress(int card) {
        int bit = 1 << card;
        suppressed |= bit;
        absent[card] = 0;
        pending &= ~bit;
        alone = -1;
        aloneFrames = 0;
    }

    void dismissPending() {
        while (pending != 0) suppress(Integer.numberOfTrailingZeros(pending));
    }

    private void updateSuppression(int visibleCards) {
        for (int remaining = suppressed; remaining != 0; remaining &= remaining - 1) {
            int card = Integer.numberOfTrailingZeros(remaining);
            int bit = 1 << card;
            if ((visibleCards & bit) != 0) absent[card] = 0;
            else if (++absent[card] > MAX_MISSED) suppressed &= ~bit;
        }
    }

    record Update(List<CardLocator.Corner> overlay, int pending, int automatic) {}

    private static final class Track {
        CardLocator.Corner corner;
        int hits = 1;
        int reads;
        int missed;
        boolean seen = true;

        Track(CardLocator.Corner corner) {
            this.corner = corner;
            reads = corner.card() >= 0 ? 1 : 0;
        }

        float distance(CardLocator.Corner observation, float aspect) {
            if (corner.card() >= 0 && observation.card() >= 0 && corner.card() != observation.card()) {
                return Float.POSITIVE_INFINITY;
            }
            float scale = Math.max(corner.span(), observation.span());
            float dx = observation.x() - corner.x();
            float dy = (observation.y() - corner.y()) * aspect;
            float distance = dx * dx + dy * dy;
            float direction = corner.downX() * observation.downX() + corner.downY() * observation.downY();
            if (direction < .45f || distance > scale * scale * 1.8f) return Float.POSITIVE_INFINITY;
            return distance + scale * scale * (1 - direction) * .25f;
        }

        void see(CardLocator.Corner next) {
            boolean identified = next.card() >= 0;
            hits++;
            reads = identified ? (missed > 0 ? 1 : reads + 1) : 0;
            seen = true;
            missed = 0;
            float dx = mix(corner.downX(), next.downX());
            float dy = mix(corner.downY(), next.downY());
            float magnitude = (float) Math.hypot(dx, dy);
            corner = new CardLocator.Corner(identified ? next.card() : corner.card(),
                    mix(corner.x(), next.x()), mix(corner.y(), next.y()), dx / magnitude, dy / magnitude,
                    mix(corner.span(), next.span()), next.score(), next.edgeX(), next.edgeY(), next.outside());
        }

        private static float mix(float before, float after) {
            return .28f * before + .72f * after;
        }
    }
}
