package com.pranith.spendwise;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs offline dual ML Kit OCR on a screenshot URI and returns positioned, fused lines:
 * 1) Latin recognizer for sharpest English merchant names (e.g. "Flipkart") and digits (e.g. "342").
 * 2) Devanagari recognizer solely to detect/confirm the Indian Rupee symbol ("₹") and sign.
 *
 * For tall / full-page scrolling screenshots, slices the image into overlapping vertical
 * tiles so ML Kit never downscales the width into unreadable text.
 */
public final class UpiOcrReader {

    public interface Callback {
        void onSuccess(List<UpiScreenshotParser.OcrLine> lines, String rawText);
        void onError(String message);
    }

    private interface DualCallback {
        void onDone(List<UpiScreenshotParser.OcrLine> mergedLines);
        void onError(String message);
    }

    private static final int MAX_TILE_WIDTH = 1600;
    private static final float TALL_ASPECT_THRESHOLD = 2.2f;
    private static final float TILE_HEIGHT_TO_WIDTH = 1.9f;
    private static final float TILE_OVERLAP_FRACTION = 0.18f;

    private final TextRecognizer latinRecognizer;
    private final TextRecognizer devanagariRecognizer;
    private final ExecutorService executor;
    private final Handler mainHandler;
    private volatile boolean closed = false;

