package fr.elotoha.coinche;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Rect;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class CardCamera {
    private static final long FRAME_INTERVAL_NS = 100_000_000L;
    private static final int MAX_SIDE = 900;

    private final MainActivity activity;
    private final PreviewView view;
    private final CardLocator locator;
    private final Consumer<Frame> onReading;
    private final Consumer<String> onError;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private int[] pixels = new int[0];
    private ProcessCameraProvider provider;
    private Preview preview;
    private ImageAnalysis analysis;
    private int session;
    private volatile int readingEpoch;
    private long lastFrame;

    CardCamera(MainActivity activity, PreviewView view, Consumer<Frame> onReading,
               Consumer<String> onError) throws IOException {
        this.activity = activity;
        this.view = view;
        this.onReading = onReading;
        this.onError = onError;
        locator = new CardLocator(new CardReader(activity.getAssets().open("glyphs.bin")));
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
                            .setResolutionStrategy(new ResolutionStrategy(new Size(1280, 960),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build();
                    analysis = new ImageAnalysis.Builder()
                            .setResolutionSelector(resolution)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build();
                    analysis.setAnalyzer(worker, image -> analyze(image, startedSession));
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

    record Frame(List<CardLocator.Corner> corners, float aspect) {}

    private void analyze(ImageProxy image, int frameSession) {
        int epoch = readingEpoch;
        Frame frame;
        try (image) {
            long now = System.nanoTime();
            if (now - lastFrame < FRAME_INTERVAL_NS) return;
            lastFrame = now;
            Rect crop = image.getCropRect();
            int rotation = image.getImageInfo().getRotationDegrees();
            boolean sideways = rotation == 90 || rotation == 270;
            int width = sideways ? crop.height() : crop.width();
            int height = sideways ? crop.width() : crop.height();
            if (width <= 0 || height <= 0) return;
            float scale = Math.min(1f, (float) MAX_SIDE / Math.max(width, height));
            int columns = Math.max(1, Math.round(width * scale));
            int rows = Math.max(1, Math.round(height * scale));
            if (pixels.length < columns * rows) pixels = new int[columns * rows];
            sample(image, crop, rotation, width, height, columns, rows);
            frame = new Frame(locator.locate(pixels, columns, rows), (float) rows / columns);
        }
        activity.runOnUiThread(() -> {
            if (session == frameSession && readingEpoch == epoch) onReading.accept(frame);
        });
    }

    private void sample(ImageProxy image, Rect crop, int rotation, int width, int height, int columns, int rows) {
        Plane yPlane = new Plane(image.getPlanes()[0]);
        Plane uPlane = new Plane(image.getPlanes()[1]);
        Plane vPlane = new Plane(image.getPlanes()[2]);
        for (int row = 0; row < rows; row++) {
            int y = (int) ((row + .5f) * height / rows);
            for (int column = 0; column < columns; column++) {
                int x = (int) ((column + .5f) * width / columns);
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
                pixels[row * columns + column] = (r << 16) | (g << 8) | b;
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
