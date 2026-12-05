/*
 * Copyright (C) 2012-2013, The Linux Foundation. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *     * Redistributions of source code must retain the above copyright
 *       notice, this list of conditions and the following disclaimer.
 *     * Redistributions in binary form must reproduce the above
 *       copyright notice, this list of conditions and the following
 *       disclaimer in the documentation and/or other materials provided
 *       with the distribution.
 *     * Neither the name of The Linux Foundation nor the names of its
 *       contributors may be used to endorse or promote products derived
 *       from this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED "AS IS" AND ANY EXPRESS OR IMPLIED
 * WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF
 * MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NON-INFRINGEMENT
 * ARE DISCLAIMED.  IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS
 * BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR
 * BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
 * WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE
 * OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN
 * IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.caf.fmradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Stations found by the last scan. Tap one to tune, star it to keep it as a favourite. */
public class StationListActivity extends Activity {

    private static final String LOGTAG = "StationList";

    private static class Station {
        int prefIndex;      // index used in the scan preferences (1-based)
        int frequency;      // kHz
        String name;
    }

    private final List<Station> mStations = new ArrayList<Station>();
    private ListView mList;
    private TextView mEmpty;
    private StationAdapter mAdapter;
    private FmSharedPreferences mPrefs;
    private IFMRadioService mService;
    private boolean mBound = false;

