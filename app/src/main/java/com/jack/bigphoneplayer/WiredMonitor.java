package com.jack.bigphoneplayer;

import android.content.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import java.util.*;

/** Lives with the notification listener, independent of the displayed source. */
final class WiredMonitor {
    static final String TEMP = "wired_pause", STRICT = "speaker_guard";
    private final Context context;
    private final AudioManager audio;
    private final Handler main;
    private final SharedPreferences prefs;
    private final WiredGuard guard = new WiredGuard();
    private final Map<MediaSession.Token, Watch> watches = new HashMap<>();
    private final Map<Integer,Integer> outputs = new HashMap<>();
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private boolean running, recording, testing;
    private long start;
    private final Runnable timeout = this::stopRecording;
    private int microphone = -1;

    WiredMonitor(Context context, Handler main, SharedPreferences prefs) {
        this.context = context;
        this.main = main;
        this.prefs = prefs;
        audio = context.getSystemService(AudioManager.class);
        configure();
    }

    boolean enabled(String key) { return prefs.getBoolean(key, true); }
    void setting(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
        configure();
        log(key + "=" + value);
    }
    private void configure() { guard.configure(enabled(TEMP), enabled(STRICT), testing); }

    private static long now() { return SystemClock.elapsedRealtime(); }
    boolean recording() { return recording; }
    boolean testing() { return testing; }
    void record(boolean bypass) {
        events.clear();
        start = now();
        recording = true;
        testing = bypass;
        main.removeCallbacks(timeout);
        if (testing) main.postDelayed(timeout,120000);
        configure();
        log((testing ? "TEST • guards OFF" : "LIVE") + " listener=" + running);
        log("wired=" + wired() + " mic=" + microphone + " timer=" + enabled(TEMP) + " strict=" + enabled(STRICT));
        for (Watch w : watches.values()) log(w.name + " " + stateName(w.player.getPlaybackState()));
    }
    void stopRecording() {
        main.removeCallbacks(timeout);
        log("End • normal settings restored");
        recording = testing = false;
        configure();
    }
    private void log(String message) {
        if (!recording) return;
        if (events.size() >= 160) events.removeFirst();
        events.addLast("+" + (now() - start) + " ms  " + message);
    }
    String report() {
        return events.isEmpty() ? "No events recorded." : String.join("\n", events);
    }

