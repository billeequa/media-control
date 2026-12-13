package com.jack.bigphoneplayer;

import java.util.HashSet;
import java.util.Set;

/** Main-thread policy. Times are monotonic milliseconds. Never generates Play. */
final class WiredGuard {
    static final long DEBOUNCE = 3000, WINDOW = 15000;
    private final Set<String> targets = new HashSet<>();
    private long edge;
    private boolean temporary, strict, testing;

    void configure(boolean temporary, boolean strict, boolean testing) {
        this.temporary = temporary;
        this.strict = strict;
        this.testing = testing;
        if (testing || (!temporary && !strict)) targets.clear();
    }

    private void expire(long now) {
        if (!strict && now - edge >= WINDOW) targets.clear();
    }

    void lost(long now, Set<String> active) {
        if (testing || (!temporary && !strict)) return;
        expire(now);
        targets.addAll(active);
        edge = now;
    }

    void reconnect(long now) {
        expire(now);
        if (!targets.isEmpty()) edge = now;
    }

    boolean blocks(String app, long now, boolean wired) {
        expire(now);
        if (!targets.contains(app)) return false;
        long elapsed = now - edge;
        if (elapsed < DEBOUNCE || (temporary && elapsed < WINDOW)) return true;
        if (strict && !wired) return true;
        // A fresh playback attempt after a stable wired reconnection is allowed.
        targets.remove(app);
        return false;
    }

    void explicitPlay(String app) { targets.remove(app); }
}
