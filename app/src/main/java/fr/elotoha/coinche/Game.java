package fr.elotoha.coinche;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Game {
    static final String[] RANKS = {"7", "8", "9", "10", "V", "D", "R", "A"};
    static final String[] SUITS = {"♣", "♦", "♥", "♠"};
    static final String[] SUIT_NAMES = {"Trèfle", "Carreau", "Cœur", "Pique"};
    static final String[] SEATS = {"Moi", "À gauche", "Face à moi", "À droite"};
    static final String[] CONTRACTS = {"À définir", "Trèfle", "Carreau", "Cœur", "Pique",
            "Tout atout", "Sans atout"};
    static final int TRICK_SIZE = SEATS.length;
    static final int UNSET = 0;
    static final int ALL_TRUMPS = 5;
    static final int NO_TRUMPS = 6;
    private static final int[] REGULAR = {0, 1, 2, 6, 3, 4, 5, 7};
    private static final int[] TRUMPS = {0, 1, 6, 4, 7, 2, 3, 5};

    final ArrayList<Integer> plays = new ArrayList<>();
    int starter;
    int direction = 1;
    int contract;
    int bidder;
    int bid = 80;
    int initialHand;
    private final int[] leaders = new int[9];

    static int suit(int card) {
        return card / 8;
    }

    static String cardName(int card) {
        return RANKS[card % 8] + SUITS[suit(card)];
    }

    static String cardDescription(int card) {
        String rank = switch (card % 8) {
            case 4 -> "Valet";
            case 5 -> "Dame";
            case 6 -> "Roi";
            case 7 -> "As";
            default -> RANKS[card % 8];
        };
        return rank + " de " + SUIT_NAMES[suit(card)].toLowerCase(java.util.Locale.FRENCH);
    }

    static boolean red(int suit) {
        return suit == 1 || suit == 2;
    }

    int seatAt(int index) {
        if (leaders[index / TRICK_SIZE] < 0) return -1;
        return (leaders[index / TRICK_SIZE] + direction * (index % TRICK_SIZE) + TRICK_SIZE) % TRICK_SIZE;
    }

    boolean add(int card) {
        if (card < 0 || card >= 32 || plays.contains(card)) return false;
        plays.add(card);
        recalculateLeaders();
        return true;
    }

    void undo() {
        if (plays.isEmpty()) return;
        plays.remove(plays.size() - 1);
        recalculateLeaders();
    }

    void recalculateLeaders() {
        Arrays.fill(leaders, -1);
        leaders[0] = starter;
        if (contract == UNSET) return;
        for (int start = 0; start + TRICK_SIZE <= plays.size(); start += TRICK_SIZE) {
            leaders[start / TRICK_SIZE + 1] = seatAt(winner(start, start + TRICK_SIZE));
        }
    }

    int nextPlayer() {
        if (plays.size() == 32 || leaders[plays.size() / TRICK_SIZE] == -1) return -1;
        return seatAt(plays.size());
    }

    int playedCards() {
        return cardMaskFrom(0);
    }

    int cardsInCurrentTrick() {
        int count = plays.size();
        return cardMaskFrom(count - count % TRICK_SIZE);
    }

    private int cardMaskFrom(int start) {
        int mask = 0;
        for (int i = start; i < plays.size(); i++) mask |= 1 << plays.get(i);
        return mask;
    }

    int remainingHand() {
        return initialHand & ~playedCards();
    }

    private int trumpSuit() {
        return contract >= 1 && contract <= 4 ? contract - 1 : -1;
    }

    private int strength(int card) {
        return (suit(card) == trumpSuit() || contract == ALL_TRUMPS ? TRUMPS : REGULAR)[card % 8];
    }

    private boolean beats(int card, int best) {
        if (suit(card) == suit(best)) return strength(card) > strength(best);
        return suit(card) == trumpSuit();
    }

    private int winner(int start, int end) {
        int best = start;
        for (int index = start + 1; index < end; index++) {
            if (beats(plays.get(index), plays.get(best))) best = index;
        }
        return best;
    }

    private static List<Integer> onlySuit(List<Integer> cards, int suit) {
        ArrayList<Integer> result = new ArrayList<>();
        for (int card : cards) {
            if (suit(card) == suit) result.add(card);
        }
        return result;
    }

    private Advice higherIfPossible(List<Integer> cards, int best, String higher, String otherwise) {
        ArrayList<Integer> higherCards = new ArrayList<>();
        for (int card : cards) {
            if (beats(card, best)) higherCards.add(card);
        }
        return higherCards.isEmpty() ? new Advice(cards, otherwise) : new Advice(higherCards, higher);
    }

    Advice advice() {
        if (contract == UNSET || nextPlayer() != 0 || Integer.bitCount(initialHand) != 8) return null;
        ArrayList<Integer> hand = new ArrayList<>();
        int handMask = remainingHand();
        for (int card = 0; card < 32; card++) {
            if ((handMask & (1 << card)) != 0) hand.add(card);
        }
        if (hand.isEmpty()) return null;
        int start = plays.size() / TRICK_SIZE * TRICK_SIZE;
        Advice result;
        int best = -1;
        if (start == plays.size()) {
            result = new Advice(hand, "Vous ouvrez le pli. Toute carte de votre main est autorisée.");
        } else {
            int leadSuit = suit(plays.get(start));
            int winningIndex = winner(start, plays.size());
            best = plays.get(winningIndex);
            List<Integer> following = onlySuit(hand, leadSuit);
            List<Integer> trumps = onlySuit(hand, trumpSuit());
            if (!following.isEmpty()) {
                String follow = "Vous devez fournir en " + SUIT_NAMES[leadSuit] + ".";
                result = leadSuit == trumpSuit() || contract == ALL_TRUMPS
                        ? higherIfPossible(following, best, follow + " Vous devez monter si vous le pouvez.", follow)
                        : new Advice(following, follow);
            } else if (trumpSuit() < 0 || trumps.isEmpty() || seatAt(winningIndex) == 2) {
                String reason = trumpSuit() < 0 ? "Vous êtes sans la couleur demandée. Vous pouvez défausser."
                        : seatAt(winningIndex) == 2 ? "Votre partenaire tient le pli. Vous pouvez défausser."
                        : "Vous êtes sans la couleur demandée et sans atout. Vous pouvez défausser.";
                result = new Advice(hand, reason);
            } else if (suit(best) == trumpSuit()) {
                result = higherIfPossible(trumps, best, "Vous devez surcouper.",
                        "Vous devez couper avec un atout inférieur puisque vous ne pouvez pas surcouper.");
            } else {
                result = new Advice(trumps, "Vous devez couper, car l’adversaire tient le pli.");
            }
        }
        boolean partnerWinning = best >= 0 && seatAt(winner(start, plays.size())) == 2;
        int weakest = result.legal.get(0);
        int weakestWinner = -1;
        for (int card : result.legal) {
            if (cost(card) < cost(weakest)) weakest = card;
            if (best >= 0 && !partnerWinning && beats(card, best)
                    && (weakestWinner < 0 || cost(card) < cost(weakestWinner))) weakestWinner = card;
        }
        if (weakestWinner >= 0) {
            result.recommended = weakestWinner;
            result.recommendation = "Prenez provisoirement la tête du pli avec votre carte gagnante la moins forte.";
        } else {
            result.recommended = weakest;
            result.recommendation = partnerWinning ? "Gardez vos cartes fortes pendant que votre partenaire mène."
                    : "Gardez vos cartes fortes en jouant une carte faible autorisée.";
        }
        return result;
    }

    private int cost(int card) {
        return strength(card) + (suit(card) == trumpSuit() ? 8 : 0);
    }

    static final class Advice {
        final List<Integer> legal;
        final String reason;
        int recommended;
        String recommendation;

        Advice(List<Integer> legal, String reason) {
            this.legal = legal;
            this.reason = reason;
        }
    }
}
