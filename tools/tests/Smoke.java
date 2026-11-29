package fr.elotoha.coinche;

import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;

public final class Smoke {
    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static Game setup(int starter, int contract, int hand, int... plays) {
        Game game = new Game();
        game.starter = starter;
        game.contract = contract;
        game.initialHand = hand;
        game.recalculateLeaders();
        for (int play : plays) expect(game.add(play), "unique card should be recorded");
        return game;
    }

    private static int hand(int... cards) {
        int mask = 0;
        for (int card : cards) mask |= 1 << card;
        return mask;
    }

    private static void vision(String asset, Path scenes) throws Exception {
        var locator = new CardLocator(new CardReader(new FileInputStream(asset)));
        int checked = 0;
        long elapsed = 0;
        try (var paths = Files.list(scenes)) {
            for (Path jpeg : paths.filter(path -> path.toString().endsWith(".jpg")).sorted().toList()) {
                String name = jpeg.getFileName().toString().replace(".jpg", "");
                var image = ImageIO.read(jpeg.toFile());
                int width = image.getWidth();
                int height = image.getHeight();
                int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
                long start = System.nanoTime();
                var corners = locator.locate(pixels, width, height);
                elapsed += System.nanoTime() - start;
                int expected = 0;
                for (String line : Files.readAllLines(scenes.resolve(name + ".txt"))) {
                    String[] values = line.split(" ");
                    int card = Integer.parseInt(values[0]);
                    expected |= 1 << card;
                    boolean located = false;
                    for (var corner : corners) {
                        if (corner.card() != card) continue;
                        for (int i = 1; i < values.length; i += 3) {
                            float x = Float.parseFloat(values[i]);
                            float y = Float.parseFloat(values[i + 1]);
                            double angle = Math.toRadians(Float.parseFloat(values[i + 2]));
                            double alignment = corner.downX() * Math.sin(angle) + corner.downY() * Math.cos(angle);
                            if (Math.hypot(corner.x() * width - x, corner.y() * height - y) < 17
                                    && alignment > Math.cos(Math.toRadians(21))) located = true;
                        }
                    }
                    expect(located, name + ": missing oriented corner of " + Game.cardName(card));
                }
                int actual = 0;
                for (var corner : corners) if (corner.card() >= 0) actual |= 1 << corner.card();
                expect(actual == expected, name + ": unexpected card mask " + Integer.toHexString(actual));
                if (name.startsWith("pile")) {
                    expect(corners.stream().filter(corner -> corner.card() == 26).count() < 4,
                            "the spade is genuinely occluded");
                }
                if (name.equals("empty")) expect(corners.isEmpty(), "no marks on the empty table");
                checked++;
            }
        }
        expect(checked == 37, "all vision fixtures ran");
        System.out.printf("%d scenes verified for identity, location and orientation (%.1f ms/frame on this JVM).%n",
                checked, elapsed / 1_000_000.0 / checked);
    }

    private static CardLocator.Corner corner(int card, float x) {
        return new CardLocator.Corner(card, x, .3f, 0, 1, .08f, .10f, 0, 0, 0);
    }

    private static void tracking() {
        var tracker = new CardTracker();
        var update = tracker.update(List.of(corner(11, .3f)), .8f, 0);
        expect(update.automatic() == -1 && update.overlay().isEmpty(), "one frame is insufficient");
        update = tracker.update(List.of(corner(11, .33f)), .8f, 0);
        expect(update.overlay().size() == 1 && update.overlay().get(0).x() > .31f, "anchor follows moving card");
        expect(tracker.update(List.of(), .8f, 0).overlay().size() == 1, "brief occlusion keeps the track");
        expect(tracker.update(List.of(corner(11, .35f)), .8f, 0).overlay().size() == 1, "reacquire without flicker");
        for (int i = 0; i < 3; i++) {
            expect(tracker.update(List.of(corner(11, .35f)), .8f, 0).automatic() == -1, "stable before recording");
        }
        expect(tracker.update(List.of(corner(11, .35f)), .8f, 0).automatic() == 11, "single new card is recorded");

        tracker.reset();
        int pileMask = hand(11, 26, 14);
        var pile = List.of(corner(11, .2f), corner(26, .34f), corner(14, .60f), corner(14, .74f));
        for (int i = 0; i < 6; i++) {
            update = tracker.update(pile, .8f, 0);
            expect(update.automatic() == -1, "no invented order for an existing pile");
        }
        expect(tracker.pending() == pileMask, "duplicate corners of one card merge into one choice");
        tracker.recorded(26);
        update = tracker.update(List.of(corner(14, .59f)), .8f, hand(26));
        expect(update.pending() == hand(11, 14) && update.automatic() == -1, "batch survives partial occlusion");
        tracker.dismissPending();
        for (int i = 0; i < 6; i++) {
            expect(tracker.update(pile, .8f, hand(26)).automatic() == -1 && tracker.pending() == 0,
                    "dismissed readings stay suppressed while visible");
        }
        for (int i = 0; i < 3; i++) tracker.update(List.of(), .8f, hand(26));
        for (int i = 0; i < 5; i++) update = tracker.update(List.of(corner(14, .6f)), .8f, hand(26));
        expect(update.automatic() == 14, "a card can be read again after being removed from the view");
    }

    public static void main(String[] args) throws Exception {
        vision(args[0], Path.of(args[1]));
        tracking();

        Game game = setup(1, 3, 0, 7, 5, 3, 17);
        expect(game.nextPlayer() == 0, "winner of previous trick leads");
        game.undo();
        expect(game.nextPlayer() == 0 && !game.add(3), "undo and duplicate rejection");

        game = setup(0, Game.NO_TRUMPS, hand(0, 1, 2, 3, 4, 5, 6, 31), 31);
        expect(game.remainingHand() == hand(0, 1, 2, 3, 4, 5, 6), "remaining hand includes all suits");

        game = setup(1, Game.UNSET, 0, 7, 5, 3, 17, 31);
        expect(game.seatAt(4) == -1 && game.nextPlayer() == -1, "unknown owner until contract is known");
        game.contract = Game.NO_TRUMPS;
        game.recalculateLeaders();
        expect(game.seatAt(4) == 1 && game.nextPlayer() == 2, "contract retroactively resolves order");
        game.direction = -1;
        game.recalculateLeaders();
        expect(game.nextPlayer() == 0, "reverse direction");

        game = setup(3, Game.NO_TRUMPS, hand(0, 3, 16, 18, 19, 20, 24, 30), 4);
        expect(game.advice().legal.equals(List.of(0, 3)), "follow at sans atout");
        game.contract = Game.ALL_TRUMPS;
        game.plays.set(0, 5);
        expect(game.advice().legal.equals(List.of(3)), "must mount at tout atout");

        game = setup(3, 3, hand(8, 11, 13, 16, 19, 20, 24, 30), 4);
        expect(game.advice().legal.equals(List.of(16, 19, 20)), "cut if void and opponent is winning");
        game = setup(1, 3, hand(8, 11, 13, 16, 19, 20, 24, 30), 4, 7, 0);
        expect(game.advice().legal.size() == 8, "may discard if partner is winning");
        game = setup(1, 3, hand(8, 11, 13, 16, 19, 20, 24, 30), 4, 7, 18);
        expect(game.advice().legal.equals(List.of(20)), "must overtrump when possible");
        game = setup(1, 3, hand(8, 11, 13, 16, 19, 21, 24, 30), 4, 7, 20);
        expect(game.advice().legal.equals(List.of(16, 19, 21)), "must undertrump if necessary");

        System.out.println("Temporal tracking, ordering and game rules verified.");
    }
}
