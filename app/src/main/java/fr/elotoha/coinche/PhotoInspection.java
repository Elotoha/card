package fr.elotoha.coinche;

import ai.onnxruntime.OrtException;

import android.content.ContentResolver;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

final class PhotoInspection implements AutoCloseable {
    private static final int MAX_SIDE = 1440;
    private static final String MODEL_NAME = "card-reader.onnx";
    private static final String LOG_TAG = "CardInspection";

    private final CardVision contours;
    private final YoloCards yolo;
    private final boolean modelUnavailable;

    PhotoInspection(AssetManager assets) throws IOException {
        contours = new CardVision(new CardReader(assets.open("glyphs.bin")));
        YoloCards loaded = null;
        boolean failed = false;
        try {
            var asset = assets.openFd(MODEL_NAME);
            try (FileInputStream input = asset.createInputStream()) {
                loaded = new YoloCards(input.getChannel().map(
                        FileChannel.MapMode.READ_ONLY, asset.getStartOffset(), asset.getLength()));
            }
        } catch (FileNotFoundException ignored) {
            // The standard build supports contour inspection without the optional asset.
        } catch (IOException | OrtException | RuntimeException | LinkageError error) {
            failed = true;
            Log.w(LOG_TAG, "Could not load the personal model", error);
        }
        yolo = loaded;
        modelUnavailable = failed;
    }

    Result inspect(ContentResolver resolver, Uri uri) throws IOException {
        return inspect(decode(resolver, uri));
    }

    Result inspect(Bitmap photo) {
        float scale = Math.min(1f, (float) MAX_SIDE / Math.max(photo.getWidth(), photo.getHeight()));
        if (scale < 1f) {
            photo = Bitmap.createScaledBitmap(photo, Math.max(1, Math.round(photo.getWidth() * scale)),
                    Math.max(1, Math.round(photo.getHeight() * scale)), true);
        }
        int width = photo.getWidth();
        int height = photo.getHeight();
        int[] pixels = new int[width * height];
        photo.getPixels(pixels, 0, width, 0, 0, width, height);
        List<CardLocator.Corner> corners = new ArrayList<>();
        int cards = 0;
        for (CardLocator.Corner corner : contours.locate(pixels, width, height)) {
            if (corner.card() >= 0) {
                int bit = 1 << corner.card();
                if ((cards & bit) != 0) continue;
                cards |= bit;
            }
            corners.add(corner);
        }
        List<YoloCards.Box> boxes = null;
        boolean failed = modelUnavailable;
        if (yolo != null) {
            try {
                boxes = yolo.locate(pixels, width, height);
            } catch (OrtException | RuntimeException error) {
                failed = true;
                Log.w(LOG_TAG, "Could not read this image with the personal model", error);
            }
        }
        return new Result(photo, corners, cards, boxes, failed);
    }

    @Override
    public void close() {
        if (yolo == null) return;
        try {
            yolo.close();
        } catch (OrtException error) {
            Log.w(LOG_TAG, "Could not close the personal model", error);
        }
    }

    private static Bitmap decode(ContentResolver resolver, Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri),
                    (decoder, info, source) -> {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        int width = info.getSize().getWidth();
                        int height = info.getSize().getHeight();
                        float scale = Math.min(1f, (float) MAX_SIDE / Math.max(width, height));
                        decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                                Math.max(1, Math.round(height * scale)));
                    });
        }
        var options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_SIDE * 1.35f) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap;
        try (InputStream stream = resolver.openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) throw new IOException("Photo illisible");
        return orient(resolver, uri, bitmap);
    }

    private static Bitmap orient(ContentResolver resolver, Uri uri, Bitmap photo) {
        int orientation;
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) return photo;
            orientation = new ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException error) {
            return photo;
        }
        Matrix conversion = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> conversion.setScale(-1, 1);
            case ExifInterface.ORIENTATION_ROTATE_180 -> conversion.setRotate(180);
            case ExifInterface.ORIENTATION_FLIP_VERTICAL -> conversion.setScale(1, -1);
            case ExifInterface.ORIENTATION_TRANSPOSE -> {
                conversion.setRotate(90);
                conversion.postScale(-1, 1);
            }
            case ExifInterface.ORIENTATION_ROTATE_90 -> conversion.setRotate(90);
            case ExifInterface.ORIENTATION_TRANSVERSE -> {
                conversion.setRotate(270);
                conversion.postScale(-1, 1);
            }
            case ExifInterface.ORIENTATION_ROTATE_270 -> conversion.setRotate(270);
            default -> { return photo; }
        }
        Bitmap rotated = Bitmap.createBitmap(photo, 0, 0, photo.getWidth(), photo.getHeight(), conversion, true);
        if (rotated != photo) photo.recycle();
        return rotated;
    }

    record Result(Bitmap photo, List<CardLocator.Corner> corners, int cards,
                  List<YoloCards.Box> boxes, boolean modelUnavailable) {}
}
