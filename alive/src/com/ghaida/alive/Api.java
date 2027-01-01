package com.ghaida.alive;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** Talks to Google's Gemini API. The key goes to Google's own address only, never to a redirect target elsewhere. */
final class Api {
    static final String MODEL = "gemini-omni-1.2-flash";
    /** Changed only by debug builds, for the emulator test. */
    static String base = "https://generativelanguage.googleapis.com";

    /** An error whose text can be shown to the user as it is. */
    static final class Refused extends IOException { Refused(String m) { super(m); } }

    /** Free of charge: only asks whether this key can see the model. */
    static void check(String key) throws IOException { get(base + "/v1beta/models/" + MODEL, key); }

    static JSONObject post(String path, String key, JSONObject body) throws IOException {
        byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = open(new URL(base + path), key);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setReadTimeout(12 * 60 * 1000);
            // A fixed length also stops the system from silently sending (and charging) the request twice.
            c.setFixedLengthStreamingMode(b.length);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            return json(c);
        } finally { c.disconnect(); }
    }
    static JSONObject get(String url, String key) throws IOException {
        HttpURLConnection c = open(new URL(url), key);
        try { return json(c); } finally { c.disconnect(); }
    }
    static void download(String url, String key, OutputStream to) throws IOException {
        URL u = new URL(url);
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = open(u, key);
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) { u = new URL(u, c.getHeaderField("Location")); continue; }
                if (code != 200) json(c);
                try (InputStream in = c.getInputStream()) { copy(in, to); }
                return;
            } finally { c.disconnect(); }
        }
        throw new IOException("too many redirects");
    }
    private static HttpURLConnection open(URL u, String key) throws IOException {
        URL home = new URL(base);
        if (!u.getProtocol().equals(home.getProtocol())) throw new IOException("bad address");
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(30000);
        c.setReadTimeout(60000);
        c.setRequestProperty("Connection", "close");
        if (u.getHost().equals(home.getHost()) && u.getPort() == home.getPort()) c.setRequestProperty("x-goog-api-key", key);
        return c;
    }
    private static JSONObject json(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) try (InputStream x = in) { copy(x, b); }
        String s = b.toString("UTF-8");
        if (code >= 400) throw new Refused(explain(code, s));
        try { return new JSONObject(s); } catch (JSONException e) { throw new IOException("bad answer"); }
    }
    private static String explain(int code, String body) {
        String m = body;
        try {
            Object e = new JSONTokener(body).nextValue();
            if (e instanceof JSONArray) e = ((JSONArray) e).get(0);
            m = ((JSONObject) e).getJSONObject("error").optString("message", body);
        } catch (JSONException | ClassCastException ignored) { }
        if (m.length() > 300) m = m.substring(0, 300);
        String l = body.toLowerCase(), t;
        if (code == 401 || l.contains("api_key_invalid") || l.contains("api key not valid")) t = "المفتاح غير صحيح. انسخه من جديد من صفحة قوقل.";
        else if (l.contains("billing") || l.contains("free tier") || l.contains("free_tier") || l.contains("prepay")) t = "لازم تفعّل الدفع في حساب قوقل للمفتاح، لأن تحريك الصور خدمة مدفوعة.";
        else if (code == 429) t = "وصلت الحد المسموح من قوقل. انتظر شوي أو جرّب بكرة، وتأكد أن الدفع مفعّل.";
        else if (code == 403) t = "المفتاح ما له صلاحية على هذه الخدمة.";
        else if (l.contains("safety") || l.contains("policy") || l.contains("policies") || l.contains("prohibited") || l.contains("blocked")) t = "قوقل رفضت هذه الصورة أو الحركة حسب سياسة الأمان. جرّب حركة أو صورة ثانية.";
        else if (code >= 500) t = "خدمة قوقل مشغولة الآن. جرّب بعد قليل.";
        else t = "قوقل ما قبلت الطلب.";
        return t + "\n\n(" + code + ") " + m;
    }
    private static void copy(InputStream in, OutputStream to) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) to.write(b, 0, n);
    }
}
