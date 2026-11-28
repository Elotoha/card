package fr.elotoha.coinche;

final class Stabilizer {
    private int last = -1;
    private int consecutive;
    private int suppressed = -1;
    private int different;

    int observe(int card) {
        if (suppressed >= 0) {
            if (card == suppressed) {
                different = 0;
                return -1;
            }
            if (++different < 2) return -1;
            suppressed = -1;
        }
        if (card < 0) {
            last = -1;
            consecutive = 0;
            return -1;
        }
        if (card != last) {
            last = card;
            consecutive = 0;
        }
        if (++consecutive < 3) return -1;
        suppress(card);
        return card;
    }

    void suppress(int card) {
        suppressed = card;
        different = 0;
        last = -1;
        consecutive = 0;
    }
}
