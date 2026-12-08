package com.tom.shortcutfix;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** Hook-side reader for the module app's settings (through its content provider). */
final class Config {
    private static final Uri URI = Uri.parse("content://com.tom.shortcutfix.settings");
    private static Bundle cache;
    private static long cacheTime;

    private Config() {}

    private static synchronized Bundle load() {
        long now = SystemClock.uptimeMillis();
        if (cache != null && now - cacheTime < 2000) return cache;
        Bundle b = null;
        try {
            Context c = (Context) XposedHelpers.callStaticMethod(
                    XposedHelpers.findClass("android.app.ActivityThread", null), "currentApplication");
            if (c != null) b = c.getContentResolver().call(URI, "get", null, null);
        } catch (Throwable t) {
            XposedBridge.log("[ShortcutFix] settings read failed: " + t);
        }
        if (b == null) b = new Bundle();
        cache = b;
        cacheTime = now;
        return b;
    }

    static boolean bool(String key, boolean def) {
        try { return load().getBoolean(key, def); } catch (Throwable t) { return def; }
    }

    static int num(String key, int def) {
        try { return load().getInt(key, def); } catch (Throwable t) { return def; }
    }
}
