package com.ghaida.photosort;

import android.content.ContentResolver;
import android.graphics.*;
import android.util.Log;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.*;
import com.google.mlkit.vision.label.*;
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.*;

/** Decides the group of one photo. Everything runs on the phone. */
final class Classifier implements AutoCloseable {
    static boolean log;
    private static final Set<String> PAPER = new HashSet<>(Arrays.asList("Paper", "Receipt", "Passport", "Newspaper", "News", "Menu", "Handwriting", "Document")),
        PEOPLE = new HashSet<>(Arrays.asList("Selfie", "Baby", "Bride", "Groom", "Beard", "Moustache", "Smile", "Laugh", "Grandparent", "Bangs", "Crowd", "Team", "Crew", "Dude", "Person")),
        VIEWS = new HashSet<>(Arrays.asList("Himalayan", "Iceberg", "Cliff", "Sunset", "Sky", "Rock", "Jungle", "Dune", "Desert", "Glacier", "Forest", "Ice",
            "Mountain", "Sand", "Beach", "Rainbow", "Field", "Canyon", "Prairie", "Swamp", "Waterfall", "Storm", "Fog", "Lightning", "Aurora", "Moon", "Star",
            "Volcano", "Soil", "Lake", "River", "Reef", "Pier", "Bridge", "Tower", "Church", "Cathedral", "Castle", "Temple", "Mosque", "Palace", "Building",
            "Skyscraper", "Lighthouse", "Barn", "Dam", "Monument", "Ruins", "Skyline", "Plant", "Flora", "Flower", "Petal", "Branch", "Garden", "Ranch", "Farm", "Road"));

    private final FaceDetector faces = FaceDetection.getClient(new FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).setMinFaceSize(0.06f).build());
    private final ImageLabeler labeler = ImageLabeling.getClient(new ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build());
    private final TextRecognizer reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

    int classify(ContentResolver cr, Photo p) throws Exception {
        if (p.path.toLowerCase(Locale.ROOT).contains("screenshot")) return Photo.OTHER;
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, p.uri()), (d, info, s) -> {
            int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            if (m > 1024) d.setTargetSize(Math.max(32, info.getSize().getWidth() * 1024 / m), Math.max(32, info.getSize().getHeight() * 1024 / m));
        });
        if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        int w = b.getWidth(), h = b.getHeight();
        if (w < 32 || h < 32) return Photo.OTHER;
        float area = (float) w * h;
        InputImage im = InputImage.fromBitmap(b, 0);

        float face = 0;
        for (Face f : Tasks.await(faces.process(im))) face = Math.max(face, f.getBoundingBox().width() * (float) f.getBoundingBox().height() / area);
        float doc = 0, person = 0, view = 0;
        StringBuilder names = new StringBuilder();
        for (ImageLabel l : Tasks.await(labeler.process(im))) {
            float c = l.getConfidence();
            if (PAPER.contains(l.getText())) doc = Math.max(doc, c);
            if (PEOPLE.contains(l.getText())) person = Math.max(person, c);
            if (VIEWS.contains(l.getText())) view = Math.max(view, c);
            if (log) names.append(l.getText()).append(String.format(Locale.US, "=%.2f ", c));
        }
        int k = Math.max(1, Math.round(Math.max(w, h) / 640f));
        Bitmap s = k == 1 ? b : Bitmap.createScaledBitmap(b, w / k, h / k, true);
        int[] px = new int[s.getWidth() * s.getHeight()];
        s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
        float paper = Paper.score(px, s.getWidth(), s.getHeight());

        int chars = 0;
        if (face < 0.12f) for (Text.TextBlock t : Tasks.await(reader.process(im)).getTextBlocks())
            for (Text.Line l : t.getLines()) if (l.getText().trim().length() > 2) chars += l.getText().trim().length();
        int cat = decide(face, person, doc, view, paper, chars);
        if (log) Log.i("PhotoSort", String.format(Locale.US, "RESULT %s cat=%d face=%.3f paper=%.2f chars=%d %s", p.path, cat, face, paper, chars, names));
        return cat;
    }

    static int decide(float face, float person, float doc, float view, float paper, int chars) {
        if (face >= 0.12f) return Photo.PEOPLE;
        if (chars >= 120 || (doc >= 0.6f && chars >= 15) || (paper >= 0.3f && chars >= 15) || (paper >= 0.45f && (doc >= 0.5f || view < 0.6f))) return Photo.DOCS;
        if (face >= 0.003f || person >= 0.8f) return Photo.PEOPLE;
        if (view >= 0.6f) return Photo.VIEWS;
        return Photo.OTHER;
    }
    @Override public void close() { faces.close(); labeler.close(); reader.close(); }
}