    void connect() {
        if (running) return;
        running = true;
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            if (jack(d)) outputs.put(d.getId(), d.getType());
        audio.registerAudioDeviceCallback(devices, main);
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        filter.addAction(AudioManager.ACTION_HEADSET_PLUG);
        // Both are protected system broadcasts.
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver, filter);
        log("Listener connected wired=" + wired());
    }

    void disconnect() {
        if (!running) return;
        running = false;
        context.unregisterReceiver(receiver);
        audio.unregisterAudioDeviceCallback(devices);
        for (Watch w : watches.values()) w.detach();
        watches.clear();
        outputs.clear();
        microphone = -1;
        log("Listener disconnected");
        if (testing) stopRecording();
    }

    void sessions(List<MediaController> sessions) {
        if (!running) return;
        Set<MediaSession.Token> seen = new HashSet<>();
        for (MediaController c : sessions) {
            MediaSession.Token id = c.getSessionToken();
            seen.add(id);
            if (watches.containsKey(id)) continue;
            Watch watch = new Watch(c);
            watches.put(id, watch);
            c.registerCallback(watch, main);
            watch.onPlaybackStateChanged(c.getPlaybackState());
        }
        Iterator<Watch> it = watches.values().iterator();
        while (it.hasNext()) {
            Watch w = it.next();
            if (!seen.contains(w.player.getSessionToken())) {
                w.detach();
                it.remove();
            }
        }
    }

    void command(String app, String action) {
        log(app + " BPP " + action);
        if ("Play".equals(action)) guard.explicitPlay(app);
    }

    private boolean wired() { return !outputs.isEmpty(); }
    private static boolean jack(AudioDeviceInfo d) {
        int type = d.getType();
        return d.isSink() && (type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_LINE_ANALOG);
    }
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            if (!running) return;
            for (AudioDeviceInfo d : added) {
                if (!jack(d) || outputs.containsKey(d.getId())) continue;
                boolean changed = wired();
                outputs.put(d.getId(), d.getType());
                log("Jack added type=" + d.getType());
                if (changed) lost("Jack changed");
                else guard.reconnect(now());
            }
        }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            if (!running) return;
            for (AudioDeviceInfo d : removed)
                if (outputs.remove(d.getId()) != null) lost("Jack removed type=" + d.getType());
        }
    };
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context sender, Intent intent) {
            if (!running) return;
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                if (wired()) lost("Noisy warning");
                else log("Noisy warning without jack");
            } else if (AudioManager.ACTION_HEADSET_PLUG.equals(intent.getAction())) {
                int state = intent.getIntExtra("state", -1);
                int mic = intent.getIntExtra("microphone", -1);
                log("Plug=" + state + " mic=" + mic);
                if (!isInitialStickyBroadcast()) {
                    if (state == 0 && wired()) lost("Plug out");
                    if (state == 1 && microphone >= 0 && microphone != mic) lost("Mic changed");
                    if (state == 1) guard.reconnect(now());
                }
                microphone = state == 1 ? mic : -1;
            }
        }
    };

    private void lost(String reason) {
        log(reason);
        long time = now();
        Set<String> active = new HashSet<>();
        for (Watch w : watches.values()) {
            if (w.local() && (w.active || audible(w.player.getPlaybackState()) || time - w.lastActive <= WiredGuard.DEBOUNCE))
                active.add(w.name);
        }
        guard.lost(time, active);
        for (Watch w : watches.values()) w.enforce(w.player.getPlaybackState());
    }

    private static String stateName(PlaybackState s) {
        if (s == null) return "unknown";
        switch (s.getState()) {
            case PlaybackState.STATE_PLAYING: return "playing";
            case PlaybackState.STATE_PAUSED: return "paused";
            case PlaybackState.STATE_BUFFERING: return "buffering";
            case PlaybackState.STATE_STOPPED: return "stopped";
            default: return "state " + s.getState();
        }
    }
    private static boolean audible(PlaybackState s) {
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING ||
            s.getState() == PlaybackState.STATE_BUFFERING);
    }

    private final class Watch extends MediaController.Callback {
        final MediaController player;
        final String name;
        boolean active;
        long lastActive = -10000, sent = -10000;
        final Runnable retry = () -> checkAgain();
        Watch(MediaController player) { this.player = player; name = player.getPackageName(); }
        boolean local() {
            MediaController.PlaybackInfo info = player.getPlaybackInfo();
            return info != null && info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL;
        }
        void detach() {
            main.removeCallbacks(retry);
            player.unregisterCallback(this);
        }
        @Override public void onPlaybackStateChanged(PlaybackState state) {
            if (watches.get(player.getSessionToken()) != this) return;
            log(name + " " + stateName(state));
            if (active && !audible(state)) lastActive = now();
            active = audible(state);
            if (!active) {
                main.removeCallbacks(retry);
                sent = -10000;
            } else enforce(state);
        }
        void checkAgain() { enforce(player.getPlaybackState()); }
        void enforce(PlaybackState state) {
            if (!audible(state) || !local() || !guard.blocks(name, now(), wired())) return;
            if ((state.getActions() & PlaybackState.ACTION_PAUSE) == 0) {
                log(name + " Pause unsupported");
                return;
            }
            // Coalesce duplicate route callbacks without dropping a new resume.
            if (now() - sent < 100) {
                main.removeCallbacks(retry);
                main.postDelayed(retry, 100);
                return;
            }
            sent = now();
            try {
                player.getTransportControls().pause();
                log(name + " sent Pause");
            } catch (RuntimeException e) { log(name + " Pause failed"); }
        }
    }
}
