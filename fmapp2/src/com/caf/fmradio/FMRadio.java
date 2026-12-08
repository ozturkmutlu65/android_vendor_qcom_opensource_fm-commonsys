/*
 * Copyright (c) 2009, 2012-2013, The Linux Foundation. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *    * Redistributions of source code must retain the above copyright
 *      notice, this list of conditions and the following disclaimer.
 *    * Redistributions in binary form must reproduce the above copyright
 *      notice, this list of conditions and the following disclaimer in the
 *      documentation and/or other materials provided with the distribution.
 *    * Neither the name of The Linux Foundation nor
 *      the names of its contributors may be used to endorse or promote
 *      products derived from this software without specific prior written
 *      permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED.  IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */

package com.caf.fmradio;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main screen of the redesigned FM app. All radio work is done by FMRadioService;
 * this activity only binds to it, mirrors its state and forwards user actions.
 */
public class FMRadio extends Activity {

   public static final String LOGTAG = "FMRadio";

   public static final boolean RECORDING_ENABLE = true;

   /* Keys of the scanned station list (read by Settings and StationListActivity). */
   public static final String SCAN_STATION_PREFS_NAME = "scan_station_list";
   public static final String NUM_OF_STATIONS = "number_of_stations";
   public static final String STATION_NAME = "name_of_station";
   public static final String STATION_FREQUENCY = "frequency_of_station";

   private static final int ACTIVITY_RESULT_SETTINGS = 1;
   private static final int ALL_PERMISSIONS = 101;
   private static final int[] SLEEP_MINUTES = { 5, 15, 30, 45, 60, 90 };
   private static final String[] RECORD_PERMISSIONS = {
         Manifest.permission.RECORD_AUDIO,
         Manifest.permission.CAPTURE_AUDIO_OUTPUT,
         Manifest.permission.WRITE_EXTERNAL_STORAGE,
         Manifest.permission.READ_EXTERNAL_STORAGE,
         Manifest.permission.POST_NOTIFICATIONS
   };

   private static final int MENU_SCAN = 1;
   private static final int MENU_RECORDINGS = 2;
   private static final int MENU_STATION_LIST = 3;
   private static final int MENU_SETTINGS = 4;

   private final Handler mHandler = new Handler();
   private final ExecutorService mWorker = Executors.newSingleThreadExecutor();

   private IFMRadioService mService;
   private FmSharedPreferences mPrefs;
   private boolean mBound = false;
   private BroadcastReceiver mFmSettingReceiver;

   /* UI */
   private WaveBlobView mBlob;
   private TextView mStatus;
   private TextView mFreqText;
   private TextView mAvatar;
   private TextView mStationName;
   private TextView mSignal;
   private TextView mStationSub;
   private FrequencyDialView mDial;
   private ImageButton mPlayButton;
   private ImageView mSaveIcon;
   private TextView mSaveText;
   private View mSaveButton;
   private ImageView mRouteIcon;
   private TextView mRouteText;
   private View mRouteButton;
   private ImageView mRecordIcon;
   private TextView mRecordText;
   private View mRecordButton;
   private TextView mSleepLabel;
   private LinearLayout mFavContainer;

   /* State mirrored from the service */
   private boolean mBusy = false;          // enabling / disabling
   private boolean mTuning = false;
   private boolean mScanning = false;
   private boolean mSeeking = false;
   private boolean mRecording = false;
   private boolean mMuted = false;
   private boolean mStereo = false;
   /* RDS text left over from the previous station right after a frequency change */
   private int mPsFreq = 0;
   private String mPsSeen = "";
   private String mStalePs = "";
   private String mStaleRt = "";
   private String mRtSeen = "";
   private long mFreqChangedAt = 0;
   private static final long STALE_RDS_MS = 5000;
   private boolean mAntenna = true;
   /** Frequency requested by a launcher shortcut, applied once the service is bound. */
   private int mPendingTuneKHz = -1;
   private boolean mShowStationList = false;
   private long mSleepAtElapsed = 0;

   private final Runnable mTicker = new Runnable() {
      public void run() {
         updateTimers();
         mHandler.postDelayed(this, 1000);
      }
   };

   /* ------------------------------------------------------------------ */
   /* Lifecycle                                                          */
   /* ------------------------------------------------------------------ */

   @Override
   public void onCreate(Bundle savedInstanceState) {
      super.onCreate(savedInstanceState);
      setVolumeControlStream(AudioManager.STREAM_MUSIC);
      setContentView(R.layout.fmradio);
      mPrefs = new FmSharedPreferences(this);
      requestPermissions(RECORD_PERMISSIONS, ALL_PERMISSIONS);
      findViews();
      setupListeners();
      mDial.setRange(FmSharedPreferences.getLowerLimit(), FmSharedPreferences.getUpperLimit(),
            Math.max(FmSharedPreferences.getFrequencyStepSize(), 50));
      if (savedInstanceState == null) {
         handleTuneIntent(getIntent());
      }
      refreshAll();
      registerFMSettingListener();
   }

   @Override
   protected void onNewIntent(Intent intent) {
      super.onNewIntent(intent);
      setIntent(intent);
      handleTuneIntent(intent);
      if (mService != null) {
         applyPendingTune();
      }
   }

   private void handleTuneIntent(Intent intent) {
      if (intent == null || !Fm2Util.ACTION_TUNE.equals(intent.getAction())) {
         return;
      }
      int kHz = intent.getIntExtra(Fm2Util.EXTRA_TUNE_KHZ, -1);
      if (kHz >= FmSharedPreferences.getLowerLimit()
            && kHz <= FmSharedPreferences.getUpperLimit()) {
         mPendingTuneKHz = kHz;
      }
   }

   private void applyPendingTune() {
      final int kHz = mPendingTuneKHz;
      if (kHz < 0) {
         return;
      }
      mPendingTuneKHz = -1;
      FmSharedPreferences.setTunedFrequency(kHz);
      if (isFmOn()) {
         tuneTo(kHz);
      } else {
         enableRadio();   // tunes to the frequency stored above
      }
   }

