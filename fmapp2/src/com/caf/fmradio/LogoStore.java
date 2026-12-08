package com.caf.fmradio;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Finds a station logo on the internet (radio-browser.info) from the RDS station name and
 * caches it on disk. Only the station name and the country code are sent.
 */
final class LogoStore {

    private static final String TAG = "FM2Logo";
    private static final String PREFS = "fm2_logo";
    private static final String KEY_ENABLED = "auto_logos";
    private static final java.util.Set<String> SKIP_LOGGED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private static final String MISS_PREFIX = "miss2_";   // v2: older "miss_" entries were written on network errors
    private static final long MISS_TTL_MS = 24L * 60 * 60 * 1000;
    private static final long NETWORK_BACKOFF_MS = 2L * 60 * 1000;
    private static final int LOGO_SIZE = 256;
    private static final int MAX_DOWNLOAD = 2 * 1024 * 1024;
    private static final String[] SERVERS = {
            "https://de1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info",
            "https://at1.api.radio-browser.info"
    };

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(24);
    private static final LruCache<String, Bitmap> FRAMED = new LruCache<String, Bitmap>(24);
    private static final Set<String> IN_FLIGHT = new HashSet<String>();
    private static volatile long sNetworkDownUntil = 0;

    private LogoStore() {
    }

    static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** "NR1 TURK" -> "nr1turk" */
    static String keyOf(String name) {
        if (name == null) {
            return "";
        }
        String k = name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        return k.length() > 40 ? k.substring(0, 40) : k;
    }

    /** Turkish letters reduced to plain ones, so "Slow Türk" matches "Slow Turk". */
    private static String fold(String key) {
        return key.replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i')
                .replace('ö', 'o').replace('ş', 's').replace('ü', 'u');
    }