    public UpiOcrReader() {
        this.latinRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        this.devanagariRecognizer = TextRecognition.getClient(
                new DevanagariTextRecognizerOptions.Builder().build());
        this.executor = Executors.newSingleThreadExecutor();
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    public void read(Context context, Uri imageUri, Callback callback) {
        final Context appContext = context.getApplicationContext();
        executor.execute(() -> {
            if (closed) {
                return;
            }
            try {
                int[] bounds = readImageBounds(appContext, imageUri);
                int orientation = readExifOrientation(appContext, imageUri);
                int rawW = bounds[0];
                int rawH = bounds[1];

                if (rawW <= 0 || rawH <= 0) {
                    postFallback(appContext, imageUri, callback);
                    return;
                }

                boolean rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90
                        || orientation == ExifInterface.ORIENTATION_ROTATE_270
                        || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                        || orientation == ExifInterface.ORIENTATION_TRANSVERSE;
                int dispW = rotated ? rawH : rawW;
                int dispH = rotated ? rawW : rawH;
                boolean isTall = dispH > dispW * TALL_ASPECT_THRESHOLD;

                if (!isTall) {
                    int sample = computeSampleSize(rawW, MAX_TILE_WIDTH);
                    Bitmap bitmap = decodeBitmap(appContext, imageUri, sample, orientation);
                    if (bitmap == null) {
                        postFallback(appContext, imageUri, callback);
                        return;
                    }
                    mainHandler.post(() -> processSingleBitmap(bitmap, callback));
                    return;
                }

                List<TileSpec> tiles = buildTiles(rawW, rawH, orientation);
                if (tiles.isEmpty()) {
                    postFallback(appContext, imageUri, callback);
                    return;
                }
                List<UpiScreenshotParser.OcrLine> collected = new ArrayList<>();
                mainHandler.post(() -> processTileAt(appContext, imageUri, tiles, 0,
                        collected, orientation, callback));
            } catch (Exception | OutOfMemoryError e) {
                postFallback(appContext, imageUri, callback);
            }
        });
    }

    private void runDualRecognizers(InputImage image, int yOffset, float coordScale,
                                    Runnable onFinished, DualCallback callback) {
        if (closed) {
            onFinished.run();
            return;
        }
        final List<UpiScreenshotParser.OcrLine> latinOut = new ArrayList<>();
        final List<UpiScreenshotParser.OcrLine> devOut = new ArrayList<>();
        final int[] remaining = {2};
        final String[] lastError = {null};

        Runnable completeOne = () -> {
            remaining[0]--;
            if (remaining[0] > 0) {
                return;
            }
            onFinished.run();
            if (closed) {
                return;
            }
            if (latinOut.isEmpty() && devOut.isEmpty() && lastError[0] != null) {
                callback.onError("Could not read text: " + lastError[0]);
                return;
            }
            callback.onDone(DualOcrMerger.merge(latinOut, devOut));
        };

        latinRecognizer.process(image)
                .addOnSuccessListener(result -> {
                    latinOut.addAll(extractLines(result, yOffset, coordScale));
                    completeOne.run();
                })
                .addOnFailureListener(e -> {
                    lastError[0] = e.getMessage();
                    completeOne.run();
                });

        devanagariRecognizer.process(image)
                .addOnSuccessListener(result -> {
                    devOut.addAll(extractLines(result, yOffset, coordScale));
                    completeOne.run();
                })
                .addOnFailureListener(e -> {
                    if (lastError[0] == null) {
                        lastError[0] = e.getMessage();
                    }
                    completeOne.run();
                });
    }

    private void processSingleBitmap(Bitmap bitmap, Callback callback) {
        if (closed) {
            recycleQuietly(bitmap);
            return;
        }
        InputImage image = InputImage.fromBitmap(bitmap, 0);
        runDualRecognizers(image, 0, 1f, () -> recycleQuietly(bitmap), new DualCallback() {
            @Override
            public void onDone(List<UpiScreenshotParser.OcrLine> mergedLines) {
                callback.onSuccess(mergedLines, buildReadingOrderText(mergedLines));
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    private void processTileAt(Context context, Uri uri, List<TileSpec> tiles, int index,
                               List<UpiScreenshotParser.OcrLine> collected,
                               int orientation, Callback callback) {
        if (closed) {
            return;
        }
        if (index >= tiles.size()) {
            List<UpiScreenshotParser.OcrLine> deduped = deduplicateLines(collected);
            callback.onSuccess(deduped, buildReadingOrderText(deduped));
            return;
        }

        final TileSpec tile = tiles.get(index);
        executor.execute(() -> {
            if (closed) {
                return;
            }
            Bitmap slice = decodeTile(context, uri, tile, orientation);
            if (slice == null) {
                if (index == 0) {
                    postFallback(context, uri, callback);
                } else {
                    mainHandler.post(() -> processTileAt(context, uri, tiles, index + 1,
                            collected, orientation, callback));
                }
                return;
            }
            mainHandler.post(() -> {
                if (closed) {
                    recycleQuietly(slice);
                    return;
                }
                InputImage input = InputImage.fromBitmap(slice, 0);
                runDualRecognizers(input, tile.outputTop, tile.coordScale,
                        () -> recycleQuietly(slice),
                        new DualCallback() {
                            @Override
                            public void onDone(List<UpiScreenshotParser.OcrLine> mergedLines) {
                                collected.addAll(mergedLines);
                                processTileAt(context, uri, tiles, index + 1,
                                        collected, orientation, callback);
                            }

                            @Override
                            public void onError(String message) {
                                processTileAt(context, uri, tiles, index + 1,
                                        collected, orientation, callback);
                            }
                        });
            });
        });
    }

    private void postFallback(Context context, Uri imageUri, Callback callback) {
        mainHandler.post(() -> {
            if (closed) {
                return;
            }
            InputImage image;
            try {
                image = InputImage.fromFilePath(context, imageUri);
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                callback.onError("Could not open image: " + e.getMessage());
                return;
            }
            runDualRecognizers(image, 0, 1f, () -> {
            }, new DualCallback() {
                @Override
                public void onDone(List<UpiScreenshotParser.OcrLine> mergedLines) {
                    callback.onSuccess(mergedLines, buildReadingOrderText(mergedLines));
                }

                @Override
                public void onError(String message) {
                    callback.onError(message);
                }
            });
        });
    }

    private static List<UpiScreenshotParser.OcrLine> extractLines(Text result, int yOffset,
                                                                  float coordScale) {
        List<UpiScreenshotParser.OcrLine> lines = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                Rect box = line.getBoundingBox();
                int left = box != null ? Math.round(box.left * coordScale) : 0;
                int top = (box != null ? Math.round(box.top * coordScale) : 0) + yOffset;
                int right = box != null ? Math.round(box.right * coordScale) : 0;
                int bottom = (box != null ? Math.round(box.bottom * coordScale) : 20) + yOffset;
                lines.add(new UpiScreenshotParser.OcrLine(
                        DualOcrMerger.normalizeRupee(line.getText()), left, top, right, bottom));
            }
        }
        return lines;
    }

    /** Removes duplicate lines detected inside overlapping strips between adjacent tiles. */
    private static List<UpiScreenshotParser.OcrLine> deduplicateLines(
            List<UpiScreenshotParser.OcrLine> all) {
        List<UpiScreenshotParser.OcrLine> sorted = new ArrayList<>(all);
        sorted.sort(Comparator.comparingDouble(UpiScreenshotParser.OcrLine::centerY)
                .thenComparingInt(l -> l.left));

        List<UpiScreenshotParser.OcrLine> result = new ArrayList<>();
        for (UpiScreenshotParser.OcrLine candidate : sorted) {
            if (candidate.text.isEmpty()) {
                continue;
            }
            String normCand = normalize(candidate.text);
            boolean duplicate = false;
            for (int i = result.size() - 1; i >= 0; i--) {
                UpiScreenshotParser.OcrLine prev = result.get(i);
                float dy = Math.abs(candidate.centerY() - prev.centerY());
                int minH = Math.min(candidate.height(), prev.height());
                if (dy > Math.max(24f, minH * 0.9f)) {
                    if (candidate.centerY() - prev.centerY() > Math.max(60f, minH * 2f)) {
                        break;
                    }
                    continue;
                }
                boolean xOverlap = candidate.left <= prev.right + 16
                        && candidate.right >= prev.left - 16;
                if (!xOverlap || dy > Math.max(12f, minH * 0.6f)) {
                    continue;
                }
                String normPrev = normalize(prev.text);
                if (!normCand.isEmpty() && normCand.equals(normPrev)) {
                    // Prefer whichever overlapping copy carries the ₹ symbol if one dropped it.
                    if (!prev.text.contains("₹") && candidate.text.contains("₹")) {
                        result.set(i, candidate);
                    }
                    duplicate = true;
                    break;
                }
                if (!normCand.isEmpty() && !normPrev.isEmpty()
                        && normCand.length() >= 4 && normPrev.length() >= 4
                        && (normCand.contains(normPrev) || normPrev.contains(normCand))) {
                    if (candidate.text.length() > prev.text.length()) {
                        result.set(i, candidate);
                    }
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                result.add(candidate);
            }
        }
        return result;
    }

    private static String buildReadingOrderText(List<UpiScreenshotParser.OcrLine> lines) {
        List<String> rows = UpiScreenshotParser.groupIntoRows(lines);
        StringBuilder sb = new StringBuilder();
        for (String row : rows) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(row);
        }
        return sb.toString();
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static List<TileSpec> buildTiles(int rawW, int rawH, int orientation) {
        List<TileSpec> tiles = new ArrayList<>();
        boolean verticalRaw = orientation == ExifInterface.ORIENTATION_NORMAL
                || orientation == ExifInterface.ORIENTATION_UNDEFINED
                || orientation == ExifInterface.ORIENTATION_ROTATE_180;
        if (!verticalRaw) {
            return tiles;
        }
        int sample = computeSampleSize(rawW, MAX_TILE_WIDTH);
        int tileH = Math.max(rawW, Math.round(rawW * TILE_HEIGHT_TO_WIDTH));
        int overlap = Math.round(tileH * TILE_OVERLAP_FRACTION);
        int step = Math.max(100, tileH - overlap);

        int y = 0;
        while (y < rawH) {
            int bottom = Math.min(rawH, y + tileH);
            Rect rect = new Rect(0, y, rawW, bottom);
            int outputTop = orientation == ExifInterface.ORIENTATION_ROTATE_180
                    ? (rawH - bottom) / sample : y / sample;
            tiles.add(new TileSpec(rect, sample, outputTop, 1f));
            if (bottom >= rawH) {
                break;
            }
            y += step;
        }
        return tiles;
    }

    private static int[] readImageBounds(Context context, Uri uri) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is != null) {
                BitmapFactory.decodeStream(is, null, opts);
            }
        } catch (IOException | SecurityException ignored) {
        }
        return new int[]{opts.outWidth, opts.outHeight};
    }

    private static int readExifOrientation(Context context, Uri uri) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return ExifInterface.ORIENTATION_NORMAL;
            }
            ExifInterface exif = new ExifInterface(is);
            return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | SecurityException ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static int computeSampleSize(int width, int targetMaxWidth) {
        int sample = 1;
        while (width / (sample * 2) >= targetMaxWidth) {
            sample *= 2;
        }
        return Math.max(1, sample);
    }

