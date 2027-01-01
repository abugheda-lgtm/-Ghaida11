package com.ghaida.film;

import android.net.Uri;
import java.util.*;

/** The project: photos, sound and choices, and where each photo sits in time. */
final class Film {
    static final class Shot { Uri uri; long time; String name = ""; }
    static final class Sound { Uri uri; String name = ""; double seconds; }
    static final class Scene { int shot; boolean title; double start, dur, trans; int kind; }

    static final String[] TRANSITIONS = {"منوّعة ومبهرة", "هادئة وناعمة", "تلاشي بسيط"};
    static final String[] STYLES = {"طبيعي", "سينمائي", "حالم مع لمعات", "ألوان حيوية", "فيلم قديم", "أبيض وأسود"};
    private static final int[] ALL = {0, 5, 1, 3, 8, 2, 7, 9, 6, 11, 10, 4}, CALM = {0, 3, 11, 4, 8};

    List<Shot> shots = new ArrayList<>();
    List<Sound> sounds = new ArrayList<>();
    int transitions = 0, style = 1;
    double seconds = 5;
    boolean fit, motion = true, uhd = true;
    String title = "";

    double soundLength() { double s = 0; for (Sound x : sounds) s += x.seconds; return s; }
    double perPhoto() {
        if (!fit || sounds.isEmpty() || shots.isEmpty()) return seconds;
        return Math.max(2, Math.min(30, (soundLength() - (title.isEmpty() ? 0 : 5)) / shots.size()));
    }
    /** Each scene ends with the change into the next one. */
    List<Scene> scenes() {
        List<Scene> r = new ArrayList<>();
        double at = 0, d = perPhoto();
        int n = 0;
        for (int i = title.isEmpty() ? 0 : -1; i < shots.size(); i++) {
            Scene s = new Scene();
            s.title = i < 0;
            s.shot = Math.max(0, i);
            s.start = at;
            s.dur = i < 0 ? 5 : d;
            s.trans = Math.min(transitions == 0 ? 1.1 : 1.4, s.dur * 0.4);
            s.kind = transitions == 2 ? 0 : transitions == 1 ? CALM[n % CALM.length] : ALL[n % ALL.length];
            n++;
            at += s.dur;
            r.add(s);
        }
        return r;
    }
    double length() { return shots.isEmpty() ? 0 : shots.size() * perPhoto() + (title.isEmpty() ? 0 : 5); }
    /** Video bits per second: YouTube-grade, but the file stays under the 4 GB limit of TVs and USB sticks. */
    int bitrate() { return (int) Math.min(uhd ? 40e6 : 12e6, 3.5e9 * 8 / Math.max(1, length())); }
    Film copy() {
        Film f = new Film();
        f.shots = new ArrayList<>(shots); f.sounds = new ArrayList<>(sounds);
        f.transitions = transitions; f.style = style; f.seconds = seconds; f.fit = fit; f.motion = motion; f.uhd = uhd; f.title = title;
        return f;
    }
}
