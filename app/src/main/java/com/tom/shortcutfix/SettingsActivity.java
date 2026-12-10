package com.tom.shortcutfix;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class SettingsActivity extends Activity {
    private static final int REQ_PICK = 42;
    private SharedPreferences sp;
    private TextView wallStatus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sp = createDeviceProtectedStorageContext().getSharedPreferences(Defaults.PREFS, MODE_PRIVATE);

        int pad = dp(16);
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);
        sv.addView(root);

        root.addView(title("Shortcut Fix"));
        root.addView(note("Build: " + Defaults.BUILD));
        root.addView(note("Changes apply the next time the lock screen clock redraws "
                + "(lock and wake the phone). Hook switches below need a System UI restart."));

        root.addView(header("Clock glass"));
        addSwitch(root, "Draw our own glass digits (off = Samsung blur rectangle)",
                Defaults.GLASS_ENABLED, Defaults.D_GLASS_ENABLED);
        addSlider(root, "Blur strength", Defaults.BLUR, 0, 100, Defaults.D_BLUR, "");
        addSlider(root, "Glass opacity", Defaults.GLASS_ALPHA, 0, 100, Defaults.D_GLASS_ALPHA, " %");
        addSlider(root, "White tint", Defaults.TINT, 0, 255, Defaults.D_TINT, "");
        addSlider(root, "Brightness", Defaults.BRIGHTNESS, -80, 80, Defaults.D_BRIGHTNESS, "");
        addSlider(root, "Saturation", Defaults.SATURATION, 0, 200, Defaults.D_SATURATION, " %");
        addSlider(root, "Edge outline", Defaults.OUTLINE, 0, 255, Defaults.D_OUTLINE, "");

        root.addView(header("Wallpaper behind the clock"));
        root.addView(note("The glass blurs a copy of your wallpaper. If the lock wallpaper can't be read "
                + "automatically (the log says so), pick the same image here."));
        wallStatus = new TextView(this);
        wallStatus.setPadding(0, dp(8), 0, dp(4));
        root.addView(wallStatus);
        Button pick = new Button(this);
        pick.setText("Choose lock screen image");
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                startActivityForResult(i, REQ_PICK);
            }
        });
        root.addView(pick);
        Button auto = new Button(this);
        auto.setText("Use automatic (system wallpaper)");
        auto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putBoolean(Defaults.CUSTOM_WALL, false).apply();
                updateWallStatus();
            }
        });
        root.addView(auto);
        updateWallStatus();

        root.addView(header("Fixes (restart System UI after changing)"));
        addSwitch(root, "Lock screen shortcut fix", Defaults.SHORTCUT_FIX, Defaults.D_SHORTCUT_FIX);
        addSwitch(root, "Clock blur: ignore stuck shade flag", Defaults.SHADE_FIX, Defaults.D_SHADE_FIX);
        addSwitch(root, "Clock blur: create missing container", Defaults.CONTAINER, Defaults.D_CONTAINER);

        Button restart = new Button(this);
        restart.setText("Restart System UI (needs root)");
        restart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restartSystemUi(); }
        });
        root.addView(restart);

        Button reset = new Button(this);
        reset.setText("Reset to defaults");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().clear().apply();
                recreate();
            }
        });
        root.addView(reset);

        setContentView(sv);
    }

    private void updateWallStatus() {
        wallStatus.setText(sp.getBoolean(Defaults.CUSTOM_WALL, false)
                ? "Using the image you picked" : "Using the system wallpaper (automatic)");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            Uri uri = data.getData();
            File out = SettingsProvider.wallpaperFile(createDeviceProtectedStorageContext());
            InputStream in = getContentResolver().openInputStream(uri);
            OutputStream os = new FileOutputStream(out);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            os.close();
            in.close();
            sp.edit().putBoolean(Defaults.CUSTOM_WALL, true)
                    .putInt(Defaults.CUSTOM_WALL_VER, (int) (System.currentTimeMillis() / 1000)).apply();
            updateWallStatus();
            Toast.makeText(this, "Image saved. Lock and wake the phone.", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Could not save image: " + t, Toast.LENGTH_LONG).show();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(24);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView header(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(18);
        t.setPadding(0, dp(20), 0, dp(6));
        return t;
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setAlpha(0.7f);
        return t;
    }

    private void addSwitch(LinearLayout parent, String label, final String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setPadding(0, dp(8), 0, dp(8));
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                sp.edit().putBoolean(key, on).apply();
            }
        });
        parent.addView(sw);
    }

    private void addSlider(LinearLayout parent, final String label, final String key,
                           final int min, int max, int def, final String unit) {
        final TextView tv = new TextView(this);
        int cur = sp.getInt(key, def);
        tv.setText(label + ": " + cur + unit);
        tv.setPadding(0, dp(10), 0, 0);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(cur - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) {
                tv.setText(label + ": " + (v + min) + unit);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) {
                sp.edit().putInt(key, s.getProgress() + min).apply();
            }
        });
        parent.addView(tv);
        parent.addView(sb);
    }

    private void restartSystemUi() {
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try {
                    Process p = Runtime.getRuntime().exec(new String[] {"su", "-c", "pkill -f com.android.systemui"});
                    p.waitFor();
                    ok = true;
                } catch (Throwable ignored) { }
                final boolean done = ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(SettingsActivity.this,
                                done ? "System UI restarting..." : "Root not available; reboot instead",
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }
}
