package fr.elotoha.coinche;

import javax.imageio.ImageIO;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.HashSet;

public final class YoloSmoke {
    private YoloSmoke() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length % 2 == 0) {
            throw new IllegalArgumentException("Expected MODEL IMAGE CARD_ID [IMAGE CARD_ID ...]");
        }
        try (var channel = FileChannel.open(Path.of(args[0]));
             var detector = new YoloCards(channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size()))) {
            for (int i = 1; i < args.length; i += 2) {
                Path path = Path.of(args[i]);
                int expectedCard = Integer.parseInt(args[i + 1]);
                var image = ImageIO.read(path.toFile());
                int width = image.getWidth();
                int height = image.getHeight();
                var boxes = detector.locate(image.getRGB(0, 0, width, height, null, 0, width), width, height);
                var cards = new HashSet<Integer>();
                for (var box : boxes) {
                    if (!cards.add(box.card()) || box.left() < 0 || box.top() < 0
                            || box.right() > 1 || box.bottom() > 1
                            || box.right() <= box.left() || box.bottom() <= box.top()) {
                        throw new AssertionError(path + ": invalid or duplicate box " + box);
                    }
                }
                if (!cards.contains(expectedCard)) {
                    throw new AssertionError(path + ": expected " + expectedCard + ", got " + boxes);
                }
                System.out.println(path.getFileName() + " -> " + boxes);
            }
        }
    }
}
