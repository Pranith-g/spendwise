package com.pranith.spendwise;

import android.content.Context;
import android.graphics.Rect;
import android.net.Uri;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Runs offline ML Kit OCR on a screenshot URI and returns positioned lines. */
public final class UpiOcrReader {

    public interface Callback {
        void onSuccess(List<UpiScreenshotParser.OcrLine> lines, String rawText);
        void onError(String message);
    }

    private final TextRecognizer recognizer;

    public UpiOcrReader() {
        this.recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
    }

    public void read(Context context, Uri imageUri, Callback callback) {
        InputImage image;
        try {
            image = InputImage.fromFilePath(context, imageUri);
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            callback.onError("Could not open image: " + e.getMessage());
            return;
        }

        recognizer.process(image)
                .addOnSuccessListener(result -> {
                    List<UpiScreenshotParser.OcrLine> lines = new ArrayList<>();
                    for (Text.TextBlock block : result.getTextBlocks()) {
                        for (Text.Line line : block.getLines()) {
                            Rect box = line.getBoundingBox();
                            int left = box != null ? box.left : 0;
                            int top = box != null ? box.top : 0;
                            int right = box != null ? box.right : 0;
                            int bottom = box != null ? box.bottom : 20;
                            lines.add(new UpiScreenshotParser.OcrLine(
                                    line.getText(), left, top, right, bottom));
                        }
                    }
                    callback.onSuccess(lines, result.getText());
                })
                .addOnFailureListener(e ->
                        callback.onError("Could not read text: " + e.getMessage()));
    }

    public void close() {
        recognizer.close();
    }
}
