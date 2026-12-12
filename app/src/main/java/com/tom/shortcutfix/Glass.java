package com.tom.shortcutfix;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import android.graphics.RectF;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;

import de.robv.android.xposed.XposedBridge;

/**
 * Our own "glass digits": a blurred copy of the lock screen wallpaper drawn only inside the
 * digit outline, plus a light white tint. Used because One UI 8.0's blur cannot be shaped.
 */
final class Glass {
    private static final String TAG = "[ShortcutFix] ";
    private static final int SHRINK = 8;           // blurred copy is screen size / 8
    private static final int BLUR_RADIUS = 4;      // box blur radius on the small copy
    private static final int BLUR_PASSES = 3;
    // ---- look: tweak these numbers ----
    private static final int TINT_ALPHA = 28;      // white overlay inside the digits (0-255); lower = more see-through
    private static final int BLUR_ALPHA_PCT = 70;  // how strongly the blurred wallpaper shows (0-100); lower = more see-through
    private static final float BRIGHTNESS = 1.04f; // 1.0 = unchanged
    private static final float BRIGHT_ADD = 4f;    // extra brightness (0-255 scale)
    private static final float SATURATION = 1.1f;  // 1.0 = unchanged

    private static Bitmap cached;
    private static int cachedId = -1;
    private static int cachedWhich = -1;
    private static int cachedW, cachedH, cachedRadius = -1;

    private Glass() {}

    private static final HashMap<Class<?>, Method> PATH_METHODS = new HashMap<>();
    private static final HashSet<Class<?>> NO_PATH_METHOD = new HashSet<>();

    /** The plugin's text views expose getPathForBlur(); other views return null here. */
    static Method pathMethod(Class<?> c) {
        Method m = PATH_METHODS.get(c);
        if (m != null) return m;
        if (NO_PATH_METHOD.contains(c)) return null;
        try {
            m = c.getMethod("getPathForBlur");
            m.setAccessible(true);
            PATH_METHODS.put(c, m);
            return m;
        } catch (Throwable t) {
            NO_PATH_METHOD.add(c);
            return null;
        }
    }

    /** Blurred, screen-sized (shrunk) copy of the lock screen wallpaper, or null on failure. */
    static int radiusFor(int strength) {
        return 1 + Math.round(Math.max(0, Math.min(100, strength)) * 11f / 100f);
    }

    private static String cachedKey = "";

    static synchronized Bitmap blurredWallpaper(Context ctx, int radius) {
        try {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int sw = Math.max(1, dm.widthPixels / SHRINK);
            int sh = Math.max(1, dm.heightPixels / SHRINK);
            WallpaperManager wm = WallpaperManager.getInstance(ctx);

            boolean custom = Config.bool(Defaults.CUSTOM_WALL, false);
            int ver = Config.num(Defaults.CUSTOM_WALL_VER, 0);
            int lockId = wm.getWallpaperId(WallpaperManager.FLAG_LOCK);
            int sysId = wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
            String key = (custom ? "c" + ver : "a" + lockId + ":" + sysId) + ":" + sw + "x" + sh + ":" + radius;
            if (cached != null && key.equals(cachedKey)) return cached;

            ParcelFileDescriptor pfd = null;
            String source = "";
            if (custom) {
                try {
                    pfd = ctx.getContentResolver().openFileDescriptor(
                            Uri.parse("content://com.tom.shortcutfix.settings/wallpaper"), "r");
                    source = "picked image";
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "glass: picked image unavailable: " + t);
                }
            }
            if (pfd == null) {
                if (lockId > 0) {
                    pfd = wm.getWallpaperFile(WallpaperManager.FLAG_LOCK);
                    source = "lock wallpaper";
                    if (pfd == null) {
                        XposedBridge.log(TAG + "glass: lock wallpaper file unreadable (id " + lockId
                                + "), using home wallpaper - pick an image in the app for a match");
                    }
                }
                if (pfd == null) {
                    pfd = wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM);
                    source = "home wallpaper";
                }
            }
            if (pfd == null) {
                XposedBridge.log(TAG + "glass: no wallpaper file");
                return null;
            }

