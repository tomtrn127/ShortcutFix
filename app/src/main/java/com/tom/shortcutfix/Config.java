package com.tom.shortcutfix;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Hook-side reader for the module app's settings (through its content provider).
 * Never blocks the caller: it returns the last known values and refreshes in the background.
 */
final class Config {
    private static final Uri URI = Uri.parse("content://com.tom.shortcutfix.settings");
    private static final long TTL_MS = 2000;

    private static volatile Bundle cache = new Bundle();
    private static volatile long cacheTime = 0;
    private static volatile boolean refreshing = false;

    private Config() {}

    private static Context appContext() {
        try {
            return (Context) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Start loading settings (and warm the wallpaper blur) without waiting for anyone. */
    static void prefetch() {
        refreshAsync();
    }

    private static void refreshAsync() {
        if (refreshing) return;
        refreshing = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context c = null;
                    for (int i = 0; i < 100 && c == null; i++) {   // up to ~20 s for the app to exist
                        c = appContext();
                        if (c == null) {
                            try { Thread.sleep(200); } catch (InterruptedException ignored) { }
                        }
                    }
                    if (c == null) return;
                    Bundle b = c.getContentResolver().call(URI, "get", null, null);
                    if (b != null) cache = b;
                    cacheTime = SystemClock.uptimeMillis();
                    // warm the blurred wallpaper so the first wake does not have to build it
                    try {
                        Glass.blurredWallpaper(c, Glass.radiusFor(num(Defaults.BLUR, Defaults.D_BLUR)));
                    } catch (Throwable ignored) { }
                } catch (Throwable t) {
                    XposedBridge.log("[ShortcutFix] settings read failed: " + t);
                    cacheTime = SystemClock.uptimeMillis();
                } finally {
                    refreshing = false;
                }
            }
        }, "ShortcutFix-config").start();
    }

    private static Bundle load() {
        if (SystemClock.uptimeMillis() - cacheTime > TTL_MS) refreshAsync();
        return cache;
    }

    static boolean bool(String key, boolean def) {
        try { return load().getBoolean(key, def); } catch (Throwable t) { return def; }
    }

    static int num(String key, int def) {
        try { return load().getInt(key, def); } catch (Throwable t) { return def; }
    }
}
