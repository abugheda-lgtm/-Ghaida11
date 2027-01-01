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
        PEOPLE = new HashSet<>(Arrays.asList("Selfie", "Baby", "Bride", "Groom", "Beard", "Moustache", "Smile", "Laugh", "Grandparent", "Bangs", "Crowd", "Team", "Crew", "Dude")),
        VIEWS = new HashSet<>(Arrays.asList("Himalayan", "Iceberg", "Cliff", "Sunset", "Sky", "Rock", "Jungle", "Dune", "Desert", "Glacier", "Forest", "Ice",
            "Mountain", "Sand", "Beach", "Rainbow", "Field", "Canyon", "Prairie", "Swamp", "Waterfall", "Storm", "Fog", "Lightning", "Aurora", "Moon", "Star",
            "Volcano", "Soil", "Lake", "River", "Reef", "Pier", "Bridge", "Tower", "Church", "Cathedral", "Castle", "Temple", "Mosque", "Palace", "Building",
            "Skyscraper", "Lighthouse", "Barn", "Dam", "Monument", "Ruins", "Skyline", "Plant", "Flora", "Flower", "Petal", "Branch", "Garden", "Ranch", "Farm", "Road")),
        // indoor things and meals often come with "Building" or "Flower" too
        NOT_VIEW = new HashSet<>(Arrays.asList("Food", "Cuisine", "Tableware", "Cup", "Fruit", "Vegetable", "Room", "Desk", "Chair", "Bedroom", "Kitchen", "Bus", "Car"));

    private final FaceDetector faces = FaceDetection.getClient(new FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).setMinFaceSize(0.05f).build());
    private final ImageLabeler labeler = ImageLabeling.getClient(new ImageLabelerOptions.Builder().setConfidenceThreshold(0.5f).build());
    private final TextRecognizer reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);

    private final Embedder who;
    Classifier(android.content.Context c) throws Exception { who = new Embedder(c); }

    int classify(ContentResolver cr, Photo p) throws Exception {
        try {
            float[] ll = new float[2];
            if (new android.media.ExifInterface(p.path).getLatLong(ll) && (ll[0] != 0 || ll[1] != 0)) { p.lat = ll[0]; p.lon = ll[1]; }
        } catch (java.io.IOException | RuntimeException ignored) { }
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(cr, p.uri()), (d, info, s) -> {
            int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            if (m > 1600) d.setTargetSize(Math.max(32, info.getSize().getWidth() * 1600 / m), Math.max(32, info.getSize().getHeight() * 1600 / m));
        });
        if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        Bitmap full = b;
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m > 1024) b = Bitmap.createScaledBitmap(b, Math.max(32, b.getWidth() * 1024 / m), Math.max(32, b.getHeight() * 1024 / m), true);
        int w = b.getWidth(), h = b.getHeight();
        if (w < 32 || h < 32) return Photo.OTHER;
        int[] all = new int[w * h];
        b.getPixels(all, 0, w, 0, 0, w, h);
        p.look = Quality.of(all, w, h);
        if (p.path.toLowerCase(Locale.ROOT).contains("screenshot")) return Photo.OTHER;
        float area = (float) w * h;
        InputImage im = InputImage.fromBitmap(b, 0);

        // both look at the picture at the same time
        com.google.android.gms.tasks.Task<List<Face>> seeFaces = faces.process(im);
        com.google.android.gms.tasks.Task<List<ImageLabel>> seeThings = labeler.process(im);
        float face = 0, widest = 0;
        List<Integer> widths = new ArrayList<>();
        List<Photo.Face> found = new ArrayList<>();
        for (Face f : Tasks.await(seeFaces)) {
            Rect r = f.getBoundingBox();
            widths.add(r.width());
            widest = Math.max(widest, r.width());
            face = Math.max(face, r.width() * (float) r.height() / area);
            byte[] e = who.embed(full, f, full.getWidth() / (float) w);
            if (e != null) found.add(new Photo.Face(e, r.exactCenterX() / w, r.exactCenterY() / h, r.width() / (float) w));
        }
        p.faces = found;
        float doc = 0, person = 0, view = 0, not = 0;
        StringBuilder names = new StringBuilder();
        for (ImageLabel l : Tasks.await(seeThings)) {
            float c = l.getConfidence();
            if (PAPER.contains(l.getText())) doc = Math.max(doc, c);
            if (PEOPLE.contains(l.getText())) person = Math.max(person, c);
            if (VIEWS.contains(l.getText())) view = Math.max(view, c);
            if (NOT_VIEW.contains(l.getText())) not = Math.max(not, c);
            if (log) names.append(l.getText()).append(String.format(Locale.US, "=%.2f ", c));
        }
        if (not >= 0.7f && not > view - 0.15f) view = 0;
        int k = Math.max(1, Math.round(Math.max(w, h) / 640f));
        Bitmap s = k == 1 ? b : Bitmap.createScaledBitmap(b, w / k, h / k, true);
        int[] px = new int[s.getWidth() * s.getHeight()];
        s.getPixels(px, 0, s.getWidth(), 0, 0, s.getWidth(), s.getHeight());
        float paper = Paper.score(px, s.getWidth(), s.getHeight());

        int chars = 0;
        // reading text is the slowest step, so only pictures that may be a page go through it
        if (face < 0.12f && (paper >= 0.08f || doc >= 0.5f)) for (Text.TextBlock t : Tasks.await(reader.process(im)).getTextBlocks())
            for (Text.Line l : t.getLines()) if (l.getText().trim().length() > 2) chars += l.getText().trim().length();
        int people = 0; // passers-by far behind the people in the photo are not counted
        for (int x : widths) if (x >= widest * 0.35f) people++;
        int cat = decide(face, person, doc, view, paper, chars);
        if (cat == Photo.PEOPLE && people >= 2) cat = people == 2 ? Photo.PAIR : Photo.GROUP;
        if (log) Log.i("PhotoSort", String.format(Locale.US, "RESULT %s sharp=%.3f mean=%d bright=%d cat=%d people=%d faces=%d place=%.2f,%.2f face=%.3f paper=%.2f chars=%d %s", p.path, p.look.sharp, p.look.mean, p.look.bright, cat, people, found.size(), p.lat, p.lon, face, paper, chars, names));
        if (log) for (Photo.Face f : found) Log.i("PhotoSort", "FACE " + p.path + " " + android.util.Base64.encodeToString(f.vec, android.util.Base64.NO_WRAP));
        return cat;
    }

    static int decide(float face, float person, float doc, float view, float paper, int chars) {
        if (face >= 0.12f) return Photo.PEOPLE;
        if (chars >= 120 || (doc >= 0.6f && (chars >= 15 || paper >= 0.25f)) || (paper >= 0.4f && chars >= 30 && view < 0.6f) || (paper >= 0.85f && view < 0.5f && face == 0)) return Photo.DOCS;
        if (face >= 0.003f || person >= 0.8f) return Photo.PEOPLE;
        if (view >= 0.6f) return Photo.VIEWS;
        return Photo.OTHER;
    }
    @Override public void close() { faces.close(); labeler.close(); reader.close(); who.close(); }
}
