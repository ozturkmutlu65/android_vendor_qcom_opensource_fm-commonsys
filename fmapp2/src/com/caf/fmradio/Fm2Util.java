package com.caf.fmradio;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.widget.TextView;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.Log;

import java.util.Locale;

/**
 * Small shared helpers for the redesigned UI: the radio state mirrored for the home screen
 * widget and the quick settings tile, plus text formatting.
 */
final class Fm2Util {

    private static final String TAG = "Fm2Util";

    /** Latest state published by FMRadioService (same process as the widget and the tile). */
    static volatile boolean sFmOn = false;
    static volatile int sFreqKHz = FmSharedPreferences.DEFAULT_NO_FREQUENCY;
    static volatile String sName = "";
    /** Number of saved favourites, or -1 while unknown. */
    static volatile int sFavCount = -1;

    private Fm2Util() {
    }

    static void publish(Context ctx, boolean on, int freqKHz, String name) {
        sFmOn = on;
        sFreqKHz = freqKHz;
        sName = name == null ? "" : name.trim();
        notifySurfaces(ctx);
    }

    static void publishPs(Context ctx, String name) {
        sName = name == null ? "" : name.trim();
        if (sFmOn) {
            notifySurfaces(ctx);
        }
    }

    static void publishFavCount(Context ctx, int count) {
        if (sFavCount == count) {
            return;
        }
        sFavCount = count;
        notifySurfaces(ctx);
    }

    private static void notifySurfaces(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            FmWidgetProvider.refresh(ctx);
        } catch (RuntimeException e) {
            Log.w(TAG, "widget refresh failed", e);
        }
        try {
            FmTileService.refresh(ctx);
        } catch (RuntimeException e) {
            Log.w(TAG, "tile refresh failed", e);
        }
    }

    /** PendingIntent that asks FMRadioService to switch the radio on or off. */
    static PendingIntent togglePowerIntent(Context ctx) {
        Intent i = new Intent(ctx, FMRadioService.class);
        i.setAction(FMRadioService.ACTION_TOGGLE_POWER);
        return PendingIntent.getService(ctx, 2, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** PendingIntent that asks FMRadioService to seek to the previous / next station. */
    static PendingIntent seekIntent(Context ctx, boolean up) {
        Intent i = new Intent(ctx, FMRadioService.class);
        i.setAction(up ? FMRadioService.ACTION_NOTIF_SEEK_UP
                : FMRadioService.ACTION_NOTIF_SEEK_DOWN);
        return PendingIntent.getService(ctx, up ? 4 : 3, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Rounded-square avatar with the station initials, used as notification artwork. */
    static Bitmap avatarBitmap(Context ctx, String name, int freqKHz) {
        final int size = 256;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(ctx.getColor(R.color.fm2_tertiary_container));
        c.drawRoundRect(new RectF(0, 0, size, size), size * 0.28f, size * 0.28f, p);
        p.setColor(ctx.getColor(R.color.fm2_on_tertiary_container));
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(size * 0.42f);
        float y = size / 2f - (p.descent() + p.ascent()) / 2f;
        c.drawText(initials(name, freqKHz), size / 2f, y, p);
        return bmp;
    }

    /** Shows the station logo in an avatar view, or the initials when there is no logo. */
    static void bindAvatar(Context ctx, TextView v, String name, int freqKHz, int fallbackBg) {
        Bitmap logo = LogoStore.getFramed(ctx, name);
        if (logo != null) {
            v.setText("");
            v.setBackground(new BitmapDrawable(ctx.getResources(), logo));
        } else {
            v.setText(initials(name, freqKHz));
            v.setBackgroundResource(fallbackBg);
        }
    }

    /** Notification artwork: the logo when we have one, otherwise the initials tile. */
    static Bitmap artwork(Context ctx, String name, int freqKHz) {
        Bitmap logo = LogoStore.getFramed(ctx, name);
        return logo != null ? logo : avatarBitmap(ctx, name, freqKHz);
    }

    /** Launcher shortcut / deep link that tunes to a frequency. */
    static final String ACTION_TUNE = "com.caf.fmradio.action.TUNE";
    static final String EXTRA_TUNE_KHZ = "fm2_tune_khz";

    /** Long-press shortcuts on the app icon for the first favourite stations. */
    static void publishShortcuts(Context ctx, java.util.List<PresetStation> favs) {
        try {
            android.content.pm.ShortcutManager sm =
                    ctx.getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null) {
                return;
            }
            int max = Math.min(sm.getMaxShortcutCountPerActivity(), 4);
            java.util.List<android.content.pm.ShortcutInfo> list =
                    new java.util.ArrayList<android.content.pm.ShortcutInfo>();
            for (int i = 0; i < favs.size() && list.size() < max; i++) {
                PresetStation s = favs.get(i);
                int freq = s.getFrequency();
                String name = s.getName() == null ? "" : s.getName().trim();
                String mhz = formatFreq(freq) + " MHz";
                String label = name.isEmpty() ? mhz : name;
                Intent it = new Intent(ctx, FMRadio.class)
                        .setAction(ACTION_TUNE)
                        .putExtra(EXTRA_TUNE_KHZ, freq);
                list.add(new android.content.pm.ShortcutInfo.Builder(ctx, "fav_" + freq)
                        .setShortLabel(label)
                        .setLongLabel(name.isEmpty() ? mhz : name + " · " + mhz)
                        .setIcon(android.graphics.drawable.Icon.createWithBitmap(
                                artwork(ctx, LogoStore.resolve(ctx, freq, "", name), freq)))
                        .setIntent(it)
                        .setRank(i)
                        .build());
            }
            sm.setDynamicShortcuts(list);
        } catch (RuntimeException e) {
            Log.w("Fm2Util", "publishShortcuts failed: " + e);
        }
    }

    /** 98100 -> "98.1", 98050 -> "98.05". */
    static String formatFreq(int kHz) {
        if (kHz % 100 == 0) {
            return String.format(Locale.US, "%.1f", kHz / 1000.0);
        }
        return String.format(Locale.US, "%.2f", kHz / 1000.0);
    }

    /** Two letter avatar text: "Talk 24" -> "T2", "Jazz" -> "JA", no name -> "98". */
    static String initials(String name, int freqKHz) {
        if (name != null) {
            String n = name.trim();
            if (!n.isEmpty()) {
                String[] parts = n.split("\\s+");
                String out;
                if (parts.length >= 2) {
                    out = parts[0].substring(0, 1) + parts[1].substring(0, 1);
                } else {
                    out = parts[0].length() >= 2 ? parts[0].substring(0, 2) : parts[0];
                }
                return out.toUpperCase(Locale.getDefault());
            }
        }
        return freqKHz > 0 ? String.valueOf(freqKHz / 1000) : "FM";
    }
}
