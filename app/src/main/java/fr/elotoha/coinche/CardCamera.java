package fr.elotoha.coinche;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Size;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

final class CardCamera {
    private static final long FRAME_INTERVAL_NS = 115_000_000L;

    private final MainActivity activity;
    private final PreviewView view;
    private final CardReader reader;
    private final IntConsumer onReading;
    private final Consumer<String> onError;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final int[] pixels = new int[CardReader.WIDTH * CardReader.HEIGHT];
    private ProcessCameraProvider provider;
    private Preview preview;
    private ImageAnalysis analysis;
    private int session;
    private volatile int readingEpoch;
    private long lastFrame;

    CardCamera(MainActivity activity, PreviewView view, IntConsumer onReading,
               Consumer<String> onError) throws IOException {
        this.activity = activity;
        this.view = view;
        this.onReading = onReading;
        this.onError = onError;
        reader = new CardReader(activity.getAssets().open("glyphs.bin"));
    }

    static RectF guide(int width, int height) {
        float h = Math.min(height * .48f, width * .53f * CardReader.HEIGHT / CardReader.WIDTH);
        float w = h * CardReader.WIDTH / CardReader.HEIGHT;
        return new RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2);
    }

    void start() {
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        stop();
        int startedSession = session;
        view.post(() -> {
            if (session != startedSession) return;
            ViewPort viewport = view.getViewPort();
            if (viewport == null) {
                onError.accept("Aperçu indisponible. Réessayez d’activer la caméra.");
                return;
            }
            RectF guide = guide(view.getWidth(), view.getHeight());
            guide.left /= view.getWidth();
            guide.right /= view.getWidth();
            guide.top /= view.getHeight();
            guide.bottom /= view.getHeight();

            var providerFuture = ProcessCameraProvider.getInstance(activity);
            providerFuture.addListener(() -> {
                if (session != startedSession) return;
                try {
                    provider = providerFuture.get();
                    CameraSelector back = CameraSelector.DEFAULT_BACK_CAMERA;
                    if (!provider.hasCamera(back)) {
                        onError.accept("Caméra arrière indisponible. Vous pouvez saisir les cartes à la main.");
                        return;
                    }
                    preview = new Preview.Builder().build();
                    preview.setSurfaceProvider(view.getSurfaceProvider());
                    ResolutionSelector resolution = new ResolutionSelector.Builder()
                            .setResolutionStrategy(new ResolutionStrategy(new Size(1280, 720),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build();
                    analysis = new ImageAnalysis.Builder()
                            .setResolutionSelector(resolution)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build();
                    analysis.setAnalyzer(worker, image -> analyze(image, startedSession, guide));
                    UseCaseGroup group = new UseCaseGroup.Builder().setViewPort(viewport)
                            .addUseCase(preview).addUseCase(analysis).build();
                    provider.bindToLifecycle(activity, back, group);
                } catch (Exception error) {
                    stop();
                    onError.accept("Impossible d’ouvrir la caméra. Vérifiez les autorisations et réessayez.");
                }
            }, ContextCompat.getMainExecutor(activity));
        });
    }

    void invalidateReadings() {
        readingEpoch++;
    }

    void stop() {
        session++;
        invalidateReadings();
        if (analysis != null) analysis.clearAnalyzer();
        if (provider != null && preview != null && analysis != null) provider.unbind(preview, analysis);
        analysis = null;
        preview = null;
    }

    void close() {
        stop();
        worker.shutdown();
    }

    private void analyze(ImageProxy image, int frameSession, RectF guide) {
        int epoch = readingEpoch;
        int card;
        try (image) {
            long now = System.nanoTime();
            if (now - lastFrame < FRAME_INTERVAL_NS) return;
            lastFrame = now;
            sample(image, guide);
            card = reader.read(pixels);
        }
        activity.runOnUiThread(() -> {
            if (session == frameSession && readingEpoch == epoch) onReading.accept(card);
        });
    }

    private void sample(ImageProxy image, RectF guide) {
        Rect crop = image.getCropRect();
        int rotation = image.getImageInfo().getRotationDegrees();
        boolean sideways = rotation == 90 || rotation == 270;
        int width = sideways ? crop.height() : crop.width();
        int height = sideways ? crop.width() : crop.height();
        Plane yPlane = new Plane(image.getPlanes()[0]);
        Plane uPlane = new Plane(image.getPlanes()[1]);
        Plane vPlane = new Plane(image.getPlanes()[2]);
        for (int row = 0; row < CardReader.HEIGHT; row++) {
            int y = (int) ((guide.top + (row + .5f) * guide.height() / CardReader.HEIGHT) * height);
            for (int column = 0; column < CardReader.WIDTH; column++) {
                int x = (int) ((guide.left + (column + .5f) * guide.width() / CardReader.WIDTH) * width);
                int sourceX = crop.left + switch (rotation) {
                    case 90 -> y;
                    case 180 -> crop.width() - 1 - x;
                    case 270 -> crop.width() - 1 - y;
                    default -> x;
                };
                int sourceY = crop.top + switch (rotation) {
                    case 90 -> crop.height() - 1 - x;
                    case 180 -> crop.height() - 1 - y;
                    case 270 -> x;
                    default -> y;
                };
                int luma = Math.max(0, yPlane.at(sourceX, sourceY) - 16) * 298;
                int u = uPlane.at(sourceX / 2, sourceY / 2) - 128;
                int v = vPlane.at(sourceX / 2, sourceY / 2) - 128;
                int r = clamp((luma + 409 * v + 128) >> 8);
                int g = clamp((luma - 100 * u - 208 * v + 128) >> 8);
                int b = clamp((luma + 516 * u + 128) >> 8);
                pixels[row * CardReader.WIDTH + column] = (r << 16) | (g << 8) | b;
            }
        }
    }

    private static int clamp(int color) {
        return Math.max(0, Math.min(255, color));
    }

    private static final class Plane {
        private final ByteBuffer data;
        private final int rowStride;
        private final int pixelStride;
        private final int offset;

        Plane(ImageProxy.PlaneProxy plane) {
            data = plane.getBuffer();
            rowStride = plane.getRowStride();
            pixelStride = plane.getPixelStride();
            offset = data.position();
        }

        int at(int x, int y) {
            return data.get(offset + y * rowStride + x * pixelStride) & 255;
        }
    }
}
