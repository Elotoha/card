package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.List;

/** Tracks one trick and preserves the first observed order of confirmed cards. */
final class CardTracker {
    private static final int STABLE_FRAMES = 3;
    private static final int MAX_MISSED = 2;

    private final ArrayList<Track> tracks = new ArrayList<>(Game.TRICK_SIZE);
    private final ArrayList<Reading> readings = new ArrayList<>(Game.TRICK_SIZE);
    private final int[] absent = new int[32];
    private long frame;
    private int suppressed;
    private int pending;

    Update update(List<CardLocator.Corner> observations, float aspect, int played, int currentTrick) {
        frame++;
        int visible = 0;
        for (CardLocator.Corner corner : observations) {
            if (corner.card() >= 0) visible |= 1 << corner.card();
        }
        updateSuppression(visible);
        int eligible = visible & ~(played | suppressed);
        pending &= ~(played | suppressed);
        readings.removeIf(reading -> ((played | suppressed) & (1 << reading.card)) != 0
                || (!reading.confirmed() && (eligible & (1 << reading.card)) == 0
                && frame - reading.lastSeen > MAX_MISSED));

        int slots = Game.TRICK_SIZE - Integer.bitCount(currentTrick);
        while (readings.size() > slots) {
            pending &= ~(1 << readings.remove(readings.size() - 1).card);
        }
        int observed = 0;
        for (Reading reading : readings) {
            int bit = 1 << reading.card;
            if ((eligible & bit) != 0) reading.see(frame);
            observed |= bit;
        }

        // The locator presents its best evidence first. This is used only to bound
        // simultaneous candidates, never to determine which card was played first.
        for (CardLocator.Corner corner : observations) {
            if (readings.size() == slots) break;
            int card = corner.card();
            if (card < 0) continue;
            int bit = 1 << card;
            if ((eligible & bit) == 0 || (observed & bit) != 0) continue;
            readings.add(new Reading(card, frame));
            observed |= bit;
        }

        int automatic = nextAutomatic();
        return new Update(updatePositions(observations, aspect, observed | currentTrick), automatic);
    }

    private int nextAutomatic() {
        if (pending != 0 || readings.isEmpty()) return -1;
        Reading first = readings.get(0);
        int together = 0;
        for (Reading reading : readings) {
            if (reading.firstSeen != first.firstSeen) break;
            if (!reading.confirmed()) return -1;
            together |= 1 << reading.card;
        }
        if (Integer.bitCount(together) == 1) return first.card;
        pending = together;
        return -1;
    }

    void resetPositions() {
        tracks.clear();
        readings.removeIf(reading -> !reading.confirmed());
    }

    void reset() {
        tracks.clear();
        readings.clear();
        suppressed = 0;
        pending = 0;
    }

    int pending() {
        return pending;
    }

    void recorded(int card) {
        pending &= ~(1 << card);
        readings.removeIf(reading -> reading.card == card);
    }

    void suppress(int card) {
        suppressed |= 1 << card;
        absent[card] = 0;
        recorded(card);
        tracks.removeIf(track -> track.corner.card() == card);
    }

    void dismissPending() {
        while (pending != 0) suppress(Integer.numberOfTrailingZeros(pending));
    }

    private void updateSuppression(int visible) {
        for (int remaining = suppressed; remaining != 0; remaining &= remaining - 1) {
            int card = Integer.numberOfTrailingZeros(remaining);
            int bit = 1 << card;
            if ((visible & bit) != 0) absent[card] = 0;
            else if (++absent[card] > MAX_MISSED) suppressed &= ~bit;
        }
    }

