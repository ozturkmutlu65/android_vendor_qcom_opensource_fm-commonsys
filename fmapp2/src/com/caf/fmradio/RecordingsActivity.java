package com.caf.fmradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Lists the recordings saved by the FM recorder, with inline playback. */
public class RecordingsActivity extends Activity {

    private static final String TAG = "FM2Recordings";

    private static class Rec {
        File file;
        String title;
        long modified;
        long durationMs;
    }

    private final List<Rec> mItems = new ArrayList<Rec>();
    private RecAdapter mAdapter;
    private MediaPlayer mPlayer;
    private int mPlayingIndex = -1;
    private TextView mEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.fm2_activity_recordings);
        findViewById(R.id.fm2_rec_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        mEmpty = (TextView) findViewById(R.id.fm2_rec_empty);
        ListView list = (ListView) findViewById(R.id.fm2_rec_list);
        mAdapter = new RecAdapter();
        list.setAdapter(mAdapter);
        list.setEmptyView(mEmpty);
        load();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopPlayback();
    }

    private File recordingsDir() {
        String sub = getResources().getString(R.string.def_fmRecord_savePath);
        if (sub == null || sub.isEmpty()) {
            sub = "/FMRecording";
        }
        return new File(Environment.getExternalStorageDirectory().toString() + sub);
    }

    private void load() {
        mItems.clear();
        File[] files = recordingsDir().listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile() || f.length() == 0) {
                    continue;
                }
                Rec r = new Rec();
                r.file = f;
                String n = f.getName();
                int dot = n.lastIndexOf('.');
                r.title = dot > 0 ? n.substring(0, dot) : n;
                r.modified = f.lastModified();
                r.durationMs = readDuration(f);
                mItems.add(r);
            }
        }
        Collections.sort(mItems, new Comparator<Rec>() {
            @Override
            public int compare(Rec a, Rec b) {
                return a.modified < b.modified ? 1 : (a.modified == b.modified ? 0 : -1);
            }
        });
        mAdapter.notifyDataSetChanged();
    }

    private long readDuration(File f) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(f.getAbsolutePath());
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try {
                mmr.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static String fmtDuration(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private void togglePlay(int index) {
        if (index == mPlayingIndex) {
            stopPlayback();
            return;
        }
        stopPlayback();
        try {
            mPlayer = new MediaPlayer();
            mPlayer.setDataSource(mItems.get(index).file.getAbsolutePath());
            mPlayer.prepare();
            mPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    stopPlayback();
                }
            });
            mPlayer.start();
            mPlayingIndex = index;
            mAdapter.notifyDataSetChanged();
        } catch (Exception e) {
            android.util.Log.e(TAG, "playback failed", e);
            stopPlayback();
            Toast.makeText(this, R.string.fm2_rec_play_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void stopPlayback() {
        if (mPlayer != null) {
            try {
                mPlayer.release();
            } catch (Exception ignored) {
            }
            mPlayer = null;
        }
        if (mPlayingIndex != -1) {
            mPlayingIndex = -1;
            if (mAdapter != null) {
                mAdapter.notifyDataSetChanged();
            }
        }
    }

    private Uri mediaUri(File f) {
        ContentResolver cr = getContentResolver();
        Cursor c = null;
        try {
            c = cr.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[] { MediaStore.Audio.Media._ID },
                    MediaStore.Audio.Media.DATA + "=?",
                    new String[] { f.getAbsolutePath() }, null);
            if (c != null && c.moveToFirst()) {
                return Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        String.valueOf(c.getLong(0)));
            }
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "media lookup failed", e);
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    private void share(Rec r) {
        Uri uri = mediaUri(r.file);
        if (uri == null) {
            Toast.makeText(this, R.string.fm2_rec_play_error, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("audio/*");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, getString(R.string.fm2_rec_share_title)));
    }

    private void confirmDelete(final Rec r) {
        new AlertDialog.Builder(this, R.style.FM2Dialog)
                .setMessage(R.string.fm2_rec_delete_q)
                .setNegativeButton(R.string.fm2_cancel, null)
                .setPositiveButton(R.string.fm2_rec_delete,
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                stopPlayback();
                                try {
                                    getContentResolver().delete(
                                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                            MediaStore.Audio.Media.DATA + "=?",
                                            new String[] { r.file.getAbsolutePath() });
                                } catch (RuntimeException ignored) {
                                }
                                r.file.delete();
                                Toast.makeText(RecordingsActivity.this, R.string.fm2_rec_deleted,
                                        Toast.LENGTH_SHORT).show();
                                load();
                            }
                        })
                .show();
    }

    private class RecAdapter extends BaseAdapter {
        private final SimpleDateFormat mFmt = new SimpleDateFormat("d MMM, HH:mm",
                Locale.getDefault());

        @Override
        public int getCount() {
            return mItems.size();
        }

        @Override
        public Object getItem(int position) {
            return mItems.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(RecordingsActivity.this)
                        .inflate(R.layout.fm2_item_recording, parent, false);
            }
            final Rec r = mItems.get(position);
            ((TextView) v.findViewById(R.id.fm2_rec_title)).setText(r.title);
            ((TextView) v.findViewById(R.id.fm2_rec_sub)).setText(
                    mFmt.format(new Date(r.modified)) + " · " + fmtDuration(r.durationMs));
            ImageButton play = (ImageButton) v.findViewById(R.id.fm2_rec_play);
            play.setImageResource(position == mPlayingIndex
                    ? R.drawable.fm2_ic_stop : R.drawable.fm2_ic_play);
            play.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    togglePlay(position);
                }
            });
            final View more = v.findViewById(R.id.fm2_rec_more);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    PopupMenu pm = new PopupMenu(RecordingsActivity.this, more);
                    pm.getMenu().add(0, 1, 0, R.string.fm2_rec_share);
                    pm.getMenu().add(0, 2, 1, R.string.fm2_rec_delete);
                    pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
                        @Override
                        public boolean onMenuItemClick(android.view.MenuItem item) {
                            if (item.getItemId() == 1) {
                                share(r);
                            } else {
                                confirmDelete(r);
                            }
                            return true;
                        }
                    });
                    pm.show();
                }
            });
            return v;
        }
    }
}
