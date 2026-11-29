package fr.elotoha.coinche;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Offline adapter for the pinned 52-class card-index model. */
final class YoloCards implements AutoCloseable {
    private static final int SIZE = 416;
    private static final int PIXELS = SIZE * SIZE;
    private static final int CLASSES = 52;
    private static final float MIN_CONFIDENCE = .25f;
    private static final float PAD_VALUE = 114 / 255f;
    // Model order: 10, 2–9, A, J, K, Q. Each rank is ordered ♣, ♦, ♥, ♠.
    private static final int[] RANKS = {3, -1, -1, -1, -1, -1, 0, 1, 2, 7, 4, 6, 5};
    private static final long[] INPUT_SHAPE = {1, 3, SIZE, SIZE};

    private final OrtEnvironment environment = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String inputName;
    private final FloatBuffer input = ByteBuffer.allocateDirect(3 * PIXELS * Float.BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();

    YoloCards(ByteBuffer model) throws OrtException {
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            options.setInterOpNumThreads(1);
            session = environment.createSession(model, options);
        }
        try {
            if (session.getNumInputs() != 1 || session.getNumOutputs() != 1) {
                throw new IllegalArgumentException("Modèle YOLO inattendu");
            }
            inputName = session.getInputNames().iterator().next();
            var info = (TensorInfo) session.getInputInfo().get(inputName).getInfo();
            if (!Arrays.equals(info.getShape(), INPUT_SHAPE)) {
                throw new IllegalArgumentException("Dimensions du modèle YOLO inattendues");
            }
        } catch (OrtException | RuntimeException error) {
            try {
                session.close();
            } catch (OrtException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
    }

    List<Box> locate(int[] rgb, int width, int height) throws OrtException {
        float scale = SIZE / (float) Math.max(width, height);
        int scaledWidth = Math.min(SIZE, Math.max(1, Math.round(width * scale)));
        int scaledHeight = Math.min(SIZE, Math.max(1, Math.round(height * scale)));
        int left = (SIZE - scaledWidth) / 2;
        int top = (SIZE - scaledHeight) / 2;
        writeInput(rgb, width, height, scaledWidth, scaledHeight, left, top);
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, input, INPUT_SHAPE);
             OrtSession.Result result = session.run(Collections.singletonMap(inputName, tensor))) {
            OnnxTensor output = (OnnxTensor) result.get(0);
            long[] shape = output.getInfo().getShape();
            if (shape.length != 3 || shape[0] != 1 || shape[1] != 4 + CLASSES || shape[2] < 1 || shape[2] > 10_000) {
                throw new IllegalArgumentException("Sortie du modèle YOLO inattendue");
            }
            return readBoxes(output.getFloatBuffer(), (int) shape[2], scaledWidth, scaledHeight, left, top);
        }
    }

    private void writeInput(int[] rgb, int width, int height, int scaledWidth, int scaledHeight, int left, int top) {
        for (int i = 0; i < input.capacity(); i++) input.put(i, PAD_VALUE);
        for (int y = 0; y < scaledHeight; y++) {
            float sourceY = Math.max(0, (y + .5f) * height / scaledHeight - .5f);
            int y0 = (int) sourceY;
            int y1 = Math.min(y0 + 1, height - 1);
            float dy = sourceY - y0;
            int out = (top + y) * SIZE + left;
            for (int x = 0; x < scaledWidth; x++) {
                float sourceX = Math.max(0, (x + .5f) * width / scaledWidth - .5f);
                int x0 = (int) sourceX;
                int x1 = Math.min(x0 + 1, width - 1);
                float dx = sourceX - x0;
                int a = rgb[y0 * width + x0];
                int b = rgb[y0 * width + x1];
                int c = rgb[y1 * width + x0];
                int d = rgb[y1 * width + x1];
                for (int channel = 0; channel < 3; channel++) {
                    int shift = 16 - 8 * channel;
                    float topValue = interpolate(a >> shift & 255, b >> shift & 255, dx);
                    float bottomValue = interpolate(c >> shift & 255, d >> shift & 255, dx);
                    input.put(channel * PIXELS + out + x, interpolate(topValue, bottomValue, dy) / 255f);
                }
            }
        }
        input.rewind();
    }

    private static float interpolate(float a, float b, float amount) {
        return a + (b - a) * amount;
    }

    private static List<Box> readBoxes(FloatBuffer output, int count, int width, int height, int left, int top) {
        var candidates = new ArrayList<Box>();
        for (int i = 0; i < count; i++) {
            int bestClass = -1;
            float score = MIN_CONFIDENCE;
            for (int cls = 0; cls < CLASSES; cls++) {
                float candidate = output.get((4 + cls) * count + i);
                if (candidate > score) {
                    score = candidate;
                    bestClass = cls;
                }
            }
            if (bestClass < 0) continue;
            int rank = RANKS[bestClass / 4];
            if (rank < 0) continue;
            int card = (bestClass % 4) * 8 + rank;
            float x = output.get(i) - left;
            float y = output.get(count + i) - top;
            float w = output.get(2 * count + i) / 2;
            float h = output.get(3 * count + i) / 2;
            var box = new Box(card, clip((x - w) / width), clip((y - h) / height),
                    clip((x + w) / width), clip((y + h) / height), score);
            if (box.right > box.left && box.bottom > box.top) candidates.add(box);
        }
        candidates.sort(Comparator.comparingDouble(Box::score).reversed());
        var result = new ArrayList<Box>();
        int read = 0;
        for (Box candidate : candidates) {
            int bit = 1 << candidate.card;
            if ((read & bit) != 0) continue;
            boolean overlaps = false;
            for (Box kept : result) {
                if (candidate.overlap(kept) >= .55f) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                read |= bit;
                result.add(candidate);
            }
        }
        return result;
    }

    private static float clip(float value) {
        return Math.max(0, Math.min(1, value));
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }

    record Box(int card, float left, float top, float right, float bottom, float score) {
        float overlap(Box other) {
            float w = Math.max(0, Math.min(right, other.right) - Math.max(left, other.left));
            float h = Math.max(0, Math.min(bottom, other.bottom) - Math.max(top, other.top));
            float union = (right - left) * (bottom - top) + (other.right - other.left) * (other.bottom - other.top) - w * h;
            return w * h / union;
        }
    }
}