    private List<CardLocator.Corner> updatePositions(List<CardLocator.Corner> observations,
                                                      float aspect, int allowed) {
        var next = new ArrayList<Track>(Game.TRICK_SIZE);
        for (int remaining = allowed; remaining != 0; remaining &= remaining - 1) {
            int card = Integer.numberOfTrailingZeros(remaining);
            Track previous = null;
            for (Track track : tracks) {
                if (track.corner.card() == card) previous = track;
            }

            CardLocator.Corner best = null;
            float bestDistance = Float.POSITIVE_INFINITY;
            for (CardLocator.Corner observation : observations) {
                if (observation.card() != card) continue;
                float distance = previous == null ? Float.POSITIVE_INFINITY
                        : previous.distance(observation, aspect);
                if (best == null || distance < bestDistance) {
                    best = observation;
                    bestDistance = distance;
                }
            }
            if (best == null) {
                if (previous != null && ++previous.missed <= MAX_MISSED) next.add(previous);
            } else if (bestDistance < Float.POSITIVE_INFINITY) {
                previous.see(best);
                next.add(previous);
            } else {
                next.add(new Track(best));
            }
        }

        int unknownLimit = next.size() + Game.TRICK_SIZE - Integer.bitCount(allowed);
        for (CardLocator.Corner observation : observations) {
            if (next.size() == unknownLimit) break;
            if (observation.card() >= 0) continue;
            Track best = null;
            float bestDistance = Float.POSITIVE_INFINITY;
            for (Track track : tracks) {
                if (track.corner.card() >= 0 || next.contains(track)) continue;
                float distance = track.distance(observation, aspect);
                if (distance < bestDistance) {
                    best = track;
                    bestDistance = distance;
                }
            }
            if (best == null) next.add(new Track(observation));
            else {
                best.see(observation);
                next.add(best);
            }
        }
        for (Track track : tracks) {
            if (next.size() == unknownLimit) break;
            if (track.corner.card() < 0 && !next.contains(track) && ++track.missed <= MAX_MISSED) next.add(track);
        }

        tracks.clear();
        tracks.addAll(next);
        var overlay = new ArrayList<CardLocator.Corner>(tracks.size());
        for (Track track : tracks) if (track.hits >= 2) overlay.add(track.corner);
        return overlay;
    }

    record Update(List<CardLocator.Corner> overlay, int automatic) {}

    private static final class Reading {
        final int card;
        final long firstSeen;
        long lastSeen;
        int consecutive = 1;

        Reading(int card, long frame) {
            this.card = card;
            firstSeen = frame;
            lastSeen = frame;
        }

        boolean confirmed() {
            return consecutive >= STABLE_FRAMES;
        }

        void see(long frame) {
            if (!confirmed()) consecutive = frame == lastSeen + 1 ? consecutive + 1 : 1;
            lastSeen = frame;
        }
    }

    private static final class Track {
        CardLocator.Corner corner;
        int hits = 1;
        int missed;

        Track(CardLocator.Corner corner) {
            this.corner = corner;
        }

        float distance(CardLocator.Corner observation, float aspect) {
            float scale = Math.max(corner.span(), observation.span());
            float dx = observation.x() - corner.x();
            float dy = (observation.y() - corner.y()) * aspect;
            float distance = dx * dx + dy * dy;
            float direction = corner.downX() * observation.downX() + corner.downY() * observation.downY();
            if (direction < .45f || distance > scale * scale * 1.8f) return Float.POSITIVE_INFINITY;
            return distance + scale * scale * (1 - direction) * .25f;
        }

        void see(CardLocator.Corner next) {
            hits++;
            missed = 0;
            float dx = mix(corner.downX(), next.downX());
            float dy = mix(corner.downY(), next.downY());
            float magnitude = (float) Math.hypot(dx, dy);
            corner = new CardLocator.Corner(next.card(), mix(corner.x(), next.x()), mix(corner.y(), next.y()),
                    dx / magnitude, dy / magnitude, mix(corner.span(), next.span()), next.score(),
                    next.edgeX(), next.edgeY(), next.outside());
        }

        private static float mix(float before, float after) {
            return .28f * before + .72f * after;
        }
    }
}