            Bitmap src;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor(), null, o);
                int sample = 1;
                while (o.outWidth / (sample * 2) >= sw * 2 && o.outHeight / (sample * 2) >= sh * 2) {
                    sample *= 2;
                }
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                src = BitmapFactory.decodeFileDescriptor(pfd.getFileDescriptor(), null, o2);
            } finally {
                try { pfd.close(); } catch (Throwable ignored) { }
            }
            if (src == null) {
                XposedBridge.log(TAG + "glass: wallpaper decode failed");
                return null;
            }

            // Centre-crop the image to the screen shape, scaled down to the small size.
            Bitmap small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            float scale = Math.max((float) sw / src.getWidth(), (float) sh / src.getHeight());
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postTranslate((sw - src.getWidth() * scale) / 2f, (sh - src.getHeight() * scale) / 2f);
            Canvas c = new Canvas(small);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(src, m, p);
            src.recycle();

            int[] px = new int[sw * sh];
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            for (int i = 0; i < BLUR_PASSES; i++) {
                px = boxBlur(px, sw, sh, radius, true);
                px = boxBlur(px, sw, sh, radius, false);
            }
            small.setPixels(px, 0, sw, 0, 0, sw, sh);

            cached = small;
            cachedKey = key;
            XposedBridge.log(TAG + "glass: blurred wallpaper ready " + sw + "x" + sh + " from " + source);
            return small;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "glass: wallpaper failed: " + t);
            return null;
        }
    }

    private static int[] boxBlur(int[] in, int w, int h, int r, boolean horizontal) {
        int[] out = new int[in.length];
        int n = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = 0, rr = 0, g = 0, b = 0;
                for (int k = -r; k <= r; k++) {
                    int xx = horizontal ? Math.min(w - 1, Math.max(0, x + k)) : x;
                    int yy = horizontal ? y : Math.min(h - 1, Math.max(0, y + k));
                    int v = in[yy * w + xx];
                    a += (v >>> 24) & 0xFF;
                    rr += (v >> 16) & 0xFF;
                    g += (v >> 8) & 0xFF;
                    b += v & 0xFF;
                }
                out[y * w + x] = ((a / n) << 24) | ((rr / n) << 16) | ((g / n) << 8) | (b / n);
            }
        }
        return out;
    }

    /** Draws the blurred wallpaper clipped to the digit path, in screen-aligned coordinates. */
    static final class GlassDrawable extends Drawable {
        private final WeakReference<View> view;
        private Bitmap blurred;
        private final int screenW, screenH;
        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] loc = new int[2];
        private final Rect dst = new Rect();
        private Path path;
        private int alpha = 255;
        private int tintAlpha = Defaults.D_TINT;
        private int glassAlphaPct = Defaults.D_GLASS_ALPHA;
        private int outlineAlpha = Defaults.D_OUTLINE;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] cLoc = new int[2];
        private final int[] tLoc = new int[2];
        private Path livePath;
        private long lastSig;
        private final ViewTreeObserver.OnPreDrawListener preDraw = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                refresh();
                return true;
            }
        };

        GlassDrawable(View v, Bitmap blurred, Path path) {
            this.view = new WeakReference<>(v);
            this.blurred = blurred;
            DisplayMetrics dm = v.getContext().getResources().getDisplayMetrics();
            this.screenW = dm.widthPixels;
            this.screenH = dm.heightPixels;
            this.path = path;
            tint.setColor(0xFFFFFFFF);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2f);
            stroke.setColor(0xFFFFFFFF);
            try {
                v.getViewTreeObserver().addOnPreDrawListener(preDraw);
            } catch (Throwable ignored) { }
            refresh();
        }

        /** Stop following the clock (call before the drawable is dropped). */
        void release() {
            View v = view.get();
            if (v != null) {
                try {
                    ViewTreeObserver o = v.getViewTreeObserver();
                    if (o.isAlive()) o.removeOnPreDrawListener(preDraw);
                } catch (Throwable ignored) { }
            }
        }

        /** Rebuild the digit outline from the clock's own text views, at their current positions. */
        private void refresh() {
            View c = view.get();
            if (c == null) return;
            ViewParent par = c.getParent();
            if (!(par instanceof ViewGroup) || !((ViewGroup) par).isShown()) return;
            Path out = new Path();
            ViewGroup root = (ViewGroup) par;
            Matrix inv = new Matrix();
            if (!chain(c, root).invert(inv)) inv = new Matrix();
            long sig = collect(root, c, root, inv, out);
            if (out.isEmpty()) return;
            livePath = out;
            if (sig != lastSig) {
                lastSig = sig;
                invalidateSelf();
            }
        }

        /** Transform taking v's local coordinates into root's local coordinates (position, scale, translation). */
        private static Matrix chain(View v, View root) {
            Matrix m = new Matrix();
            View cur = v;
            while (cur != null && cur != root) {
                m.postConcat(cur.getMatrix());
                ViewParent p = cur.getParent();
                float sx = 0f, sy = 0f;
                if (p instanceof View) {
                    sx = ((View) p).getScrollX();
                    sy = ((View) p).getScrollY();
                }
                m.postTranslate(cur.getLeft() - sx, cur.getTop() - sy);
                cur = (p instanceof View) ? (View) p : null;
            }
            return m;
        }

        /** Adds every digit/date outline, mapped into our container's local coordinates. */
        private long collect(View v, View container, ViewGroup root, Matrix inv, Path out) {
            if (v == container || v.getVisibility() != View.VISIBLE) return 0;
            long sig = 0;
            Method m = pathMethod(v.getClass());
            if (m != null) {
                try {
                    Path p = (Path) m.invoke(v);
                    if (p != null && !p.isEmpty()) {
                        Matrix t = chain(v, root);
                        t.postConcat(inv);
                        out.addPath(p, t);
                        float[] vals = new float[9];
                        t.getValues(vals);
                        for (float f : vals) sig = sig * 31 + Float.floatToIntBits(f);
                        RectF b = new RectF();
                        p.computeBounds(b, true);
                        sig = sig * 31 + Float.floatToIntBits(b.width()) + Float.floatToIntBits(b.height());
                        if (v instanceof TextView) sig = sig * 31 + ((TextView) v).getText().toString().hashCode();
                    }
                } catch (Throwable ignored) { }
            } else if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) {
                    sig = sig * 31 + collect(g.getChildAt(i), container, root, inv, out);
                }
            }
            return sig;
        }

        /** Apply look settings: tint 0-255, glass opacity %, brightness, saturation %. */
        void style(Bitmap bm, int tintAlpha, int glassAlphaPct, int brightness, int saturationPct, int outline) {
            this.outlineAlpha = outline;
            this.blurred = bm;
            this.tintAlpha = tintAlpha;
            this.glassAlphaPct = glassAlphaPct;
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(Math.max(0, saturationPct) / 100f);
            ColorMatrix bright = new ColorMatrix(new float[] {
                    1, 0, 0, 0, brightness,
                    0, 1, 0, 0, brightness,
                    0, 0, 1, 0, brightness,
                    0, 0, 0, 1, 0});
            cm.postConcat(bright);
            bmpPaint.setColorFilter(new ColorMatrixColorFilter(cm));
            invalidateSelf();
        }

        void setPath(Path p) {
            this.path = p;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            View v = view.get();
            Path p = livePath != null ? livePath : path;
            if (v == null || p == null || blurred == null) return;
            int w = v.getWidth(), h = v.getHeight();
            if (w >= screenW * 0.8f && h >= screenH * 0.8f) {
                // container covers the whole wallpaper area (also true in the scaled editor preview)
                dst.set(0, 0, w, h);
            } else {
                v.getLocationOnScreen(loc);
                dst.set(-loc[0], -loc[1], screenW - loc[0], screenH - loc[1]);
            }
            bmpPaint.setAlpha(alpha * glassAlphaPct / 100);
            tint.setAlpha(tintAlpha * alpha / 255);
            canvas.save();
            canvas.clipPath(p);
            canvas.drawBitmap(blurred, null, dst, bmpPaint);
            canvas.drawPath(p, tint);
            canvas.restore();
            if (outlineAlpha > 0) {
                stroke.setAlpha(outlineAlpha * alpha / 255);
                canvas.drawPath(p, stroke);
            }
        }

        @Override public void setAlpha(int a) { alpha = a; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
