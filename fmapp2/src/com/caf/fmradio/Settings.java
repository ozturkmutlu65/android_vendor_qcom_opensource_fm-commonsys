/*
 * Copyright (c) 2009-2014, The Linux Foundation. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *        * Redistributions of source code must retain the above copyright
 *            notice, this list of conditions and the following disclaimer.
 *        * Redistributions in binary form must reproduce the above copyright
 *            notice, this list of conditions and the following disclaimer in the
 *            documentation and/or other materials provided with the distribution.
 *        * Neither the name of The Linux Foundation nor
 *            the names of its contributors may be used to endorse or promote
 *            products derived from this software without specific prior written
 *            permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
 * NON-INFRINGEMENT ARE DISCLAIMED.    IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;
 * OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
 * WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR
 * OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF
 * ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package com.caf.fmradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Settings screen of the redesigned FM app: sections of rounded cards instead of a
 * PreferenceActivity. The public constants and the FM_*_CHANGED broadcasts are unchanged,
 * FMRadio listens to them.
 */
public class Settings extends Activity {
    public static final String RX_MODE = "rx_mode";
    public static final String REGIONAL_BAND_KEY = "regional_band";
    public static final String AUDIO_OUTPUT_KEY = "audio_output_mode";
    public static final String RECORD_DURATION_KEY = "record_duration";
    public static final String AUTO_AF = "af_checkbox_preference";
    public static final String RESTORE_FACTORY_DEFAULT = "revert_to_fac";
    public static final int RESTORE_FACTORY_DEFAULT_INT = 1;
    public static final String USER_DEFINED_BAND_MIN_KEY = "user_defined_band_min";
    public static final String USER_DEFINED_BAND_MAX_KEY = "user_defined_band_max";
    public static final String CHAN_SPACING_KEY = "chanl_spacing";
    public static final String RESTORE_FACTORY_DEFAULT_ACTION = "com.caf.fmradio.settings.revert_to_defaults";
    public static final String ACTION_FM_SETTING = "com.caf.fmradio.settings.changed";
    public static final int FM_BAND_CHANGED = 1;
    public static final int FM_CHAN_SPACING_CHANGED = 2;
    public static final int FM_AF_OPTION_CHANGED = 3;
    public static final int FM_AUDIO_MODE_CHANGED = 4;
    private static final String LOGTAG = FMRadio.LOGTAG;

    private static final int[] SPACING_KHZ = { 50, 100, 200 };

    private static class Row {
        View root;
        TextView title;
        TextView value;
        Switch toggle;
        View divider;
    }

    private FmSharedPreferences mPrefs;
    private boolean mRxMode = false;

    private String[] mBandSummaries;
    private String[] mSpacingItems;
    private String[] mAudioItems;
    private String[] mRecordItems;

