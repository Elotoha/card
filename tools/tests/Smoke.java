package fr.elotoha.coinche;

import java.io.File;
import java.io.FileInputStream;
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

    public static void main(String[] args) throws Exception {
        CardReader reader = new CardReader(new FileInputStream(args[0]));
        int frames = 0;
        int missed = 0;
        int wrong = 0;
        File[] files = new File(args[1]).listFiles();
        if (files == null) throw new AssertionError("Missing fixtures");
        for (File file : files) {
            var image = ImageIO.read(file);
            int intended = Integer.parseInt(file.getName().substring(0, file.getName().lastIndexOf('-')));
            int actual = reader.read(image.getRGB(0, 0, CardReader.WIDTH, CardReader.HEIGHT, null, 0, CardReader.WIDTH));
            if (intended != actual) {
                System.err.println(file.getName() + " expected " + intended + ", got " + actual);
                if (actual == -1) missed++;
                else wrong++;
            }
            frames++;
        }
        expect(frames == 66 && missed <= 5 && wrong == 0, "OCR regression: " + missed + " missed, " + wrong + " wrong");

        Stabilizer tracker = new Stabilizer();
        expect(tracker.observe(12) == -1 && tracker.observe(13) == -1, "unstable reads ignored");
        expect(tracker.observe(13) == -1 && tracker.observe(13) == 13, "third stable read confirms");
        expect(tracker.observe(13) == -1, "unchanged card suppressed");
        expect(tracker.observe(11) == -1 && tracker.observe(11) == -1
                && tracker.observe(11) == -1 && tracker.observe(11) == 11, "next card replaces covered card");
        tracker.suppress(11);
        expect(tracker.observe(11) == -1 && tracker.observe(11) == -1
                && tracker.observe(11) == -1, "undo suppresses the visible card");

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

        System.out.println((frames - missed) + "/" + frames + " frames correct, " + missed
                + " unread, zero incorrect. Tracking and game rules verified.");
    }
}
