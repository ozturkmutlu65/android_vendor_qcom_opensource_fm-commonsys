package com.caf.fmradio;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick settings tile: "FM Radio / station name", tap to switch the radio on or off. */
public class FmTileService extends TileService {

    private static volatile FmTileService sListening;
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    static void refresh(Context context) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                FmTileService t = sListening;
                if (t != null) {
                    t.update();
                }
            }
        });
        TileService.requestListeningState(context,
                new ComponentName(context, FmTileService.class));
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        sListening = this;
        update();
    }

    @Override
    public void onStopListening() {
        if (sListening == this) {
            sListening = null;
        }
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        /* Show the expected state right away; the service publishes the real one afterwards. */
        Fm2Util.sFmOn = !Fm2Util.sFmOn;
        update();
        try {
            startService(new android.content.Intent(this, FMRadioService.class)
                    .setAction(FMRadioService.ACTION_TOGGLE_POWER));
        } catch (RuntimeException e) {
            android.util.Log.w("FmTileService", "toggle failed", e);
        }
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) {
            return;
        }
        final boolean on = Fm2Util.sFmOn;
        t.setLabel(getString(R.string.fm2_tile_label));
        t.setIcon(Icon.createWithResource(this, R.drawable.fm2_ic_radio));
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (on) {
            String sub = Fm2Util.sName.isEmpty()
                    ? Fm2Util.formatFreq(Fm2Util.sFreqKHz) + " " + getString(R.string.fm2_mhz)
                    : Fm2Util.sName;
            t.setSubtitle(sub);
        } else {
            t.setSubtitle(getString(R.string.fm2_widget_line_off));
        }
        t.updateTile();
    }
}
