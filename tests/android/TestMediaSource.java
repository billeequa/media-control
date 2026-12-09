package com.jack.bigphoneplayer.uitest;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;

public final class TestMediaSource extends BroadcastReceiver {
    static final String PLAYING_TRACK = "Playing test track";
    static final String PAUSED_TRACK = "Paused test track";
    private static MediaSession source;

    static MediaSession create(Context context, String title, int state) {
        MediaSession session = new MediaSession(context, title);
        session.setMetadata(new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title).build());
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { recordCommand(PlaybackState.STATE_PLAYING); }
            @Override public void onPause() { recordCommand(PlaybackState.STATE_PAUSED); }

            private void recordCommand(int state) {
                Bundle extras = new Bundle();
                extras.putBoolean("transport_command_received", true);
                session.setExtras(extras);
                setState(session, state);
            }
        });
        setState(session, state);
        session.setActive(true);
        return session;
    }

    private static void setState(MediaSession session, int state) {
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE)
            .setState(state, 0, state == PlaybackState.STATE_PLAYING ? 1 : 0).build());
    }

    @Override public void onReceive(Context context, Intent intent) {
        int state = intent.getIntExtra("state", PlaybackState.STATE_NONE);
        if (state == PlaybackState.STATE_NONE) {
            if (source != null) source.release();
            source = null;
        } else if (source == null) {
            source = create(context, PLAYING_TRACK, state);
        } else {
            setState(source, state);
        }
    }
}
