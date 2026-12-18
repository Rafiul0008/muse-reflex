package com.muse.reflex;

import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** On-device OCR (ML Kit bundled Latin model). Eyes only — no decisions. */
public class OcrEngine {
    private static volatile TextRecognizer recognizer;

    private static TextRecognizer get() {
        if (recognizer == null) {
            synchronized (OcrEngine.class) {
                if (recognizer == null) {
                    recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                }
            }
        }
        return recognizer;
    }

    public static class Word {
        public final String text;
        public final Rect bounds;
        Word(String t, Rect b) { text = t; bounds = b; }
    }

    public static class Result {
        public long ms;
        public JSONObject json;
        public List<Word> words = new ArrayList<>();
    }

    private static JSONArray boundsJson(Rect r, int dx, int dy) throws Exception {
        JSONArray b = new JSONArray();
        if (r == null) { b.put(0); b.put(0); b.put(0); b.put(0); return b; }
        b.put(r.left + dx); b.put(r.top + dy); b.put(r.right + dx); b.put(r.bottom + dy);
        return b;
    }

    /** OCR a bitmap; dx/dy = offset of bitmap origin in device coordinates. */
    public static Result ocr(Bitmap bmp, int dx, int dy) throws Exception {
        long t0 = System.currentTimeMillis();
        InputImage image = InputImage.fromBitmap(bmp, 0);
        Text text = Tasks.await(get().process(image), 30, TimeUnit.SECONDS);
        Result res = new Result();
        JSONObject out = new JSONObject();
        JSONArray blocks = new JSONArray();
        JSONArray lines = new JSONArray();
        for (Text.TextBlock block : text.getTextBlocks()) {
            JSONObject bo = new JSONObject();
            bo.put("text", block.getText());
            bo.put("bounds", boundsJson(block.getBoundingBox(), dx, dy));
            blocks.put(bo);
            for (Text.Line line : block.getLines()) {
                JSONObject lo = new JSONObject();
                lo.put("text", line.getText());
                lo.put("bounds", boundsJson(line.getBoundingBox(), dx, dy));
                JSONArray ws = new JSONArray();
                for (Text.Element el : line.getElements()) {
                    JSONObject wo = new JSONObject();
                    wo.put("text", el.getText());
                    wo.put("bounds", boundsJson(el.getBoundingBox(), dx, dy));
                    ws.put(wo);
                    Rect r = el.getBoundingBox();
                    Rect dev = r == null ? new Rect()
                            : new Rect(r.left + dx, r.top + dy, r.right + dx, r.bottom + dy);
                    res.words.add(new Word(el.getText(), dev));
                }
                lo.put("words", ws);
                lines.put(lo);
            }
        }
        res.ms = System.currentTimeMillis() - t0;
        out.put("ms", res.ms);
        out.put("blocks", blocks);
        out.put("lines", lines);
        res.json = out;
        return res;
    }
}