    private Row mBandRow;
    private Row mSpacingRow;
    private Row mMinRow;
    private Row mMaxRow;
    private Row mAudioRow;
    private Row mAfRow;
    private Row mRecordRow;
    private Row mRestoreRow;
    private Row mLogosRow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent != null) {
            mRxMode = intent.getBooleanExtra(RX_MODE, false);
        }
        mPrefs = new FmSharedPreferences(this);
        mBandSummaries = getResources().getStringArray(R.array.regional_band_summary);
        mSpacingItems = getResources().getStringArray(R.array.channel_spacing_entries);
        mAudioItems = getResources().getStringArray(
                getResources().getBoolean(R.bool.def_only_stereo_enabled)
                        ? R.array.ster_entries : R.array.ster_mon_entries);
        mRecordItems = getResources().getStringArray(R.array.record_durations_entries);

        setContentView(R.layout.fm2_activity_settings);
        findViewById(R.id.fm2_set_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        buildRows();
        refresh();
    }

    /* ------------------------------------------------------------------ */
    /* Building the screen                                                */
    /* ------------------------------------------------------------------ */

    private void buildRows() {
        LinearLayout content = (LinearLayout) findViewById(R.id.fm2_set_content);
        LayoutInflater inflater = LayoutInflater.from(this);

        LinearLayout card = addSection(content, inflater, R.string.fm2_set_section_band);
        mBandRow = addRow(card, inflater, R.string.regional_band);
        mSpacingRow = addRow(card, inflater, R.string.chanl_spacing);
        mMinRow = addRow(card, inflater, R.string.usr_def_band_min);
        mMaxRow = addRow(card, inflater, R.string.usr_def_band_max);
        finishCard(card);

        if (mRxMode) {
            card = addSection(content, inflater, R.string.fm2_set_section_audio);
            mAudioRow = addRow(card, inflater, R.string.aud_output_mode);
            mAfRow = addRow(card, inflater, R.string.auto_select_af);
            mAfRow.toggle.setVisibility(View.VISIBLE);
            if (FMRadio.RECORDING_ENABLE) {
                mRecordRow = addRow(card, inflater, R.string.record_dur);
            }
            finishCard(card);
        }

        card = addSection(content, inflater, R.string.fm2_set_section_look);
        mLogosRow = addRow(card, inflater, R.string.fm2_set_logos_title);
        mLogosRow.toggle.setVisibility(View.VISIBLE);
        mLogosRow.value.setText(R.string.fm2_set_logos_summary);
        finishCard(card);

        card = addSection(content, inflater, R.string.fm2_set_section_other);
        mRestoreRow = addRow(card, inflater, R.string.settings_revert_defaults_title);
        mRestoreRow.value.setText(R.string.settings_revert_defaults_summary);
        finishCard(card);

        mBandRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                chooseBand();
            }
        });
        mSpacingRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                chooseSpacing();
            }
        });
        mMinRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                editLimit(true);
            }
        });
        mMaxRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                editLimit(false);
            }
        });
        if (mRxMode) {
            mAudioRow.root.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    chooseAudioMode();
                }
            });
            mAfRow.root.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    toggleAf();
                }
            });
            if (mRecordRow != null) {
                mRecordRow.root.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        chooseRecordDuration();
                    }
                });
            }
        }
        mLogosRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                LogoStore.setEnabled(Settings.this, !LogoStore.isEnabled(Settings.this));
                refresh();
            }
        });
        mRestoreRow.root.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmRestore();
            }
        });
    }

    private LinearLayout addSection(LinearLayout content, LayoutInflater inflater, int titleRes) {
        TextView header = (TextView) inflater.inflate(R.layout.fm2_setting_section, content, false);
        header.setText(titleRes);
        content.addView(header);
        LinearLayout card = (LinearLayout) inflater.inflate(R.layout.fm2_setting_card, content, false);
        content.addView(card);
        return card;
    }

    private Row addRow(LinearLayout card, LayoutInflater inflater, int titleRes) {
        Row r = new Row();
        View v = inflater.inflate(R.layout.fm2_setting_row, card, false);
        r.root = v.findViewById(R.id.fm2_set_row);
        r.title = (TextView) v.findViewById(R.id.fm2_set_title);
        r.value = (TextView) v.findViewById(R.id.fm2_set_value);
        r.toggle = (Switch) v.findViewById(R.id.fm2_set_switch);
        r.divider = v.findViewById(R.id.fm2_set_divider);
        r.title.setText(titleRes);
        card.addView(v);
        return r;
    }

    /** Hides the divider under the last row of a card. */
    private void finishCard(LinearLayout card) {
        if (card.getChildCount() > 0) {
            card.getChildAt(card.getChildCount() - 1).findViewById(R.id.fm2_set_divider)
                    .setVisibility(View.GONE);
        }
    }

    private void setEnabledRow(Row r, boolean enabled) {
        r.root.setEnabled(enabled);
        r.root.setClickable(enabled);
        r.title.setAlpha(enabled ? 1f : 0.4f);
        r.value.setAlpha(enabled ? 1f : 0.4f);
    }

    /* ------------------------------------------------------------------ */
    /* Showing the current values                                         */
    /* ------------------------------------------------------------------ */

    private int bandIndex() {
        int index = FmSharedPreferences.getCountry();
        if (index < 0 || index >= mBandSummaries.length) {
            index = 0;
        }
        return index;
    }

    private int spacingIndex() {
        int idx = 2 - FmSharedPreferences.getChSpacing();
        if (idx < 0 || idx >= mSpacingItems.length) {
            idx = 1;
        }
        return idx;
    }

    private int audioIndex() {
        if (getResources().getBoolean(R.bool.def_only_stereo_enabled)) {
            return 0;
        }
        return FmSharedPreferences.getAudioOutputMode() ? 0 : 1;
    }

    private int recordIndex() {
        switch (FmSharedPreferences.getRecordDuration()) {
            case FmSharedPreferences.RECORD_DUR_INDEX_1_VAL:
                return 1;
            case FmSharedPreferences.RECORD_DUR_INDEX_2_VAL:
                return 2;
            case FmSharedPreferences.RECORD_DUR_INDEX_3_VAL:
                return 3;
            default:
                return 0;
        }
    }

    private void refresh() {
        final int band = bandIndex();
        final boolean userDefined = band == FmSharedPreferences.REGIONAL_BAND_USER_DEFINED;
        final int min = FmSharedPreferences.getLowerLimit();
        final int max = FmSharedPreferences.getUpperLimit();

        mBandRow.value.setText(userDefined
                ? mBandSummaries[band] + " (" + (min / 1000.0) + " - " + (max / 1000.0) + " MHz)"
                : mBandSummaries[band]);
        mSpacingRow.value.setText(mSpacingItems[spacingIndex()]);
        mMinRow.value.setText((min / 1000.0) + " MHz");
        mMaxRow.value.setText((max / 1000.0) + " MHz");
        setEnabledRow(mSpacingRow, userDefined);
        setEnabledRow(mMinRow, userDefined);
        setEnabledRow(mMaxRow, userDefined);

        mLogosRow.toggle.setChecked(LogoStore.isEnabled(this));

        if (mRxMode) {
            mAudioRow.value.setText(mAudioItems[Math.min(audioIndex(), mAudioItems.length - 1)]);
            mAfRow.toggle.setChecked(FmSharedPreferences.getAutoAFSwitch());
            mAfRow.value.setVisibility(View.GONE);
            if (mRecordRow != null) {
                mRecordRow.value.setText(mRecordItems[recordIndex()]);
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Changing values (same rules as the old preference screen)          */
    /* ------------------------------------------------------------------ */

    private void chooseBand() {
        final String[] entries = getResources().getStringArray(R.array.regional_band_entries);
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(R.string.regional_band)
                .setSingleChoiceItems(entries, bandIndex(), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        applyBand(which);
                    }
                })
                .setNegativeButton(R.string.fm2_cancel, null)
                .show();
    }

    private void applyBand(int index) {
        if (index < 0 || index >= mBandSummaries.length) {
            index = 0;
        }
        int curListIndex = FmSharedPreferences.getCurrentListIndex();
        PresetList curList = FmSharedPreferences.getStationList(curListIndex);
        Log.d(LOGTAG, "Settings: country change: " + index);
        FmSharedPreferences.setCountry(index);
        sendSettingsChangedIntent(FM_BAND_CHANGED);
        if (curList != null) {
            curList.clear();
        }
        clearStationList();
        saveAndRefresh();
    }

    private void chooseSpacing() {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(R.string.chanl_spacing)
                .setSingleChoiceItems(mSpacingItems, spacingIndex(),
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                applySpacing(which);
                            }
                        })
                .setNegativeButton(R.string.fm2_cancel, null)
                .show();
    }

    private void applySpacing(int index) {
        final int spacing = SPACING_KHZ[index];
        final int noOfChannels = (FmSharedPreferences.getUpperLimit()
                - FmSharedPreferences.getLowerLimit()) / spacing;
        if (noOfChannels < 1) {
            Toast.makeText(this, getString(R.string.user_defind_band_msg),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        int curListIndex = FmSharedPreferences.getCurrentListIndex();
        PresetList curList = FmSharedPreferences.getStationList(curListIndex);
        FmSharedPreferences.setChSpacing(2 - index);
        sendSettingsChangedIntent(FM_CHAN_SPACING_CHANGED);
        if (curList != null) {
            curList.clear();
        }
        clearStationList();
        saveAndRefresh();
    }

    private void editLimit(final boolean isMin) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setText(String.valueOf((isMin ? FmSharedPreferences.getLowerLimit()
                : FmSharedPreferences.getUpperLimit()) / 1000.0));
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(isMin ? R.string.usr_def_band_min : R.string.usr_def_band_max)
                .setView(input)
                .setNegativeButton(R.string.fm2_cancel, null)
                .setPositiveButton(R.string.fm2_ok, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        applyLimit(isMin, input.getText().toString());
                    }
                })
                .show();
    }

    private void applyLimit(boolean isMin, String text) {
        double freq;
        try {
            freq = Double.parseDouble(text.trim()) * 1000;
        } catch (NumberFormatException e) {
            Toast.makeText(this, getString(R.string.user_defind_band_msg),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final int minFreq = FmSharedPreferences.getLowerLimit();
        final int maxFreq = FmSharedPreferences.getUpperLimit();
        final int step = FmSharedPreferences.getFrequencyStepSize();
        boolean valid;
        if (isMin) {
            int bandWidth = (int) (maxFreq - freq);
            valid = freq > 0 && freq < maxFreq && freq >= 76000
                    && bandWidth / step > 0 && bandWidth >= 100;
        } else {
            int bandWidth = (int) (freq - minFreq);
            valid = freq > 0 && freq > minFreq && freq <= 108000
                    && bandWidth / step > 0 && bandWidth >= 100;
        }
        if (!valid) {
            Toast.makeText(this, getString(R.string.user_defind_band_msg),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (isMin) {
            FmSharedPreferences.setLowerLimit((int) freq);
        } else {
            FmSharedPreferences.setUpperLimit((int) freq);
        }
        sendSettingsChangedIntent(FM_BAND_CHANGED);
        clearStationList();
        saveAndRefresh();
    }

    private void chooseAudioMode() {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(R.string.aud_output_mode)
                .setSingleChoiceItems(mAudioItems, Math.min(audioIndex(), mAudioItems.length - 1),
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                /* 0 = stereo, 1 = mono */
                                FmSharedPreferences.setAudioOutputMode(which == 0);
                                sendSettingsChangedIntent(FM_AUDIO_MODE_CHANGED);
                                saveAndRefresh();
                            }
                        })
                .setNegativeButton(R.string.fm2_cancel, null)
                .show();
    }

    private void toggleAf() {
        boolean now = !FmSharedPreferences.getAutoAFSwitch();
        Log.d(LOGTAG, "Settings: auto AF: " + now);
        FmSharedPreferences.setAutoAFSwitch(now);
        sendSettingsChangedIntent(FM_AF_OPTION_CHANGED);
        saveAndRefresh();
    }

    private void chooseRecordDuration() {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(R.string.record_dur)
                .setSingleChoiceItems(mRecordItems, recordIndex(),
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                FmSharedPreferences.setRecordDuration(which);
                                saveAndRefresh();
                            }
                        })
                .setNegativeButton(R.string.fm2_cancel, null)
                .show();
    }

    private void confirmRestore() {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setTitle(R.string.settings_revert_confirm_title)
                .setMessage(R.string.settings_revert_confirm_msg)
                .setNegativeButton(R.string.fm2_cancel, null)
                .setPositiveButton(R.string.fm2_ok, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        setResult(RESULT_OK, new Intent(RESTORE_FACTORY_DEFAULT_ACTION));
                        restoreSettingsDefault();
                        finish();
                    }
                })
                .show();
    }

    private void restoreSettingsDefault() {
        if (mPrefs == null) {
            return;
        }
        if (mRxMode) {
            FmSharedPreferences.SetDefaults();
        } else if (Locale.getDefault().equals(Locale.CHINA)) {
            FmSharedPreferences.setCountry(FmSharedPreferences.REGIONAL_BAND_CHINA);
        } else {
            FmSharedPreferences.setCountry(FmSharedPreferences.mDefaultCountryIndex);
        }
        mPrefs.Save();
    }

    /* ------------------------------------------------------------------ */
    /* Helpers                                                            */
    /* ------------------------------------------------------------------ */

    private void saveAndRefresh() {
        if (mPrefs != null) {
            int tuned = FmSharedPreferences.getTunedFrequency();
            if (tuned > FmSharedPreferences.getUpperLimit()
                    || tuned < FmSharedPreferences.getLowerLimit()) {
                FmSharedPreferences.setTunedFrequency(FmSharedPreferences.getLowerLimit());
            }
            mPrefs.Save();
        }
        refresh();
    }

    private void clearStationList() {
        SharedPreferences.Editor editor =
                getSharedPreferences(FMRadio.SCAN_STATION_PREFS_NAME, 0).edit();
        editor.clear();
        editor.commit();
    }

    private void sendSettingsChangedIntent(int action) {
        Intent intent = new Intent(ACTION_FM_SETTING);
        intent.putExtra("state", action);
        Log.d(LOGTAG, "Sending FM setting change intent for = " + action);
        getApplicationContext().sendBroadcast(intent);
    }
}