    private final ServiceConnection mConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) {
            mService = IFMRadioService.Stub.asInterface(binder);
            if (mService == null) {
                Log.e(LOGTAG, "IFMRadioService onServiceConnected failed");
            }
        }

        public void onServiceDisconnected(ComponentName name) {
            mService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.station_list);
        mPrefs = new FmSharedPreferences(this);
        findViewById(R.id.fm2_sl_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        mList = (ListView) findViewById(R.id.station_list);
        mEmpty = (TextView) findViewById(R.id.fm2_sl_empty);
        mAdapter = new StationAdapter();
        mList.setAdapter(mAdapter);
        mBound = bindService(new Intent(this, FMRadioService.class), mConnection, 0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onDestroy() {
        if (mBound) {
            unbindService(mConnection);
            mBound = false;
        }
        mService = null;
        super.onDestroy();
    }

    /* ------------------------------------------------------------------ */
    /* Data                                                               */
    /* ------------------------------------------------------------------ */

    private void load() {
        mStations.clear();
        SharedPreferences sp = getSharedPreferences(FMRadio.SCAN_STATION_PREFS_NAME, 0);
        int count = sp.getInt(FMRadio.NUM_OF_STATIONS, 0);
        for (int i = 1; i <= count; i++) {
            String name = sp.getString(FMRadio.STATION_NAME + i, "");
            int frequency = sp.getInt(FMRadio.STATION_FREQUENCY + i, 0);
            if (!"".equals(name) && frequency != 0) {
                Station s = new Station();
                s.prefIndex = i;
                s.frequency = frequency;
                s.name = name;
                mStations.add(s);
            }
        }
        mAdapter.notifyDataSetChanged();
        mEmpty.setVisibility(mStations.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Scanned stations are named "1", "2", ... until the user renames them. */
    private static boolean isDefaultName(Station s) {
        return TextUtils.isDigitsOnly(s.name);
    }

    private boolean nameExists(String name) {
        for (Station s : mStations) {
            if (name.equals(s.name)) {
                return true;
            }
        }
        return false;
    }

    private void saveName(Station s, String name) {
        SharedPreferences.Editor editor =
                getSharedPreferences(FMRadio.SCAN_STATION_PREFS_NAME, 0).edit();
        editor.putString(FMRadio.STATION_NAME + s.prefIndex, name);
        editor.commit();
        load();
    }

    private void deleteStation(Station s) {
        SharedPreferences.Editor editor =
                getSharedPreferences(FMRadio.SCAN_STATION_PREFS_NAME, 0).edit();
        editor.remove(FMRadio.STATION_NAME + s.prefIndex);
        editor.remove(FMRadio.STATION_FREQUENCY + s.prefIndex);
        editor.commit();
        load();
    }

    private void tune(Station s) {
        FmSharedPreferences.setTunedFrequency(s.frequency);
        if (mService != null) {
            try {
                mService.tune(s.frequency);
            } catch (RemoteException e) {
                Log.e(LOGTAG, "tune failed", e);
            }
        } else {
            Log.d(LOGTAG, "mService is null");
        }
        finish();
    }

    private PresetStation favouriteOf(Station s) {
        return FmSharedPreferences.getStationFromFrequency(s.frequency);
    }

    private void toggleFavourite(Station s) {
        PresetStation existing = favouriteOf(s);
        if (existing != null) {
            FmSharedPreferences.removeStation(FmSharedPreferences.getCurrentListIndex(), existing);
            Toast.makeText(this, R.string.fm2_fav_removed, Toast.LENGTH_SHORT).show();
        } else {
            FmSharedPreferences.addStation(isDefaultName(s) ? "" : s.name, s.frequency,
                    FmSharedPreferences.getCurrentListIndex());
            Toast.makeText(this, R.string.fm2_fav_added, Toast.LENGTH_SHORT).show();
        }
        mPrefs.Save();
        mAdapter.notifyDataSetChanged();
    }

    /* ------------------------------------------------------------------ */
    /* Dialogs                                                            */
    /* ------------------------------------------------------------------ */

    private void showRename(final Station s) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(s.name);
        input.selectAll();
        final AlertDialog dialog = new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(getString(R.string.station_name, s.name))
                .setView(input)
                .setNegativeButton(R.string.fm2_cancel, null)
                .setPositiveButton(R.string.fm2_ok, null)
                .create();
        dialog.show();
        /* Keep the dialog open when the name is rejected. */
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String rename = input.getText().toString();
                if (TextUtils.isEmpty(rename) || TextUtils.isEmpty(rename.trim())) {
                    Toast.makeText(StationListActivity.this, R.string.station_name_empty,
                            Toast.LENGTH_SHORT).show();
                } else if (!rename.equals(s.name) && nameExists(rename)) {
                    Toast.makeText(StationListActivity.this,
                            getString(R.string.station_name_exist, rename),
                            Toast.LENGTH_SHORT).show();
                } else {
                    saveName(s, rename);
                    dialog.dismiss();
                }
            }
        });
    }

    private void showDelete(final Station s) {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(getString(R.string.station_list_delete_station, s.name))
                .setMessage(getString(R.string.station_list_delete_station_prompt, s.name))
                .setNegativeButton(R.string.fm2_cancel, null)
                .setPositiveButton(R.string.fm2_rec_delete, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        deleteStation(s);
                    }
                })
                .show();
    }

    private void showMenu(View anchor, final Station s) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, R.string.preset_rename);
        pm.getMenu().add(0, 2, 1, R.string.preset_delete);
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            public boolean onMenuItemClick(MenuItem item) {
                if (item.getItemId() == 1) {
                    showRename(s);
                } else {
                    showDelete(s);
                }
                return true;
            }
        });
        pm.show();
    }

    /* ------------------------------------------------------------------ */
    /* Adapter                                                            */
    /* ------------------------------------------------------------------ */

    private class StationAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mStations.size();
        }

        @Override
        public Object getItem(int position) {
            return mStations.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(StationListActivity.this)
                        .inflate(R.layout.station_list_item, parent, false);
            }
            final Station s = mStations.get(position);
            final boolean tuned = s.frequency == FmSharedPreferences.getTunedFrequency();

            TextView avatar = (TextView) v.findViewById(R.id.fm2_sl_avatar);
            avatar.setText(isDefaultName(s) ? String.valueOf(s.frequency / 1000)
                    : Fm2Util.initials(s.name, s.frequency));
            avatar.setBackgroundResource(tuned
                    ? R.drawable.fm2_bg_avatar_selected : R.drawable.fm2_bg_avatar);

            ((TextView) v.findViewById(R.id.freq)).setText(
                    Fm2Util.formatFreq(s.frequency) + " " + getString(R.string.fm2_mhz));
            ((TextView) v.findViewById(R.id.name)).setText(isDefaultName(s)
                    ? getString(R.string.fm2_station_n, parseIndex(s))
                    : s.name);

            ImageButton fav = (ImageButton) v.findViewById(R.id.fm2_sl_fav);
            fav.setImageResource(favouriteOf(s) != null
                    ? R.drawable.fm2_ic_star : R.drawable.fm2_ic_star_border);
            fav.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    toggleFavourite(s);
                }
            });
            final View more = v.findViewById(R.id.fm2_sl_more);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    showMenu(more, s);
                }
            });
            v.findViewById(R.id.item).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    tune(s);
                }
            });
            return v;
        }

        private int parseIndex(Station s) {
            try {
                return Integer.parseInt(s.name);
            } catch (NumberFormatException e) {
                return s.prefIndex;
            }
        }
    }
}