    private static Bitmap decodeBitmap(Context context, Uri uri, int sampleSize, int orientation) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            decoded = BitmapFactory.decodeStream(is, null, opts);
        } catch (IOException | SecurityException | OutOfMemoryError e) {
            return null;
        }
        return applyExifRotation(decoded, orientation);
    }

    private static Bitmap decodeTile(Context context, Uri uri, TileSpec tile, int orientation) {
        BitmapRegionDecoder decoder = null;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            decoder = BitmapRegionDecoder.newInstance(is, false);
            if (decoder == null) {
                return null;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = tile.sampleSize;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap raw = decoder.decodeRegion(tile.rect, opts);
            return applyExifRotation(raw, orientation);
        } catch (IOException | SecurityException | IllegalArgumentException | OutOfMemoryError e) {
            return null;
        } finally {
            if (decoder != null) {
                decoder.recycle();
            }
        }
    }

    private static Bitmap applyExifRotation(Bitmap src, int orientation) {
        if (src == null) {
            return null;
        }
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                m.postRotate(90);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                m.postRotate(180);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                m.postRotate(270);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                m.preScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                m.preScale(1, -1);
                break;
            default:
                return src;
        }
        try {
            Bitmap rotated = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (rotated != src) {
                src.recycle();
            }
            return rotated;
        } catch (OutOfMemoryError e) {
            return src;
        }
    }

    private static void recycleQuietly(Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    public void close() {
        closed = true;
        executor.shutdownNow();
        latinRecognizer.close();
        devanagariRecognizer.close();
    }

    private static final class TileSpec {
        final Rect rect;
        final int sampleSize;
        final int outputTop;
        final float coordScale;

        TileSpec(Rect rect, int sampleSize, int outputTop, float coordScale) {
            this.rect = rect;
            this.sampleSize = sampleSize;
            this.outputTop = outputTop;
            this.coordScale = coordScale;
        }
    }
}
