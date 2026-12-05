package com.caf.fmradio;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

/** Mini player card for the home screen. */
public class FmWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            manager.updateAppWidget(id, build(context));
        }
    }

    static void refresh(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, FmWidgetProvider.class));
        if (ids == null || ids.length == 0) {
            return;
        }
        RemoteViews views = build(context);
        for (int id : ids) {
            mgr.updateAppWidget(id, views);
        }
    }

    private static RemoteViews build(Context context) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.fm2_widget);
        final boolean on = Fm2Util.sFmOn;
        final int freq = Fm2Util.sFreqKHz > 0 ? Fm2Util.sFreqKHz
                : FmSharedPreferences.DEFAULT_NO_FREQUENCY;
        final String name = Fm2Util.sName;

        v.setTextViewText(R.id.fm2_w_avatar, Fm2Util.initials(name, freq));
        v.setTextViewText(R.id.fm2_w_title,
                name.isEmpty() ? context.getString(R.string.fm2_title) : name);
        v.setTextViewText(R.id.fm2_w_sub, on
                ? context.getString(R.string.fm2_widget_line_on, Fm2Util.formatFreq(freq))
                : context.getString(R.string.fm2_widget_line_off));
        v.setImageViewResource(R.id.fm2_w_toggle,
                on ? R.drawable.fm2_ic_pause : R.drawable.fm2_ic_play);
        v.setViewVisibility(R.id.fm2_w_hint,
                Fm2Util.sFavCount == 0 ? View.VISIBLE : View.GONE);

        Intent open = new Intent(context, FMRadio.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(context, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(R.id.fm2_w_root, openPi);
        v.setOnClickPendingIntent(R.id.fm2_w_toggle, Fm2Util.togglePowerIntent(context));
        return v;
    }
}
