package com.tom.shortcutfix;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Map;

/** Lets the hooked System UI process read the module's settings. */
public class SettingsProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        try {
            SharedPreferences sp = getContext().createDeviceProtectedStorageContext()
                    .getSharedPreferences(Defaults.PREFS, 0);
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                if (v instanceof Boolean) out.putBoolean(e.getKey(), (Boolean) v);
                else if (v instanceof Integer) out.putInt(e.getKey(), (Integer) v);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static File wallpaperFile(android.content.Context c) {
        return new File(c.createDeviceProtectedStorageContext().getFilesDir(), "glass_wallpaper.img");
    }

    private boolean callerAllowed() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) return true;
        String[] pk = getContext().getPackageManager().getPackagesForUid(uid);
        if (pk != null) {
            for (String s : pk) {
                if ("com.android.systemui".equals(s) || "com.samsung.android.app.dressroom".equals(s)) return true;
            }
        }
        return false;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!callerAllowed()) throw new FileNotFoundException("not allowed");
        File f = wallpaperFile(getContext());
        if (!f.exists()) throw new FileNotFoundException("no picked image");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
