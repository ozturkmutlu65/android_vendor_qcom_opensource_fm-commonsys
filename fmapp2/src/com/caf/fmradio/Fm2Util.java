package com.caf.fmradio;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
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