   @Override
   public void onStart() {
      super.onStart();
      if (!mBound) {
         startService(new Intent(this, FMRadioService.class));
         mBound = bindService(new Intent(this, FMRadioService.class), mConnection, 0);
      }
      mHandler.removeCallbacks(mTicker);
      mHandler.post(mTicker);
      ((AudioManager) getSystemService(Context.AUDIO_SERVICE))
            .registerAudioDeviceCallback(mDeviceCallback, mHandler);
   }

   /** A Bluetooth / wired audio device came or went: the route button may need a new state. */
   private final android.media.AudioDeviceCallback mDeviceCallback =
         new android.media.AudioDeviceCallback() {
      @Override
      public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) {
         mHandler.postDelayed(mRefresh, 600);
      }

      @Override
      public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) {
         mHandler.postDelayed(mRefresh, 600);   // after the service has left the Bluetooth route
      }
   };

   @Override
   public void onResume() {
      super.onResume();
      refreshAll();
   }

   @Override
   public void onStop() {
      mHandler.removeCallbacks(mTicker);
      ((AudioManager) getSystemService(Context.AUDIO_SERVICE))
            .unregisterAudioDeviceCallback(mDeviceCallback);
      if (mService != null) {
         try {
            mService.unregisterCallbacks();
         } catch (RemoteException e) {
            Log.e(LOGTAG, "unregisterCallbacks failed", e);
         }
      }
      if (mBound) {
         unbindService(mConnection);
         mBound = false;
      }
      mService = null;
      super.onStop();
   }

   @Override
   public void onDestroy() {
      if (mFmSettingReceiver != null) {
         try {
            unregisterReceiver(mFmSettingReceiver);
         } catch (IllegalArgumentException ignored) {
         }
         mFmSettingReceiver = null;
      }
      mWorker.shutdownNow();
      super.onDestroy();
   }

   @Override
   public void onRequestPermissionsResult(int requestCode, String[] permissions,
         int[] grantResults) {
      super.onRequestPermissionsResult(requestCode, permissions, grantResults);
      Log.d(LOGTAG, "permissions result: " + requestCode);
   }

   @Override
   protected void onActivityResult(int requestCode, int resultCode, Intent data) {
      super.onActivityResult(requestCode, resultCode, data);
      if (requestCode == ACTIVITY_RESULT_SETTINGS && resultCode == RESULT_OK && data != null
            && Settings.RESTORE_FACTORY_DEFAULT_ACTION.equals(data.getAction())
            && mService != null) {
         try {
            mService.restoreDefaults();
         } catch (RemoteException e) {
            Log.e(LOGTAG, "restoreDefaults failed", e);
         }
         FmSharedPreferences.SetDefaults();
         mPrefs.Save();
         FmSharedPreferences.setTunedFrequency(FmSharedPreferences.DEFAULT_NO_FREQUENCY);
         mDial.setRange(FmSharedPreferences.getLowerLimit(),
               FmSharedPreferences.getUpperLimit(),
               Math.max(FmSharedPreferences.getFrequencyStepSize(), 50));
         if (isFmOn()) {
            tuneTo(FmSharedPreferences.getTunedFrequency());
         }
         rebuildFavourites();
         refreshAll();
      }
   }

   /* ------------------------------------------------------------------ */
   /* Service connection and callbacks                                   */
   /* ------------------------------------------------------------------ */

   private final ServiceConnection mConnection = new ServiceConnection() {
      public void onServiceConnected(ComponentName name, IBinder binder) {
         mService = IFMRadioService.Stub.asInterface(binder);
         if (mService == null) {
            Log.e(LOGTAG, "IFMRadioService onServiceConnected failed");
            finish();
            return;
         }
         try {
            mService.registerCallbacks(mCallbacks);
            mService.cancelDelayedStop(FMRadioService.STOP_SERVICE);
         } catch (RemoteException e) {
            Log.e(LOGTAG, "registerCallbacks failed", e);
         }
         syncFromService();
         if (mPendingTuneKHz >= 0) {
            applyPendingTune();
         } else if (!isFmOn()) {
            enableRadio();
         } else {
            refreshAll();
         }
      }

      public void onServiceDisconnected(ComponentName name) {
         Log.d(LOGTAG, "Service got disconnected");
         mService = null;
         refreshAll();
      }
   };

   /** A logo finished downloading: redraw everything, including the favourite chips. */
   private final Runnable mLogoReady = new Runnable() {
      public void run() {
         mFavBuiltFor = Integer.MIN_VALUE;
         refreshAll();
      }
   };

   private final Runnable mRefresh = new Runnable() {
      public void run() {
         refreshAll();
      }
   };

   private final IFMRadioServiceCallbacks.Stub mCallbacks =
         new IFMRadioServiceCallbacks.Stub() {
      public void onEnabled() {
         mBusy = false;
         /* Like the original app: tune again once the chip reports it is enabled, so the
          * audio path is always brought up for the last tuned station. */
         mHandler.post(new Runnable() {
            public void run() {
               tuneTo(FmSharedPreferences.getTunedFrequency());
            }
         });
      }
      public void onDisabled() {
         mBusy = false;
         mHandler.post(mRefresh);
      }
      public void onRadioReset() {
         mBusy = false;
         mTuning = false;
         mHandler.post(mRefresh);
      }
      public void onTuneStatusChanged() {
         mTuning = false;
         mSeeking = false;
         mHandler.post(mRefresh);
      }
      public void onProgramServiceChanged() {
         mHandler.post(mRefresh);
      }
      public void onRadioTextChanged() {
         mHandler.post(mRefresh);
      }
      public void onAlternateFrequencyChanged() {
         mHandler.post(mRefresh);
      }
      public void onSignalStrengthChanged() {
      }
      public void onSearchComplete() {
         final boolean wasScanning = mScanning;
         mSeeking = false;
         mScanning = false;
         if (wasScanning) {
            List<Integer> found = null;
            try {
               found = mService != null ? mService.getScannedFrequencies() : null;
            } catch (RemoteException e) {
               Log.e(LOGTAG, "getScannedFrequencies failed", e);
            }
            mShowStationList = found != null && !found.isEmpty();
            if (!mShowStationList) {
               mHandler.post(new Runnable() {
                  public void run() {
                     Toast.makeText(FMRadio.this, R.string.fm2_scan_none,
                           Toast.LENGTH_SHORT).show();
                  }
               });
            }
         }
         mHandler.post(new Runnable() {
            public void run() {
               saveStations();
               refreshAll();
               if (mShowStationList) {
                  startActivity(new Intent(FMRadio.this, StationListActivity.class));
               }
               mShowStationList = false;
            }
         });
      }
      public void onSearchListComplete() {
      }
      public void onMute(boolean bMuted) {
         mMuted = bMuted;
         mHandler.post(mRefresh);
      }
      public void onAudioUpdate(boolean bStereo) {
         mStereo = bStereo && FmSharedPreferences.getAudioOutputMode();
         mHandler.post(mRefresh);
      }
      public void onStationRDSSupported(boolean bRDSSupported) {
      }
      public void onRecordingStopped() {
         mRecording = false;
         mHandler.post(mRefresh);
      }
      public void onExtenRadioTextChanged() {
      }
      public void onRecordingStarted() {
         mRecording = true;
         mHandler.post(mRefresh);
      }
      public void onSeekNextStation() {
         mHandler.post(mRefresh);
      }
      public void onA2DPConnectionstateChanged(boolean state) {
         mHandler.post(mRefresh);
      }
      public void onFmAudioPathStarted() {
      }
      public void onFmAudioPathStopped() {
      }
      public void onExtenCountryCodeChanged() {
      }
      public void getSigThCb(int val, int status) {
      }
      public void getChDetThCb(int val, int status) {
      }
      public void DefDataRdCb(int val, int status) {
      }
      public void getBlendCb(int val, int status) {
      }
      public void setChDetThCb(int status) {
      }
      public void DefDataWrtCb(int status) {
      }
      public void setBlendCb(int status) {
      }
      public void getStationParamCb(int val, int status) {
      }
      public void getStationDbgParamCb(int val, int status) {
      }
   };

   /** Pulls the flags that the callbacks would otherwise have to keep up to date. */
   private void syncFromService() {
      if (mService == null) {
         return;
      }
      try {
         mRecording = mService.isFmRecordingOn();
         mMuted = mService.isMuted();
         mScanning = mService.isSearchInProgress() && mScanning;
         mAntenna = mService.isAntennaAvailable();
      } catch (RemoteException | RuntimeException e) {
         Log.e(LOGTAG, "syncFromService failed", e);
      }
   }

   private boolean isFmOn() {
      if (mService == null) {
         return false;
      }
      try {
         return mService.isFmOn();
      } catch (RemoteException e) {
         return false;
      }
   }

   private boolean isBluetoothRoute() {
      if (mService == null) {
         return false;
      }
      try {
         return mService.isBluetoothRoute();
      } catch (RemoteException e) {
         return false;
      }
   }

   private boolean isSpeakerOn() {
      if (mService == null) {
         return false;
      }
      try {
         return mService.isSpeakerEnabled();
      } catch (RemoteException e) {
         return false;
      }
   }

   /* ------------------------------------------------------------------ */
   /* Radio commands (blocking binder calls run on the worker thread)    */
   /* ------------------------------------------------------------------ */

   private void enableRadio() {
      final IFMRadioService svc = mService;
      if (svc == null || mBusy) {
         return;
      }
      try {
         mAntenna = svc.isAntennaAvailable();
      } catch (RemoteException e) {
         mAntenna = false;
      }
      if (!mAntenna) {
         Toast.makeText(this, R.string.fm2_plug_headset, Toast.LENGTH_LONG).show();
         refreshAll();
         return;
      }
      mBusy = true;
      refreshAll();
      /* FmReceiver creates a PhoneStateListener, so fmOn() needs a thread with a Looper. */
      mHandler.post(new Runnable() {
         public void run() {
            boolean ok = false;
            try {
               ok = svc.isFmOn() || svc.fmOn();
               if (ok) {
                  svc.tune(FmSharedPreferences.getTunedFrequency());
               }
            } catch (RemoteException | RuntimeException e) {
               Log.e(LOGTAG, "enableRadio failed", e);
            }
            mBusy = false;
            if (!ok) {
               Toast.makeText(FMRadio.this, R.string.fm2_enable_failed,
                     Toast.LENGTH_LONG).show();
            }
            refreshAll();
            if (ok) {
               /* One more tune shortly after power-up in case the first one was dropped. */
               mHandler.postDelayed(new Runnable() {
                  public void run() {
                     if (isFmOn() && !mTuning && !mScanning && !mSeeking) {
                        tuneTo(FmSharedPreferences.getTunedFrequency());
                     }
                  }
               }, 700);
            }
         }
      });
   }

   private void disableRadio() {
      final IFMRadioService svc = mService;
      if (svc == null || mBusy) {
         return;
      }
      mBusy = true;
      refreshAll();
      mWorker.execute(new Runnable() {
         public void run() {
            try {
               svc.fmOff();
            } catch (RemoteException e) {
               Log.e(LOGTAG, "disableRadio failed", e);
            }
            mHandler.post(new Runnable() {
               public void run() {
                  mBusy = false;
                  mTuning = false;
                  mSeeking = false;
                  mScanning = false;
                  mRecording = false;
                  mSleepAtElapsed = 0;
                  refreshAll();
               }
            });
         }
      });
   }

   private void tuneTo(final int frequency) {
      final IFMRadioService svc = mService;
      if (svc == null || !isFmOn()) {
         return;
      }
      FmSharedPreferences.setTunedFrequency(frequency);
      mTuning = true;
      refreshAll();
      mWorker.execute(new Runnable() {
         public void run() {
            boolean ok = false;
            try {
               ok = svc.tune(frequency);
            } catch (RemoteException e) {
               Log.e(LOGTAG, "tune failed", e);
            }
            if (!ok) {
               mHandler.post(new Runnable() {
                  public void run() {
                     mTuning = false;
                     refreshAll();
                  }
               });
            }
         }
      });
   }

   /** Moves the tuner one 100 kHz step, wrapping around at the ends of the band. */
   private void stepFrequency(boolean up) {
      if (!isFmOn() || mScanning || mSeeking) {
         return;
      }
      final int min = FmSharedPreferences.getLowerLimit();
      final int max = FmSharedPreferences.getUpperLimit();
      final int step = Math.max(100, FmSharedPreferences.getFrequencyStepSize());
      int f = FmSharedPreferences.getTunedFrequency() + (up ? step : -step);
      if (f > max) {
         f = min;
      } else if (f < min) {
         f = max;
      }
      tuneTo(f);
   }

   private void seek(final boolean up) {
      final IFMRadioService svc = mService;
      if (svc == null || !isFmOn() || mSeeking || mScanning) {
         return;
      }
      mSeeking = true;
      refreshAll();
      mWorker.execute(new Runnable() {
         public void run() {
            boolean ok = false;
            try {
               ok = svc.seek(up);
            } catch (RemoteException e) {
               Log.e(LOGTAG, "seek failed", e);
            }
            if (!ok) {
               mHandler.post(new Runnable() {
                  public void run() {
                     mSeeking = false;
                     refreshAll();
                  }
               });
            }
         }
      });
   }

   private void startScan() {
      final IFMRadioService svc = mService;
      if (svc == null || !isFmOn()) {
         return;
      }
      if (mScanning || mSeeking) {
         try {
            svc.cancelSearch();
         } catch (RemoteException e) {
            Log.e(LOGTAG, "cancelSearch failed", e);
         }
         return;
      }
      clearStationList();
      mScanning = true;
      refreshAll();
      mWorker.execute(new Runnable() {
         public void run() {
            boolean ok = false;
            try {
               ok = svc.scan(0);
            } catch (RemoteException e) {
               Log.e(LOGTAG, "scan failed", e);
            }
            if (!ok) {
               mHandler.post(new Runnable() {
                  public void run() {
                     mScanning = false;
                     refreshAll();
                  }
               });
            }
         }
      });
   }

   private void clearStationList() {
      SharedPreferences.Editor editor = getSharedPreferences(SCAN_STATION_PREFS_NAME, 0).edit();
      editor.clear();
      editor.commit();
   }

   private void saveStations() {
      List<Integer> scanned = null;
      try {
         scanned = mService != null ? mService.getScannedFrequencies() : null;
      } catch (RemoteException e) {
         Log.e(LOGTAG, "getScannedFrequencies failed", e);
      }
      if (scanned != null && !scanned.isEmpty()) {
         List<Integer> sorted = new ArrayList<Integer>(scanned);
         Collections.sort(sorted);
         SharedPreferences.Editor editor = getSharedPreferences(SCAN_STATION_PREFS_NAME, 0).edit();
         int index = 0;
         for (Integer freq : sorted) {
            index++;
            editor.putString(STATION_NAME + index, index + "");
            editor.putInt(STATION_FREQUENCY + index, freq);
         }
         editor.putInt(NUM_OF_STATIONS, index);
         editor.commit();
      }
   }

   /** Wired headset -> speaker -> Bluetooth (only while a Bluetooth output is connected). */
   private void toggleRoute() {
      if (mService == null) {
         return;
      }
      try {
         final boolean speaker = mService.isSpeakerEnabled();
         final boolean bluetooth = mService.isBluetoothRoute();
         int toast;
         if (!speaker && !bluetooth) {
            mService.enableSpeaker(true);
            toast = R.string.fm2_route_speaker_on;
         } else if (speaker && mService.isBluetoothAvailable()) {
            toast = mService.enableBluetoothRoute(true)
                  ? R.string.fm2_route_bluetooth_on : R.string.fm2_route_bluetooth_failed;
         } else {
            if (bluetooth) {
               mService.enableBluetoothRoute(false);
            }
            mService.enableSpeaker(false);
            toast = R.string.fm2_route_headset_on;
         }
         Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
      } catch (RemoteException e) {
         Log.e(LOGTAG, "audio route change failed", e);
      }
      refreshAll();
   }

   private void toggleRecording() {
      if (mService == null || !isFmOn()) {
         return;
      }
      try {
         if (mRecording) {
            mService.stopRecording();
         } else {
            requestPermissions(RECORD_PERMISSIONS, ALL_PERMISSIONS);
            mRecording = mService.startRecording();
            if (!mRecording) {
               Toast.makeText(this, R.string.fm2_record_failed, Toast.LENGTH_SHORT).show();
            }
         }
      } catch (RemoteException e) {
         Log.e(LOGTAG, "recording toggle failed", e);
      }
      refreshAll();
   }

   /* ------------------------------------------------------------------ */
   /* Favourites                                                         */
   /* ------------------------------------------------------------------ */

   private int favCount() {
      return FmSharedPreferences.getListStationCount();
   }

   private List<PresetStation> favourites() {
      List<PresetStation> out = new ArrayList<PresetStation>();
      int n = favCount();
      for (int i = 0; i < n; i++) {
         PresetStation s = FmSharedPreferences.getStationInList(i);
         if (s != null && s.getFrequency() > 0) {
            out.add(s);
         }
      }
      Collections.sort(out, new java.util.Comparator<PresetStation>() {
         public int compare(PresetStation a, PresetStation b) {
            return a.getFrequency() - b.getFrequency();
         }
      });
      return out;
   }

   private PresetStation favouriteAt(int freq) {
      for (PresetStation s : favourites()) {
         if (s.getFrequency() == freq) {
            return s;
         }
      }
      return null;
   }

   private void toggleFavourite() {
      final int freq = FmSharedPreferences.getTunedFrequency();
      PresetStation existing = favouriteAt(freq);
      if (existing != null) {
         FmSharedPreferences.removeStation(FmSharedPreferences.getCurrentListIndex(), existing);
         Toast.makeText(this, R.string.fm2_fav_removed, Toast.LENGTH_SHORT).show();
      } else {
         String name = currentProgramService();
         FmSharedPreferences.addStation(name, freq, FmSharedPreferences.getCurrentListIndex());
         Toast.makeText(this, R.string.fm2_fav_added, Toast.LENGTH_SHORT).show();
      }
      mPrefs.Save();
      rebuildFavourites();
      refreshAll();
   }

   private void stepFavourite(boolean next) {
      List<PresetStation> favs = favourites();
      if (favs.isEmpty()) {
         Toast.makeText(this, R.string.fm2_fav_none, Toast.LENGTH_SHORT).show();
         return;
      }
      final int cur = FmSharedPreferences.getTunedFrequency();
      PresetStation target = null;
      if (next) {
         for (PresetStation s : favs) {
            if (s.getFrequency() > cur) {
               target = s;
               break;
            }
         }
         if (target == null) {
            target = favs.get(0);
         }
      } else {
         for (int i = favs.size() - 1; i >= 0; i--) {
            if (favs.get(i).getFrequency() < cur) {
               target = favs.get(i);
               break;
            }
         }
         if (target == null) {
            target = favs.get(favs.size() - 1);
         }
      }
      tuneTo(target.getFrequency());
   }

   private void rebuildFavourites() {
      mFavContainer.removeAllViews();
      LayoutInflater inflater = LayoutInflater.from(this);
      final int cur = FmSharedPreferences.getTunedFrequency();
      for (final PresetStation s : favourites()) {
         View item = inflater.inflate(R.layout.fm2_item_favorite, mFavContainer, false);
         TextView avatar = (TextView) item.findViewById(R.id.fm2_fav_avatar);
         TextView label = (TextView) item.findViewById(R.id.fm2_fav_label);
         final String chipName = s.getName() == null ? "" : s.getName().trim();
         Fm2Util.bindAvatar(this, avatar,
               LogoStore.resolve(getApplicationContext(), s.getFrequency(), "", chipName),
               s.getFrequency(),
               s.getFrequency() == cur
                     ? R.drawable.fm2_bg_avatar_selected : R.drawable.fm2_bg_avatar);
         LogoStore.requestFor(getApplicationContext(), s.getFrequency(), "", chipName,
               mLogoReady);
         String n = s.getName();
         label.setText(n == null || n.trim().isEmpty()
               ? Fm2Util.formatFreq(s.getFrequency()) : n.trim());
         item.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
               tuneTo(s.getFrequency());
            }
         });
         item.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
               showFavouriteMenu(v, s);
               return true;
            }
         });
         mFavContainer.addView(item);
      }
      View add = inflater.inflate(R.layout.fm2_item_favorite, mFavContainer, false);
      TextView addAvatar = (TextView) add.findViewById(R.id.fm2_fav_avatar);
      addAvatar.setText("+");
      addAvatar.setBackgroundResource(R.drawable.fm2_bg_add_dashed);
      ((TextView) add.findViewById(R.id.fm2_fav_label)).setText(R.string.fm2_fav_add_label);
      add.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            // Save the station that is playing right now; the full list stays in the menu.
            if (favouriteAt(FmSharedPreferences.getTunedFrequency()) != null) {
               Toast.makeText(FMRadio.this, R.string.fm2_fav_exists,
                     Toast.LENGTH_SHORT).show();
            } else {
               toggleFavourite();
            }
         }
      });
      mFavContainer.addView(add);
      Fm2Util.publishFavCount(getApplicationContext(), favCount());
      Fm2Util.publishShortcuts(getApplicationContext(), favourites());
   }

   private void showFavouriteMenu(View anchor, final PresetStation station) {
      PopupMenu pm = new PopupMenu(this, anchor);
      pm.getMenu().add(0, 1, 0, R.string.fm2_fav_rename);
      pm.getMenu().add(0, 3, 1, R.string.fm2_fav_logo_name);
      pm.getMenu().add(0, 2, 2, R.string.fm2_fav_remove);
      pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
         public boolean onMenuItemClick(MenuItem item) {
            if (item.getItemId() == 1) {
               renameFavourite(station);
            } else if (item.getItemId() == 3) {
               editLogoName(station);
            } else {
               FmSharedPreferences.removeStation(
                     FmSharedPreferences.getCurrentListIndex(), station);
               mPrefs.Save();
               rebuildFavourites();
               refreshAll();
            }
            return true;
         }
      });
      pm.show();
   }

   /** Lets the user say which station name the logo search should use for this frequency. */
   private void editLogoName(final PresetStation station) {
      final int freq = station.getFrequency();
      final EditText input = new EditText(this);
      input.setSingleLine(true);
      input.setHint(R.string.fm2_logo_name_hint);
      input.setText(LogoStore.getLogoName(this, freq));
      new AlertDialog.Builder(this, R.style.FM2Dialog)
            .setTitle(R.string.fm2_logo_name_title)
            .setView(input)
            .setNegativeButton(R.string.fm2_cancel, null)
            .setPositiveButton(R.string.fm2_ok, new DialogInterface.OnClickListener() {
               public void onClick(DialogInterface d, int w) {
                  LogoStore.setLogoName(getApplicationContext(), freq,
                        input.getText().toString());
                  mFavBuiltFor = Integer.MIN_VALUE;
                  refreshAll();
               }
            })
            .show();
   }

   private void renameFavourite(final PresetStation station) {
      final EditText input = new EditText(this);
      input.setSingleLine(true);
      input.setText(station.getName());
      new AlertDialog.Builder(this, R.style.FM2Dialog)
            .setTitle(R.string.fm2_rename_title)
            .setView(input)
            .setNegativeButton(R.string.fm2_cancel, null)
            .setPositiveButton(R.string.fm2_ok, new DialogInterface.OnClickListener() {
               public void onClick(DialogInterface d, int w) {
                  station.setName(input.getText().toString().trim());
                  mPrefs.Save();
                  rebuildFavourites();
                  refreshAll();
               }
            })
            .show();
   }

   /* ------------------------------------------------------------------ */
   /* Sleep timer                                                        */
   /* ------------------------------------------------------------------ */

   private void showSleepDialog() {
      if (mService == null || !isFmOn()) {
         return;
      }
      final List<String> labels = new ArrayList<String>();
      for (int m : SLEEP_MINUTES) {
         labels.add(getString(R.string.fm2_sleep_minutes, m));
      }
      final boolean active = mSleepAtElapsed > SystemClock.elapsedRealtime();
      if (active) {
         labels.add(getString(R.string.fm2_sleep_off));
      }
      new AlertDialog.Builder(this, R.style.FM2Dialog)
            .setTitle(R.string.fm2_sleep_title)
            .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
               public void onClick(DialogInterface d, int which) {
                  if (which < SLEEP_MINUTES.length) {
                     startSleepTimer(SLEEP_MINUTES[which]);
                  } else {
                     cancelSleepTimer();
                  }
               }
            })
            .show();
   }

   /** Lets the user type a frequency in MHz instead of dragging the dial. */
   private void showFrequencyDialog() {
      final int lower = FmSharedPreferences.getLowerLimit();
      final int upper = FmSharedPreferences.getUpperLimit();
      final EditText input = new EditText(this);
      input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
            | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
      input.setHint(R.string.fm2_freq_enter_hint);
      input.setSingleLine(true);
      input.setText(Fm2Util.formatFreq(FmSharedPreferences.getTunedFrequency()));
      input.selectAll();
      final AlertDialog dialog = new AlertDialog.Builder(this, R.style.FM2Dialog)
            .setTitle(R.string.fm2_freq_enter_title)
            .setMessage(getString(R.string.fm2_freq_enter_range,
                  Fm2Util.formatFreq(lower), Fm2Util.formatFreq(upper)))
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.fm2_freq_enter_go, null)
            .create();
      dialog.setOnShowListener(new DialogInterface.OnShowListener() {
         public void onShow(DialogInterface d) {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                  new View.OnClickListener() {
               public void onClick(View v) {
                  int kHz = parseFrequency(input.getText().toString(), lower, upper);
                  if (kHz < 0) {
                     input.setError(getString(R.string.fm2_freq_enter_range,
                           Fm2Util.formatFreq(lower), Fm2Util.formatFreq(upper)));
                     return;
                  }
                  dialog.dismiss();
                  applyFrequency(kHz);
               }
            });
            input.requestFocus();
            dialog.getWindow().setSoftInputMode(
                  android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
         }
      });
      dialog.show();
   }

   /** "89.4", "89,4", "89" or "894" (-> 89.4) to kHz snapped to the channel step, or -1. */
   private static int parseFrequency(String text, int lower, int upper) {
      String t = text.trim().replace(',', '.');
      if (t.isEmpty()) {
         return -1;
      }
      double mhz;
      try {
         mhz = Double.parseDouble(t);
      } catch (NumberFormatException e) {
         return -1;
      }
      if (!t.contains(".") && mhz >= 1000) {
         mhz = mhz / 10.0;   // "894" typed without a dot
      }
      int kHz = (int) Math.round(mhz * 1000.0);
      int step = Math.max(1, FmSharedPreferences.getFrequencyStepSize());
      kHz = lower + Math.round((kHz - lower) / (float) step) * step;
      return kHz < lower || kHz > upper ? -1 : kHz;
   }

   private void applyFrequency(int kHz) {
      if (isFmOn()) {
         tuneTo(kHz);
      } else {
         FmSharedPreferences.setTunedFrequency(kHz);
         mPrefs.Save();
         refreshAll();
      }
   }

   private void startSleepTimer(int minutes) {
      if (mService == null) {
         return;
      }
      final long ms = minutes * 60L * 1000L;
      try {
         mService.cancelDelayedStop(FMRadioService.STOP_SERVICE);
         mService.delayedStop(ms, FMRadioService.STOP_SERVICE);
         mSleepAtElapsed = SystemClock.elapsedRealtime() + ms;
         Toast.makeText(this, getString(R.string.fm2_sleep_set, minutes),
               Toast.LENGTH_SHORT).show();
      } catch (RemoteException e) {
         Log.e(LOGTAG, "delayedStop failed", e);
      }
      refreshAll();
   }

   private void cancelSleepTimer() {
      mSleepAtElapsed = 0;
      try {
         if (mService != null) {
            mService.cancelDelayedStop(FMRadioService.STOP_SERVICE);
         }
      } catch (RemoteException e) {
         Log.e(LOGTAG, "cancelDelayedStop failed", e);
      }
      Toast.makeText(this, R.string.fm2_sleep_cancelled, Toast.LENGTH_SHORT).show();
      refreshAll();
   }

   /* ------------------------------------------------------------------ */
   /* UI                                                                 */
   /* ------------------------------------------------------------------ */

   private void findViews() {
      mBlob = (WaveBlobView) findViewById(R.id.fm2_blob);
      mStatus = (TextView) findViewById(R.id.fm2_status);
      mFreqText = (TextView) findViewById(R.id.fm2_freq);
      mAvatar = (TextView) findViewById(R.id.fm2_avatar);
      mStationName = (TextView) findViewById(R.id.fm2_station_name);
      mSignal = (TextView) findViewById(R.id.fm2_signal);
      mStationSub = (TextView) findViewById(R.id.fm2_station_sub);
      mDial = (FrequencyDialView) findViewById(R.id.fm2_dial);
      mPlayButton = (ImageButton) findViewById(R.id.fm2_btn_play);
      mSaveButton = findViewById(R.id.fm2_btn_save);
      mSaveIcon = (ImageView) findViewById(R.id.fm2_save_icon);
      mSaveText = (TextView) findViewById(R.id.fm2_save_text);
      mRouteButton = findViewById(R.id.fm2_btn_route);
      mRouteIcon = (ImageView) findViewById(R.id.fm2_route_icon);
      mRouteText = (TextView) findViewById(R.id.fm2_route_text);
      mRecordButton = findViewById(R.id.fm2_btn_record);
      mRecordIcon = (ImageView) findViewById(R.id.fm2_record_icon);
      mRecordText = (TextView) findViewById(R.id.fm2_record_text);
      mSleepLabel = (TextView) findViewById(R.id.fm2_sleep_label);
      mFavContainer = (LinearLayout) findViewById(R.id.fm2_fav_container);
   }

   private void setupListeners() {
      mPlayButton.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            if (isFmOn()) {
               disableRadio();
            } else {
               enableRadio();
            }
         }
      });
      /* Round buttons: fine tune by 100 kHz. */
      findViewById(R.id.fm2_btn_seek_down).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            stepFrequency(false);
         }
      });
      findViewById(R.id.fm2_btn_seek_up).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            stepFrequency(true);
         }
      });
      /* Outer buttons: jump to the previous / next station that has a signal. */
      findViewById(R.id.fm2_btn_prev_fav).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            seek(false);
         }
      });
      findViewById(R.id.fm2_btn_next_fav).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            seek(true);
         }
      });
      mSaveButton.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            toggleFavourite();
         }
      });
      mRouteButton.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            toggleRoute();
         }
      });
      mRecordButton.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            toggleRecording();
         }
      });
      findViewById(R.id.fm2_btn_sleep).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            showSleepDialog();
         }
      });
      findViewById(R.id.fm2_btn_more).setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            showOverflow(v);
         }
      });
      mFreqText.setOnClickListener(new View.OnClickListener() {
         public void onClick(View v) {
            showFrequencyDialog();
         }
      });
      mDial.setListener(new FrequencyDialView.Listener() {
         public void onPreview(int kHz) {
            mFreqText.setText(Fm2Util.formatFreq(kHz));
         }
         public void onCommit(int kHz) {
            mFreqText.setText(Fm2Util.formatFreq(kHz));
            if (isFmOn()) {
               tuneTo(kHz);
            } else {
               FmSharedPreferences.setTunedFrequency(kHz);
               rebuildFavourites();
            }
         }
      });
   }

   private void showOverflow(View anchor) {
      PopupMenu pm = new PopupMenu(this, anchor);
      pm.getMenu().add(0, MENU_SCAN, 0, R.string.fm2_menu_scan);
      pm.getMenu().add(0, MENU_RECORDINGS, 1, R.string.fm2_menu_recordings);
      pm.getMenu().add(0, MENU_STATION_LIST, 2, R.string.fm2_menu_station_list);
      pm.getMenu().add(0, MENU_SETTINGS, 3, R.string.fm2_menu_settings);
      pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
         public boolean onMenuItemClick(MenuItem item) {
            switch (item.getItemId()) {
               case MENU_SCAN:
                  startScan();
                  return true;
               case MENU_RECORDINGS:
                  startActivity(new Intent(FMRadio.this, RecordingsActivity.class));
                  return true;
               case MENU_STATION_LIST:
                  startActivity(new Intent(FMRadio.this, StationListActivity.class));
                  return true;
               case MENU_SETTINGS:
                  Intent i = new Intent(FMRadio.this, Settings.class);
                  i.putExtra(Settings.RX_MODE, true);
                  startActivityForResult(i, ACTIVITY_RESULT_SETTINGS);
                  return true;
               default:
                  return false;
            }
         }
      });
      pm.show();
   }

   private String currentProgramService() {
      if (mService == null) {
         return "";
      }
      try {
         String ps = mService.getProgramService();
         return ps == null ? "" : ps.trim();
      } catch (RemoteException e) {
         return "";
      }
   }

   private String currentRadioText() {
      if (mService == null) {
         return "";
      }
      try {
         String rt = mService.getRadioText();
         return rt == null ? "" : rt.trim();
      } catch (RemoteException e) {
         return "";
      }
   }

   /**
    * Estimated reception level 1..3. The FM library cannot report a real signal strength, so
    * this is derived from what the chip does deliver: live RDS station name, and then either
    * a stereo pilot or decoded radio text (both need a clean signal; the chip's stereo event
    * is not always delivered, so radio text counts as well). When the user forced mono in
    * Settings the stereo flag says nothing.
    */
   private int signalLevel(boolean rdsLive, boolean rtLive) {
      boolean stereoAllowed = FmSharedPreferences.getAudioOutputMode();
      int level = 1;
      if (rdsLive) {
         level++;
      }
      if ((stereoAllowed && mStereo) || rtLive) {
         level++;
      }
      return Math.min(level, 3);
   }

   /** "Playing · ▂▄▆" with the bars above the level dimmed. */
   private CharSequence withSignalBars(String prefix, int level) {
      final String bars = "\u2582\u2584\u2586";
      android.text.SpannableString out = new android.text.SpannableString(prefix + bars);
      int start = prefix.length();
      out.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.fm2_outline_variant)),
            start + level, start + bars.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      return out;
   }

   private void refreshAll() {
      if (mStatus == null) {
         return;
      }
      final boolean on = isFmOn();
      final int freq = FmSharedPreferences.getTunedFrequency();
      final PresetStation fav = favouriteAt(freq);
      String ps = on ? currentProgramService() : "";
      String rt = on ? currentRadioText() : "";
      /*
       * Right after a frequency change the chip / library can still hand out the previous
       * station's RDS text. Text identical to what the old frequency showed is not trusted
       * for a few seconds; anything different must be new.
       */
      final long nowMs = SystemClock.elapsedRealtime();
      if (freq != mPsFreq) {
         mStalePs = mPsSeen;
         mStaleRt = mRtSeen;
         mPsFreq = freq;
         mFreqChangedAt = nowMs;
      }
      final long staleLeft = STALE_RDS_MS - (nowMs - mFreqChangedAt);
      if (staleLeft > 0 && !ps.isEmpty() && ps.equals(mStalePs)) {
         ps = "";
         rt = "";
         mHandler.removeCallbacks(mRefresh);
         mHandler.postDelayed(mRefresh, staleLeft + 50);
      } else {
         if (staleLeft > 0 && !rt.isEmpty() && rt.equals(mStaleRt)) {
            rt = "";
         }
         if (!ps.isEmpty()) {
            mPsSeen = ps;
         }
         if (!rt.isEmpty()) {
            mRtSeen = rt;
         }
      }
      final boolean rdsLive = !ps.isEmpty();   // real RDS data, not the saved favourite name
      final String livePs = ps;
      /* A favourite saved before the station name arrived gets it from RDS now. */
      if (fav != null && !ps.isEmpty() && ps.length() >= 3
            && (fav.getName() == null || fav.getName().trim().isEmpty())) {
         fav.setName(ps);
         mPrefs.Save();
         mFavBuiltFor = Integer.MIN_VALUE;   // redraw the favourite chips with the new name
      }
      if (ps.isEmpty() && fav != null && fav.getName() != null) {
         ps = fav.getName().trim();
      }

      mBlob.setActive(on);
      if (!mDial.isUserInteracting()) {
         mFreqText.setText(Fm2Util.formatFreq(freq));
      }
      mDial.setValue(freq);

      /* status line */
      String status;
      int signalBars = 0;   // 0 = not playing, no bars
      if (mService == null || mBusy && !on) {
         status = getString(R.string.fm2_status_connecting);
      } else if (!on) {
         status = mAntenna ? getString(R.string.fm2_status_paused)
               : getString(R.string.fm2_status_no_headset);
      } else if (mScanning) {
         status = getString(R.string.fm2_status_scanning);
      } else if (mSeeking) {
         status = getString(R.string.fm2_status_searching);
      } else if (mTuning) {
         status = getString(R.string.fm2_status_tuning);
      } else if (mMuted) {
         status = getString(R.string.fm2_status_muted);
      } else {
         status = getString(R.string.fm2_status_playing);
         signalBars = signalLevel(rdsLive, !rt.isEmpty());
      }
      mStatus.setText(status);
      if (signalBars > 0) {
         mSignal.setText(withSignalBars("", signalBars));
         mSignal.setVisibility(View.VISIBLE);
      } else {
         mSignal.setVisibility(View.GONE);
      }

      final String favName = fav != null && fav.getName() != null ? fav.getName().trim() : "";
      final String logoName = LogoStore.resolve(getApplicationContext(), freq, livePs, favName);
      Fm2Util.bindAvatar(this, mAvatar, logoName, freq, R.drawable.fm2_bg_avatar);
      LogoStore.requestFor(getApplicationContext(), freq, livePs, favName, mLogoReady);
      mStationName.setText(ps.isEmpty() ? getString(R.string.fm2_unknown_station) : ps);
      mStationSub.setText(rt.isEmpty() ? getString(R.string.fm2_no_station_info) : rt);

      mPlayButton.setImageResource(on ? R.drawable.fm2_ic_pause : R.drawable.fm2_ic_play);
      mPlayButton.setEnabled(!mBusy);

      /* save */
      final boolean saved = fav != null;
      mSaveIcon.setImageResource(saved ? R.drawable.fm2_ic_star : R.drawable.fm2_ic_star_border);
      mSaveText.setText(saved ? R.string.fm2_saved : R.string.fm2_save);
      mSaveButton.setBackgroundResource(saved
            ? R.drawable.fm2_bg_outline_btn_active : R.drawable.fm2_bg_outline_btn);

      /* audio route */
      final boolean bluetooth = on && isBluetoothRoute();
      final boolean speaker = on && !bluetooth && isSpeakerOn();
      mRouteIcon.setImageResource(bluetooth ? R.drawable.fm2_ic_bluetooth
            : speaker ? R.drawable.fm2_ic_speaker : R.drawable.fm2_ic_headphones);
      mRouteText.setText(bluetooth ? R.string.fm2_bluetooth
            : speaker ? R.string.fm2_speaker : R.string.fm2_headset);
      mRouteButton.setBackgroundResource(speaker || bluetooth
            ? R.drawable.fm2_bg_outline_btn_active : R.drawable.fm2_bg_outline_btn);

      /* record */
      mRecordIcon.setImageResource(mRecording ? R.drawable.fm2_ic_stop : R.drawable.fm2_ic_record);
      mRecordButton.setEnabled(on);
      mRecordButton.setAlpha(on ? 1f : 0.5f);
      updateTimers();

      mFavContainerRefreshIfNeeded(freq);
      Fm2Util.publishFavCount(getApplicationContext(), favCount());
   }

   private int mFavBuiltFor = Integer.MIN_VALUE;
   private int mFavBuiltCount = -1;

   private void mFavContainerRefreshIfNeeded(int freq) {
      int count = favCount();
      if (mFavBuiltFor != freq || mFavBuiltCount != count) {
         mFavBuiltFor = freq;
         mFavBuiltCount = count;
         rebuildFavourites();
      }
   }

   private void updateTimers() {
      if (mRecordText == null) {
         return;
      }
      if (mRecording && mService != null) {
         long elapsed = 0;
         try {
            long start = mService.getRecordingStartTime();
            if (start > 0) {
               elapsed = Math.max(0, SystemClock.elapsedRealtime() - start);
            }
         } catch (RemoteException e) {
            Log.e(LOGTAG, "getRecordingStartTime failed", e);
         }
         long s = elapsed / 1000;
         mRecordText.setText(String.format(Locale.US, "%02d:%02d", s / 60, s % 60));
      } else {
         mRecordText.setText(R.string.fm2_record);
      }

      final long left = mSleepAtElapsed - SystemClock.elapsedRealtime();
      if (mSleepAtElapsed > 0 && left > 0) {
         long mins = (left + 59999) / 60000;
         mSleepLabel.setText(getString(R.string.fm2_sleep_minutes, (int) mins));
         mSleepLabel.setVisibility(View.VISIBLE);
      } else {
         mSleepAtElapsed = 0;
         mSleepLabel.setVisibility(View.GONE);
      }
   }

   /* ------------------------------------------------------------------ */
   /* Settings changes broadcast by Settings.java                        */
   /* ------------------------------------------------------------------ */

   private void registerFMSettingListener() {
      if (mFmSettingReceiver != null) {
         return;
      }
      mFmSettingReceiver = new BroadcastReceiver() {
         @Override
         public void onReceive(Context context, Intent intent) {
            if (!Settings.ACTION_FM_SETTING.equals(intent.getAction()) || mService == null) {
               return;
            }
            int state = intent.getIntExtra("state", 0);
            try {
               switch (state) {
                  case Settings.FM_BAND_CHANGED:
                  case Settings.FM_CHAN_SPACING_CHANGED:
                     mService.fmReconfigure();
                     mDial.setRange(FmSharedPreferences.getLowerLimit(),
                           FmSharedPreferences.getUpperLimit(),
                           Math.max(FmSharedPreferences.getFrequencyStepSize(), 50));
                     break;
                  case Settings.FM_AF_OPTION_CHANGED:
                     mService.enableAutoAF(FmSharedPreferences.getAutoAFSwitch());
                     break;
                  case Settings.FM_AUDIO_MODE_CHANGED:
                     mService.enableStereo(FmSharedPreferences.getAudioOutputMode());
                     break;
                  default:
                     break;
               }
            } catch (RemoteException e) {
               Log.e(LOGTAG, "applying setting failed", e);
            }
            refreshAll();
         }
      };
      IntentFilter filter = new IntentFilter();
      filter.addAction(Settings.ACTION_FM_SETTING);
      registerReceiver(mFmSettingReceiver, filter, Context.RECEIVER_EXPORTED);
   }
}
