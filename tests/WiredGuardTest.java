package com.jack.bigphoneplayer;

import java.util.Set;

public class WiredGuardTest {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
    public static void main(String[] args) {
        WiredGuard g = new WiredGuard();
        Set<String> playing = Set.of("music");
        g.configure(true, true, false);
        g.reconnect(0);
        check(!g.blocks("music", 1, true));
        g.lost(10, playing);
        check(g.blocks("music", 10, true)); // early warning, before removal
        check(!g.blocks("other", 11, false));
        g.reconnect(2000);
        check(g.blocks("music", 16999, true));
        check(g.blocks("music", 90000, false));
        g.explicitPlay("music");
        check(!g.blocks("music", 90001, false));
        g.configure(true, false, false);
        g.lost(100000, playing);
        g.lost(102000, Set.of());
        check(g.blocks("music", 116999, false));
        check(!g.blocks("music", 117000, false));
        g.configure(false, true, false);
        g.lost(120000, playing);
        g.reconnect(120010);
        check(g.blocks("music", 123009, true));
        check(!g.blocks("music", 123010, true));
        g.lost(130000, playing);
        check(g.blocks("music", 600000, false));
        g.reconnect(601000);
        check(g.blocks("music", 601001, true));
        g.configure(true, true, true);
        g.lost(610000, playing);
        check(!g.blocks("music", 610001, false));
        g.configure(true, true, false);
        check(!g.blocks("music", 610002, false));
        g.lost(620000, playing);
        check(g.blocks("music", 620001, false));
        g.configure(false, false, false);
        g.lost(630000, playing);
        check(!g.blocks("music", 630001, false));
        System.out.println("Wired guard tests passed");
    }
}
