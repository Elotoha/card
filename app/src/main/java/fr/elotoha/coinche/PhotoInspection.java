package fr.elotoha.coinche;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

final class PhotoInspection {
    private static final int MAX_SIDE = 1440;

    static Result inspect(ContentResolver resolver, Uri uri, CardVision vision) throws IOException {
        Bitmap photo = decode(resolver, uri);
        int width = photo.getWidth();
        int height = photo.getHeight();
        int[] pixels = new int[width * height];
        photo.getPixels(pixels, 0, width, 0, 0, width, height);
        List<CardLocator.Corner> corners = new ArrayList<>();
        int cards = 0;
        for (CardLocator.Corner corner : vision.locate(pixels, width, height)) {
            if (corner.card() >= 0) {
                int bit = 1 << corner.card();
                if ((cards & bit) != 0) continue;
                cards |= bit;
            }
            corners.add(corner);
        }
        return new Result(photo, corners, cards);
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

    record Result(Bitmap photo, List<CardLocator.Corner> corners, int cards) {}
}