    private static File fileFor(Context ctx, String key) {
        File dir = new File(ctx.getApplicationContext().getCacheDir(), "logos");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, key + ".png");
    }

    /** Cached logo, already framed as a rounded tile; null if there is none (yet). */
    static Bitmap getFramed(Context ctx, String name) {
        if (!isEnabled(ctx)) {
            return null;
        }
        final String key = keyOf(name);
        if (key.length() < 3) {
            return null;
        }
        Bitmap framed = FRAMED.get(key);
        if (framed != null) {
            return framed;
        }
        Bitmap raw = MEMORY.get(key);
        if (raw == null) {
            File f = fileFor(ctx, key);
            if (f.exists()) {
                raw = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (raw != null) {
                    MEMORY.put(key, raw);
                }
            }
        }
        if (raw == null) {
            return null;
        }
        framed = frame(raw, 192);
        FRAMED.put(key, framed);
        return framed;
    }

    /* ------------------------------------------------------------------ */

    private static final String FREQ_PREFIX = "fq2_";
    private static final long FREQ_TTL_MS = 14L * 24 * 60 * 60 * 1000;
    /** A name must stay on screen this long before it is worth a network lookup. */
    private static final long STABLE_MS = 3000;
    private static String sPendingKey = "";

    /**
     * Which name to draw the logo for on this frequency. RDS keeps changing the station name
     * (scrolling text, "FM 90.4", ...), so a logo found once is remembered per frequency and
     * kept while the live name has no logo of its own. The mapping expires after two weeks
     * without being confirmed, so a different station on the same frequency (travelling)
     * does not keep the old logo.
     */
    static String resolve(Context ctx, int freqKHz, String livePs, String favName) {
        final String forced = getLogoName(ctx, freqKHz);
        if (!forced.isEmpty()) {
            return forced;
        }
        final String live = livePs == null ? "" : livePs.trim();
        final String fav = favName == null ? "" : favName.trim();
        if (!live.isEmpty() && getFramed(ctx, live) != null) {
            prefs(ctx).edit().putString(FREQ_PREFIX + freqKHz,
                    System.currentTimeMillis() + "|" + live).apply();
            return live;
        }
        if (!fav.isEmpty() && getFramed(ctx, fav) != null) {
            return fav;
        }
        String saved = prefs(ctx).getString(FREQ_PREFIX + freqKHz, null);
        if (saved != null) {
            int bar = saved.indexOf('|');
            if (bar > 0) {
                try {
                    long when = Long.parseLong(saved.substring(0, bar));
                    String name = saved.substring(bar + 1);
                    if (System.currentTimeMillis() - when < FREQ_TTL_MS
                            && getFramed(ctx, name) != null) {
                        return name;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return live.isEmpty() ? fav : live;
    }

    private static final String LOGO_NAME_PREFIX = "lname_";

    /** Name the user chose for the logo search on this frequency; empty if none. */
    static String getLogoName(Context ctx, int freqKHz) {
        return prefs(ctx).getString(LOGO_NAME_PREFIX + freqKHz, "").trim();
    }

    /** Fixes the logo search name for a frequency (empty clears it) and retries the lookup. */
    static void setLogoName(Context ctx, int freqKHz, String name) {
        final String n = name == null ? "" : name.trim();
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (n.isEmpty()) {
            ed.remove(LOGO_NAME_PREFIX + freqKHz);
        } else {
            ed.putString(LOGO_NAME_PREFIX + freqKHz, n);
            ed.remove(MISS_PREFIX + keyOf(n));   // an earlier "not found" must not block this
        }
        ed.apply();
        sNetworkDownUntil = 0;
    }

    /**
     * Starts the lookup that belongs to what is on screen: the name the user fixed for this
     * frequency right away, otherwise the live and the saved names once they have settled.
     */
    static void requestFor(Context ctx, int freqKHz, String livePs, String favName,
            Runnable onReady) {
        final String forced = getLogoName(ctx, freqKHz);
        if (!forced.isEmpty()) {
            request(ctx, forced, onReady);
            return;
        }
        requestStable(ctx, livePs, onReady);
        requestStable(ctx, favName, onReady);
    }

    /**
     * Like request(), but only once the name has been stable for a few seconds, so scrolling
     * RDS text does not trigger a search (and a cached "no logo") for every fragment.
     */
    static void requestStable(final Context ctx, final String name, final Runnable onReady) {
        if (name == null) {
            return;
        }
        final String key = keyOf(name);
        if (key.length() < 3 || key.equals(sPendingKey) || getFramed(ctx, name) != null) {
            return;
        }
        sPendingKey = key;
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (key.equals(sPendingKey)) {
                    sPendingKey = "";   // lets a later refresh retry if this one was skipped
                    request(ctx, name, onReady);
                }
            }
        }, STABLE_MS);
    }

    /**
     * Looks the logo up in the background if it is not cached. onReady runs on the main thread
     * when a new logo was stored.
     */
    static void request(Context ctx, String name, final Runnable onReady) {
        final Context app = ctx.getApplicationContext();
        if (!isEnabled(app) || name == null) {
            Log.i(TAG, "request skipped: enabled=" + isEnabled(app) + " name=" + name);
            return;
        }
        final String trimmed = name.trim();
        final String key = keyOf(trimmed);
        if (key.length() < 3 || trimmed.length() > 24) {
            Log.i(TAG, "request skipped: name too short/long '" + trimmed + "'");
            return;
        }
        if (fileFor(app, key).exists()) {
            return;
        }
        final long now = System.currentTimeMillis();
        long miss = prefs(app).getLong(MISS_PREFIX + key, 0);
        if (miss != 0 && now - miss < MISS_TTL_MS) {
            if (SKIP_LOGGED.add(key)) {
                Log.i(TAG, "request skipped: recent miss for '" + trimmed + "'");
            }
            return;
        }
        if (now < sNetworkDownUntil) {
            if (SKIP_LOGGED.add("net:" + key)) {
                Log.i(TAG, "request skipped: network backoff for '" + trimmed + "'");
            }
            return;
        }
        Log.i(TAG, "looking up logo for '" + trimmed + "'");
        synchronized (IN_FLIGHT) {
            if (!IN_FLIGHT.add(key)) {
                return;
            }
        }
        EXEC.execute(new Runnable() {
            @Override
            public void run() {
                boolean found = false;
                try {
                    found = lookup(app, trimmed, key);
                    prefs(app).edit().remove(MISS_PREFIX + key).apply();
                    if (!found) {
                        prefs(app).edit().putLong(MISS_PREFIX + key,
                                System.currentTimeMillis()).apply();
                    }
                } catch (IOException e) {
                    Log.w(TAG, "logo lookup failed (network): " + e);
                    sNetworkDownUntil = System.currentTimeMillis() + NETWORK_BACKOFF_MS;
                    SKIP_LOGGED.remove("net:" + key);
                } catch (SecurityException e) {
                    // EACCES from getaddrinfo: the app has no network access right now
                    // (background restriction etc.). Not a "no logo" result, retry later.
                    Log.w(TAG, "logo lookup blocked (no network access): " + e);
                    sNetworkDownUntil = System.currentTimeMillis() + NETWORK_BACKOFF_MS;
                    SKIP_LOGGED.remove("net:" + key);
                } catch (Exception e) {
                    Log.w(TAG, "logo lookup error", e);
                    prefs(app).edit().putLong(MISS_PREFIX + key,
                            System.currentTimeMillis()).apply();
                } finally {
                    synchronized (IN_FLIGHT) {
                        IN_FLIGHT.remove(key);
                    }
                }
                if (found && onReady != null) {
                    MAIN.post(onReady);
                }
                try {
                    Thread.sleep(1200);   // be gentle with the public API
                } catch (InterruptedException ignored) {
                }
            }
        });
    }

    /* ------------------------------------------------------------------ */

    private static boolean lookup(Context ctx, String name, String key) throws Exception {
        String country = Locale.getDefault().getCountry();
        // The search is a plain substring match on the station name, so also try the name
        // without Turkish accents and without spaces ("SlowTürk", "Slow Turk").
        java.util.LinkedHashSet<String> queries = new java.util.LinkedHashSet<String>();
        queries.add(name);
        String plain = fold(name.toLowerCase(Locale.ROOT));
        queries.add(plain);
        queries.add(plain.replace(" ", ""));
        String best = null;
        for (String q : queries) {
            best = findFavicon(q, key, country);
            if (best == null && !country.isEmpty()) {
                best = findFavicon(q, key, "");   // not found locally, try worldwide
            }
            if (best != null) {
                break;
            }
        }
        if (best == null) {
            Log.i(TAG, "no matching station with a logo for '" + name + "'");
            return false;
        }
        Log.i(TAG, "best favicon for '" + name + "': " + best);

        Bitmap bmp = downloadBitmap(best);
        if (bmp == null) {
            Log.i(TAG, "favicon could not be decoded: " + best);
            return false;
        }
        Bitmap square = Bitmap.createScaledBitmap(bmp, LOGO_SIZE, LOGO_SIZE, true);
        if (square != bmp) {
            bmp.recycle();
        }
        File out = fileFor(ctx, key);
        FileOutputStream fos = new FileOutputStream(out);
        try {
            square.compress(Bitmap.CompressFormat.PNG, 100, fos);
        } finally {
            fos.close();
        }
        MEMORY.put(key, square);
        FRAMED.remove(key);
        return true;
    }

    private static String findFavicon(String name, String rawKey, String country)
            throws Exception {
        final String key = fold(rawKey);
        String query = "/json/stations/search?name=" + URLEncoder.encode(name, "UTF-8")
                + (country.isEmpty() ? "" : "&countrycode=" + country)
                + "&hidebroken=true&order=votes&reverse=true&limit=15";

        String json = null;
        IOException last = null;
        for (String server : SERVERS) {
            try {
                json = httpGetString(server + query);
                break;
            } catch (IOException e) {
                last = e;
                Log.w(TAG, "server " + server + " failed: " + e);
            }
        }
        if (json == null) {
            throw last != null ? last : new IOException("no server");
        }

        JSONArray arr = new JSONArray(json);
        Log.i(TAG, "search '" + name + "' country='" + country + "' -> " + arr.length() + " results");
        String best = null;
        int bestScore = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            String favicon = o.optString("favicon", "").trim();
            if (favicon.isEmpty()) {
                continue;
            }
            String candidate = fold(keyOf(o.optString("name", "")));
            int score = 0;
            if (candidate.equals(key)) {
                score = 3;
            } else if (candidate.startsWith(key)) {
                score = 2;
            } else if (candidate.contains(key)) {
                score = 1;
            }
            if (score > bestScore) {
                bestScore = score;
                best = favicon;
                if (score == 3) {
                    break;
                }
            }
        }
        return best;
    }

    private static HttpURLConnection open(String url) throws IOException {
        String current = url;
        for (int hop = 0; hop < 4; hop++) {
            if (current.startsWith("http://")) {
                current = "https://" + current.substring(7);   // cleartext is blocked
            }
            HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "FM2-Radio/1.0 (LineageOS)");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) {
                    throw new IOException("redirect without location");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            return c;
        }
        throw new IOException("too many redirects");
    }

    private static byte[] readLimited(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > limit) {
                throw new IOException("too large");
            }
        }
        return bos.toByteArray();
    }

    private static String httpGetString(String url) throws IOException {
        HttpURLConnection c = open(url);
        try {
            return new String(readLimited(c.getInputStream(), MAX_DOWNLOAD), "UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static Bitmap downloadBitmap(String url) {
        try {
            HttpURLConnection c = open(url);
            try {
                byte[] data = readLimited(c.getInputStream(), MAX_DOWNLOAD);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return null;   // not a decodable image (svg, ico ...)
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                int sample = 1;
                while (bounds.outWidth / (sample * 2) >= LOGO_SIZE
                        && bounds.outHeight / (sample * 2) >= LOGO_SIZE) {
                    sample *= 2;
                }
                opts.inSampleSize = sample;
                Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                if (raw == null) {
                    return null;
                }
                /* Fit into a square canvas without distorting the logo. */
                Bitmap square = Bitmap.createBitmap(LOGO_SIZE, LOGO_SIZE, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(square);
                float scale = Math.min((float) LOGO_SIZE / raw.getWidth(),
                        (float) LOGO_SIZE / raw.getHeight());
                float w = raw.getWidth() * scale;
                float h = raw.getHeight() * scale;
                RectF dst = new RectF((LOGO_SIZE - w) / 2f, (LOGO_SIZE - h) / 2f,
                        (LOGO_SIZE + w) / 2f, (LOGO_SIZE + h) / 2f);
                canvas.drawBitmap(raw, null, dst, new Paint(Paint.FILTER_BITMAP_FLAG));
                raw.recycle();
                return square;
            } finally {
                c.disconnect();
            }
        } catch (IOException e) {
            Log.w(TAG, "logo download failed: " + e);
            return null;
        }
    }

    /** Rounded light tile with the logo inside, so dark or transparent logos stay readable. */
    static Bitmap frame(Bitmap logo, int size) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setColor(0xFFF2F2F7);
        c.drawRoundRect(new RectF(0, 0, size, size), size * 0.28f, size * 0.28f, p);
        float pad = size * 0.14f;
        c.drawBitmap(logo, null, new RectF(pad, pad, size - pad, size - pad), p);
        return out;
    }
}
