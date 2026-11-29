package fr.elotoha.coinche;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.view.PreviewView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends ComponentActivity {
    private static final int PAPER = 0xfff4f2ea;
    private static final int WHITE = 0xfffffdf7;
    private static final int DARK = 0xff182e25;
    private static final int MUTED = 0xff4d6258;
    private static final int GREEN = 0xff246548;
    private static final int PALE = 0xffe1e9de;
    private static final int RED = 0xff9d3140;
    private static final int HAND_TAB = 0;
    private static final int BIDS_TAB = 1;
    private static final int CAMERA_TAB = 2;
    private static final String[] TABS = {"Ma main", "Annonces", "Caméra"};
    private static final String[] TURN_ARROWS = {"↓", "←", "↑", "→"};

    private final Game game = new Game();
    private final CardTracker tracker = new CardTracker();
    private final ExecutorService photoWorker = Executors.newSingleThreadExecutor();
    private PhotoInspection photoInspection;
    private SharedPreferences preferences;
    private LinearLayout navigation;
    private ScrollView scroll;
    private LinearLayout body;
    private LinearLayout tableCards;
    private TextView status;
    private TextView turnArrow;
    private TextView latest;
    private TextView cameraMessage;
    private Button cameraButton;
    private Button inspectTableButton;
    private CardCamera camera;
    private CardOverlay overlay;
    private LinearLayout detectedCards;
    private int renderedPending;
    private PreviewView preview;
    private boolean cameraOn;
    private boolean gameWarning;
    private int selectedTab;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences("donne", MODE_PRIVATE);
        load();

        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            var safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        setContentView(root);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightNavigationBars(true);
        ViewCompat.requestApplyInsets(root);

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(10), dp(20), dp(10));
        header.addView(label("Coinche Coach", 25, DARK, true), new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(button(getString(R.string.credits_title), false, this::showCredits));
        root.addView(header);

        navigation = row();
        navigation.setPadding(dp(16), 0, dp(16), dp(6));
        root.addView(navigation);
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        int initialTab = game.plays.isEmpty() ? HAND_TAB : CAMERA_TAB;
        show(savedInstanceState == null ? initialTab : savedInstanceState.getInt("tab", initialTab));
    }

    private void showCredits() {
        var dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.credits_title)
                .setMessage(R.string.credits_content)
                .setPositiveButton(R.string.credits_close, null)
                .show();
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) {
            message.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt("tab", selectedTab);
        super.onSaveInstanceState(outState);
    }

    private final androidx.activity.result.ActivityResultLauncher<String> permission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (selectedTab == CAMERA_TAB) {
                    if (granted) startCamera();
                    else cameraMessage.setText("Autorisez la caméra dans les paramètres Android pour activer la lecture.");
                }
            });

    private final androidx.activity.result.ActivityResultLauncher<String[]> photoPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::inspectPhoto);

    private void show(int tab) {
        if (camera != null) {
            camera.close();
            camera = null;
        }
        cameraOn = false;
        tracker.resetPositions();
        selectedTab = tab;
        navigation.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int index = i;
            Button button = button(TABS[i], i == tab, () -> {
                if (selectedTab != index) show(index);
            });
            button.setSelected(i == tab);
            var params = new LinearLayout.LayoutParams(0, dp(46), 1);
            params.setMargins(dp(4), 0, dp(4), 0);
            navigation.addView(button, params);
        }
        scroll.removeAllViews();
        body = column();
        body.setPadding(dp(20), dp(10), dp(20), dp(28));
        scroll.addView(body);
        scroll.scrollTo(0, 0);
        switch (selectedTab) {
            case HAND_TAB -> buildHand();
            case BIDS_TAB -> buildSettings();
            case CAMERA_TAB -> buildTable();
            default -> throw new IllegalArgumentException();
        }
    }

    private void buildTable() {
        LinearLayout turn = row();
        turn.setGravity(Gravity.CENTER_VERTICAL);
        turnArrow = label("", 28, Color.WHITE, true);
        turnArrow.setGravity(Gravity.CENTER);
        turnArrow.setBackground(background(GREEN, 12));
        turnArrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        var arrowSize = new LinearLayout.LayoutParams(dp(46), dp(46));
        arrowSize.setMarginEnd(dp(10));
        turn.addView(turnArrow, arrowSize);
        status = label("", 17, DARK, true);
        turn.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        add(body, turn, 0);
        add(body, label("Cadrez les cartes sur la table. Laissez au moins un coin visible par carte.", 14, MUTED, false), 6);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(background(DARK, 22));
        frame.setClipToOutline(true);
        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        frame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        overlay = new CardOverlay(this);
        overlay.setVisibility(View.GONE);
        frame.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        cameraMessage = label("Caméra en pause", 16, Color.WHITE, true);
        cameraMessage.setGravity(Gravity.CENTER);
        cameraMessage.setPadding(dp(24), dp(12), dp(24), dp(12));
        frame.addView(cameraMessage, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        var viewport = new LinearLayout.LayoutParams(-1, dp(278));
        viewport.topMargin = dp(13);
        body.addView(frame, viewport);
        latest = label("", 15, DARK, true);
        add(body, latest, 9);
        detectedCards = column();
        renderedPending = -1;
        add(body, detectedCards, 6);
        cameraButton = button("Activer la caméra", true, this::toggleCamera);
        add(body, cameraButton, 10);

        LinearLayout actions = row();
        actions.addView(button("Saisir une carte", false, () -> chooseCards(false)), equalWidth(4));
        actions.addView(button("Annuler la dernière", false, this::undoCard), equalWidth(4));
        add(body, actions, 4);
        inspectTableButton = button("Vérifier la table", false, this::inspectTable);
        inspectTableButton.setVisibility(View.GONE);
        add(body, inspectTableButton, 6);
        add(body, button("Tester une photo", false, () -> photoPicker.launch(new String[]{"image/*"})), 6);

        tableCards = column();
        add(body, tableCards, 13);
        refreshTable();
        renderPending(tracker.pending());
    }

    private void toggleCamera() {
        if (cameraOn) {
            camera.stop();
            setCameraUi(false, "Caméra en pause");
        } else if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.CAMERA);
        } else {
            startCamera();
        }
    }

    private void startCamera() {
        if (game.plays.size() == 32) {
            cameraMessage.setText("Donne terminée. Lancez une nouvelle donne pour reprendre.");
            return;
        }
        try {
            if (camera == null) camera = new CardCamera(this, preview, this::readFrame,
                    error -> setCameraUi(false, error));
            tracker.resetPositions();
            setCameraUi(true, "");
            camera.start();
        } catch (IOException error) {
            setCameraUi(false, "Lecture indisponible. La saisie manuelle reste accessible.");
        }
    }

    private void setCameraUi(boolean active, String message) {
        cameraOn = active;
        preview.setKeepScreenOn(active);
        cameraMessage.setText(message);
        cameraMessage.setVisibility(active ? View.GONE : View.VISIBLE);
        overlay.setVisibility(active ? View.VISIBLE : View.GONE);
        if (!active) overlay.show(Collections.emptyList(), 0);
        cameraButton.setText(active ? "Mettre en pause" : "Activer la caméra");
        inspectTableButton.setVisibility(active ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (cameraOn) {
            camera.stop();
            setCameraUi(false, "Caméra en pause");
        }
    }

    @Override
    protected void onDestroy() {
        photoWorker.execute(() -> {
            if (photoInspection != null) photoInspection.close();
        });
        photoWorker.shutdown();
        if (camera != null) camera.close();
        super.onDestroy();
    }

    private void inspectTable() {
        Bitmap snapshot = preview.getBitmap();
        if (snapshot == null) {
            Toast.makeText(this, "Attends que l’aperçu s’affiche.", Toast.LENGTH_SHORT).show();
            return;
        }
        camera.stop();
        setCameraUi(false, "Caméra en pause");
        showInspection("Vérifier la table", scanner -> scanner.inspect(snapshot), true);
    }

    private void inspectPhoto(Uri uri) {
        if (uri == null) return;
        showInspection("Tester une photo", scanner -> scanner.inspect(getContentResolver(), uri), false);
    }

    private void showInspection(String title, InspectionTask task, boolean resumeCamera) {
        ScrollView content = new ScrollView(this);
        LinearLayout details = column();
        details.setPadding(dp(16), dp(8), dp(16), dp(12));
        content.addView(details);
        LinearLayout engines = row();
        engines.setVisibility(View.GONE);
        add(details, engines, 0);
        TextView result = label("Analyse de l’image…", 15, DARK, true);
        add(details, result, 8);
        CardOverlay photo = new CardOverlay(this);
        photo.setVisibility(View.GONE);
        details.addView(photo, new LinearLayout.LayoutParams(-1, dp(360)));
        var dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(title)
                .setView(content)
                .setPositiveButton("Fermer", null)
                .show();
        if (resumeCamera) dialog.setOnDismissListener(ignored -> {
            if (selectedTab == CAMERA_TAB && !isFinishing() && !isDestroyed()) startCamera();
        });
        photoWorker.execute(() -> {
            try {
                if (photoInspection == null) photoInspection = new PhotoInspection(getAssets());
                var inspection = task.run(photoInspection);
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || isDestroyed()) return;
                    if (inspection.boxes() != null) {
                        Button yolo = button("YOLO", true, null);
                        Button contours = button("Contours", false, null);
                        engines.addView(yolo, equalWidth(3));
                        engines.addView(contours, equalWidth(3));
                        yolo.setOnClickListener(v -> {
                            styleEngine(yolo, true);
                            styleEngine(contours, false);
                            showReadings(inspection, result, photo, true);
                        });
                        contours.setOnClickListener(v -> {
                            styleEngine(yolo, false);
                            styleEngine(contours, true);
                            showReadings(inspection, result, photo, false);
                        });
                        engines.setVisibility(View.VISIBLE);
                    }
                    showReadings(inspection, result, photo, inspection.boxes() != null);
                });
            } catch (IOException | RuntimeException error) {
                runOnUiThread(() -> {
                    if (dialog.isShowing() && !isDestroyed()) result.setText("Impossible de lire cette image.");
                });
            }
        });
    }

    private void styleEngine(Button view, boolean selected) {
        view.setSelected(selected);
        view.setBackground(ripple(selected ? GREEN : PALE));
        view.setTextColor(selected ? Color.WHITE : DARK);
    }

    private void showReadings(PhotoInspection.Result inspection, TextView result, CardOverlay photo, boolean neural) {
        int cards = inspection.cards();
        if (neural) {
            cards = 0;
            for (YoloCards.Box detection : inspection.boxes()) cards |= 1 << detection.card();
        }
        List<Integer> found = new ArrayList<>();
        for (int remaining = cards; remaining != 0; remaining &= remaining - 1) {
            found.add(Integer.numberOfTrailingZeros(remaining));
        }
        String summary = found.isEmpty() ? "Aucune carte identifiée" : cardList(found);
        if (inspection.modelUnavailable()) summary = "YOLO indisponible · " + summary;
        result.setText(summary);
        photo.showPhoto(inspection, neural);
        photo.setVisibility(View.VISIBLE);
    }

    @FunctionalInterface
    private interface InspectionTask {
        PhotoInspection.Result run(PhotoInspection scanner) throws IOException;
    }

    private void readFrame(CardCamera.Frame frame) {
        if (!cameraOn) return;
        int played = game.playedCards();
        CardTracker.Update update = tracker.update(frame.corners(), frame.aspect(), played);
        if (update.automatic() >= 0) {
            recordCard(update.automatic());
            played |= 1 << update.automatic();
        }
        if (cameraOn) overlay.show(update.overlay(), played);
        renderPending(tracker.pending());
    }

    private void renderPending(int cards) {
        if (renderedPending == cards) return;
        renderedPending = cards;
        detectedCards.removeAllViews();
        detectedCards.setVisibility(cards == 0 ? View.GONE : View.VISIBLE);
        if (cards == 0) return;
        LinearLayout panel = panel(detectedCards, PALE);
        add(panel, label("Choisissez la prochaine carte jouée", 16, DARK, true), 0);
        add(panel, label("Ces cartes sont apparues ensemble. Touchez-les dans l’ordre de pose.",
                14, MUTED, false), 5);
        LinearLayout choices = row();
        for (int remaining = cards; remaining != 0; remaining &= remaining - 1) {
            int card = Integer.numberOfTrailingZeros(remaining);
            Button choice = button(Game.cardName(card), false, () -> recordCard(card));
            choice.setBackground(ripple(WHITE));
            choice.setContentDescription(Game.cardDescription(card));
            choice.setTextColor(ink(card));
            choices.addView(choice, equalWidth(3));
            if (choices.getChildCount() == Game.TRICK_SIZE || (remaining & (remaining - 1)) == 0) {
                add(panel, choices, 5);
                choices = row();
            }
        }
        add(panel, button("Ignorer la sélection", false, () -> {
            tracker.dismissPending();
            renderPending(tracker.pending());
        }), 5);
    }

    private int lastCard() {
        return game.plays.isEmpty() ? -1 : game.plays.get(game.plays.size() - 1);
    }

    private void recordCard(int card) {
        int player = game.nextPlayer();
        if (!game.add(card)) return;
        gameWarning = game.initialHand != 0 && player >= 0
                && ((game.initialHand & (1 << card)) != 0) != (player == 0);
        tracker.recorded(card);
        save();
        refreshTable();
        renderPending(tracker.pending());
        status.announceForAccessibility(Game.cardDescription(card) + " enregistrée");
        if (game.plays.size() == 32 && cameraOn) {
            camera.stop();
            setCameraUi(false, "Les 32 cartes sont enregistrées.");
        }
    }

    private void undoCard() {
        int undone = lastCard();
        if (undone < 0) return;
        game.undo();
        gameWarning = false;
        if (camera != null) camera.invalidateReadings();
        tracker.suppress(undone);
        save();
        refreshTable();
        renderPending(tracker.pending());
    }

    private void refreshTable() {
        int count = game.plays.size();
        int next = game.nextPlayer();
        turnArrow.setVisibility(next < 0 ? View.GONE : View.VISIBLE);
        if (next >= 0) turnArrow.setText(TURN_ARROWS[next]);
        status.setText(count == 32 ? "Donne terminée · 32 / 32"
                : next < 0 ? "Précisez le contrat dans Annonces · " + count + " / 32"
                : (next == 0 ? "À vous de jouer" : "Joueur suivant · " + Game.SEATS[next])
                        + "   ·   " + count + " / 32");
        latest.setText(count == 0 ? "Les repères apparaissent sur les coins détectés."
                : "Enregistrée · " + Game.cardDescription(lastCard()));
        tableCards.removeAllViews();
        if (gameWarning) add(tableCards, label("La dernière carte ne correspond pas à la main saisie. Vérifiez la lecture et l’ordre de jeu.", 14, RED, false), 0);
        Game.Advice advice = game.advice();
        if (advice != null) {
            LinearLayout panel = panel(tableCards, PALE);
            TextView tip = label("À essayer  " + Game.cardName(advice.recommended), 19, DARK, true);
            tip.setContentDescription("À essayer " + Game.cardDescription(advice.recommended));
            add(panel, tip, 0);
            add(panel, label(advice.recommendation, 14, MUTED, false), 5);
            add(panel, label(advice.reason, 15, DARK, true), 8);
            add(panel, label("Autorisées · " + cardList(advice.legal), 14, DARK, false), 5);
            List<Integer> illegal = new ArrayList<>();
            for (int card = 0; card < 32; card++) {
                if ((game.remainingHand() & (1 << card)) != 0 && !advice.legal.contains(card)) illegal.add(card);
            }
            if (!illegal.isEmpty()) add(panel, label("Interdites · " + cardList(illegal), 14, RED, false), 3);
        }
        if (count > 0) addTricks(tableCards);
    }

    private void addTricks(LinearLayout target) {
        int count = game.plays.size();
        for (int start = (count - 1) / Game.TRICK_SIZE * Game.TRICK_SIZE;
             start >= 0 && count > 0; start -= Game.TRICK_SIZE) {
            LinearLayout panel = panel(target, WHITE);
            add(panel, label("Pli " + (start / Game.TRICK_SIZE + 1), 14, MUTED, true), 0);
            LinearLayout cards = row();
            for (int i = start; i < start + Game.TRICK_SIZE && i < count; i++) {
                int player = game.seatAt(i);
                int card = game.plays.get(i);
                var cell = column();
                TextView cardView = label(Game.cardName(card), 21, ink(card), true);
                cardView.setContentDescription(Game.cardDescription(card));
                cell.addView(cardView);
                cell.addView(label(player < 0 ? "—" : Game.SEATS[player], 12, MUTED, false));
                cards.addView(cell, equalWidth(2));
            }
            add(panel, cards, 5);
        }
    }

    private void buildHand() {
        add(body, label("Ma main", 23, DARK, true), 0);
        LinearLayout hand = panel(body, PALE);
        List<Integer> cards = new ArrayList<>();
        int remainingHand = game.remainingHand();
        for (int remaining = remainingHand; remaining != 0; remaining &= remaining - 1) {
            cards.add(Integer.numberOfTrailingZeros(remaining));
        }
        add(hand, label(game.initialHand == 0 ? "Saisissez vos huit cartes pour recevoir des conseils à votre tour."
                : cards.isEmpty() ? "Main terminée" : cardList(cards), 16, DARK, false), 0);
        if (game.plays.isEmpty()) {
            add(hand, button(game.initialHand == 0 ? "Choisir mes 8 cartes" : "Modifier ma main",
                    game.initialHand == 0, () -> chooseCards(true)), 8);
            add(hand, button("Continuer vers les annonces", game.initialHand != 0, () -> show(BIDS_TAB)), 6);
        }

        add(body, label("Cartes encore en jeu", 19, DARK, true), 18);
        add(body, label("Toutes couleurs · " + (32 - game.plays.size()) + " sur 32", 15, MUTED, false), 5);
        int played = game.playedCards();
        for (int suit = 0; suit < 4; suit++) {
            LinearLayout group = panel(body, WHITE);
            List<Integer> remaining = new ArrayList<>();
            for (int card = suit * 8; card < (suit + 1) * 8; card++) {
                if ((played & (1 << card)) == 0) remaining.add(card);
            }
            add(group, label(Game.SUITS[suit] + "  " + Game.SUIT_NAMES[suit] + "  ·  " + remaining.size(),
                    16, Game.red(suit) ? RED : DARK, true), 0);
            add(group, label(remaining.isEmpty() ? "Toutes jouées" : cardList(remaining), 16, DARK, false), 6);
        }
    }

    private void buildSettings() {
        add(body, label("Annonces", 23, DARK, true), 0);
        LinearLayout panel = panel(body, WHITE);
        field(panel, "Premier joueur", Game.SEATS, game.starter, value -> game.starter = value);
        field(panel, "Sens de jeu", new String[]{"Vers ma gauche", "Vers ma droite"}, game.direction == 1 ? 0 : 1,
                value -> game.direction = value == 0 ? 1 : -1);
        field(panel, "Contrat", Game.CONTRACTS, game.contract, value -> game.contract = value);
        field(panel, "Joueur qui a pris", Game.SEATS, game.bidder, value -> game.bidder = value);
        String[] bids = {"80", "90", "100", "110", "120", "130", "140", "150", "160", "Capot"};
        field(panel, "Hauteur", bids, game.bid == 250 ? 9 : (game.bid - 80) / 10,
                value -> game.bid = value == 9 ? 250 : 80 + 10 * value);
        add(body, label("Le gagnant d’un pli ouvre le suivant. Choisissez le contrat pour que l’application calcule l’ordre au-delà du premier pli.", 14, MUTED, false), 10);
        add(body, button("Aller à la caméra", true, () -> show(CAMERA_TAB)), 14);
        add(body, button("Nouvelle donne", false, this::confirmReset), 8);
    }

    private void field(LinearLayout panel, String title, String[] choices, int selected,
                       java.util.function.IntConsumer change) {
        add(panel, label(title, 13, MUTED, true), 8);
        add(panel, button(choices[selected], false, () -> new android.app.AlertDialog.Builder(this)
                .setTitle(title).setSingleChoiceItems(choices, selected, (dialog, which) -> {
                    dialog.dismiss();
                    change.accept(which);
                    game.recalculateLeaders();
                    gameWarning = false;
                    save();
                    body.removeAllViews();
                    buildSettings();
                }).setNegativeButton("Fermer", null).show()), 3);
    }

    private void confirmReset() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Commencer une nouvelle donne ?")
                .setMessage("Les cartes jouées, la main et le contrat actuels seront effacés.")
                .setNegativeButton("Revenir", null)
                .setPositiveButton("Nouvelle donne", (dialog, which) -> {
                    game.plays.clear();
                    tracker.reset();
                    game.initialHand = 0;
                    game.contract = Game.UNSET;
                    game.bidder = 0;
                    game.bid = 80;
                    gameWarning = false;
                    game.recalculateLeaders();
                    save();
                    show(HAND_TAB);
                }).show();
    }

    private void chooseCards(boolean hand) {
        boolean resume = cameraOn;
        if (resume) {
            camera.stop();
            setCameraUi(false, "Caméra en pause");
        }
        ScrollView options = new ScrollView(this);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(4), dp(16), dp(12));
        options.addView(list);
        var builder = new android.app.AlertDialog.Builder(this)
                .setTitle(hand ? "Ma main" : "Quelle carte a été jouée ?")
                .setNegativeButton("Fermer", null).setView(options);
        if (hand) builder.setPositiveButton("Enregistrer", null);
        var dialog = builder.create();
        int[] selection = {game.initialHand};
        TextView count = label("", 15, MUTED, true);
        if (hand) {
            count.setText(Integer.bitCount(selection[0]) + " / 8 cartes");
            add(list, count, 6);
        }
        for (int suit = 0; suit < 4; suit++) {
            add(list, label(Game.SUIT_NAMES[suit], 14, Game.red(suit) ? RED : DARK, true), 8);
            for (int rowIndex = 0; rowIndex < 2; rowIndex++) {
                LinearLayout cards = row();
                for (int rank = 0; rank < 4; rank++) {
                    int card = suit * 8 + rowIndex * 4 + rank;
                    int bit = 1 << card;
                    Button choice = button(Game.cardName(card), false, null);
                    choice.setPadding(0, 0, 0, 0);
                    choice.setContentDescription(Game.cardDescription(card));
                    styleChoice(choice, card, hand && (selection[0] & bit) != 0);
                    choice.setEnabled(hand || !game.plays.contains(card));
                    if (!choice.isEnabled()) choice.setAlpha(.35f);
                    choice.setOnClickListener(view -> {
                        if (hand) {
                            if ((selection[0] & bit) == 0 && Integer.bitCount(selection[0]) == 8) return;
                            selection[0] ^= bit;
                            styleChoice(choice, card, (selection[0] & bit) != 0);
                            int size = Integer.bitCount(selection[0]);
                            count.setText(size + " / 8 cartes");
                            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(size == 8);
                        } else {
                            recordCard(card);
                            dialog.dismiss();
                        }
                    });
                    cards.addView(choice, equalWidth(3));
                }
                add(list, cards, 3);
            }
        }
        if (resume) dialog.setOnDismissListener(ignored -> startCamera());
        dialog.show();
        if (hand) {
            Button confirm = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
            confirm.setEnabled(Integer.bitCount(selection[0]) == 8);
            confirm.setOnClickListener(v -> {
                game.initialHand = selection[0];
                save();
                dialog.dismiss();
                show(BIDS_TAB);
            });
        }
    }

    private void styleChoice(Button button, int card, boolean selected) {
        button.setSelected(selected);
        button.setBackground(ripple(selected ? GREEN : PALE));
        button.setTextColor(selected ? Color.WHITE : ink(card));
    }

    private String cardList(List<Integer> cards) {
        List<String> names = new ArrayList<>();
        for (int card : cards) names.add(Game.cardName(card));
        return String.join("  ", names);
    }

    private void save() {
        try {
            JSONObject state = new JSONObject();
            state.put("plays", new JSONArray(game.plays));
            state.put("starter", game.starter);
            state.put("direction", game.direction);
            state.put("contract", game.contract);
            state.put("bidder", game.bidder);
            state.put("bid", game.bid);
            state.put("hand", game.initialHand);
            preferences.edit().putString("state", state.toString()).apply();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private void load() {
        try {
            JSONObject state = new JSONObject(preferences.getString("state", "{}"));
            game.starter = state.optInt("starter", 0);
            game.direction = state.optInt("direction", 1);
            game.contract = state.optInt("contract", Game.UNSET);
            game.bidder = state.optInt("bidder", 0);
            game.bid = state.optInt("bid", 80);
            game.initialHand = state.optInt("hand", 0);
            JSONArray plays = state.optJSONArray("plays");
            if (plays != null) {
                for (int i = 0; i < plays.length(); i++) game.add(plays.optInt(i, -1));
            }
        } catch (JSONException error) {
            preferences.edit().remove("state").apply();
        }
        game.recalculateLeaders();
    }

    private int ink(int card) {
        return Game.red(Game.suit(card)) ? RED : DARK;
    }

    private LinearLayout panel(LinearLayout parent, int color) {
        LinearLayout panel = column();
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.setBackground(background(color, 16));
        add(parent, panel, 8);
        return panel;
    }

    private void add(LinearLayout parent, View view, int margin) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(view, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button view = new Button(this);
        view.setText(text);
        view.setTextSize(14);
        view.setAllCaps(false);
        view.setMinHeight(dp(46));
        view.setMinimumHeight(dp(46));
        view.setMinimumWidth(0);
        view.setMinWidth(0);
        view.setPadding(dp(7), dp(6), dp(7), dp(6));
        view.setTextColor(primary ? Color.WHITE : DARK);
        view.setBackground(ripple(primary ? GREEN : PALE));
        view.setStateListAnimator(null);
        if (action != null) view.setOnClickListener(ignored -> action.run());
        return view;
    }

    private RippleDrawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(0x28000000), background(color, 13), null);
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private LinearLayout.LayoutParams equalWidth(int side) {
        var result = new LinearLayout.LayoutParams(0, -2, 1);
        result.setMargins(dp(side), 0, dp(side), 0);
        return result;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
