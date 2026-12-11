package com.tom.shortcutfix;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import org.json.JSONObject;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Fixes for One UI 8.5 AODService running as a plugin inside One UI 8.0 SystemUI.
 *
 * 1) Shortcuts: JSON setting -> legacy "1;comp;1;comp;" format (SettingsHelper.getShortcutAppList).
 * 2) Shade flag: FaceWidgetViewModel$4.onShadeExpandedChanged forced false (blur was blocked by it).
 * 3) Blur container: create the missing "lock_clock_blur" view in the clock's root.
 * 4) Blur clip (experimental): One UI 8.0 lacks SemBlurInfo.Builder.setBackgroundClipPath, so the
 *    plugin's text outline is captured from aod.r60.a(Builder, Path) and applied to the container
 *    as a clip outline, so the blur only shows through the digits.
 */
public class Hook implements IXposedHookLoadPackage {
    private static final String TAG = "[ShortcutFix] ";
    private static final String SHADE_CLASS = "com.samsung.android.app.facewidget.FaceWidgetViewModel$4";
    private static final String CLIP_CLASS = "aod.r60"; // obfuscated name, specific to this AODService build

    private static final boolean ENABLE_BLUR_CONTAINER = true;
    private static final boolean ENABLE_CLIP_EXPERIMENT = true;
    // 8.0 builder has setBackgroundClipRect(int,int,int,int) and setBitmap(Bitmap) instead of a path clip.
    private static final boolean ENABLE_RECT_CLIP = true;   // limit blur to the clock's bounding box
    private static final boolean ENABLE_BITMAP_MASK = false; // DO NOT ENABLE: setBitmap is the blur SOURCE image (BLUR_MODE_WINDOW_CAPTURED only), not a mask
    private static volatile java.lang.ref.WeakReference<View> lastBox;

    private static volatile boolean shadeHooked = false;
    private static volatile boolean clipHooked = false;
    private static final ThreadLocal<Path> LAST_PATH = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> NATIVE_CLIP = new ThreadLocal<>();

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        String pkg = lpparam.packageName;
        boolean systemUi = "com.android.systemui".equals(pkg);
        boolean editor = "com.samsung.android.app.dressroom".equals(pkg); // lock screen editor preview
        if (!systemUi && !editor) return;
        XposedBridge.log(TAG + "module build " + Defaults.BUILD + " loaded in " + pkg);
        Config.prefetch();
        if (systemUi) {
            hookShortcuts(lpparam);
            hookPluginClasses();
        }
        if (ENABLE_BLUR_CONTAINER) hookBlurContainer();
        if (ENABLE_CLIP_EXPERIMENT) hookSetBlurInfo();
        logBuilderMethods();
    }

    // ---- shortcuts ----
    private void hookShortcuts(LoadPackageParam lpparam) {
        try {
            XposedHelpers.findAndHookMethod(
                    "com.android.systemui.util.SettingsHelper", lpparam.classLoader,
                    "getShortcutAppList", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            String v = (String) param.getResult();
                            if (v == null || !v.trim().startsWith("{")) return;
                            if (!Config.bool(Defaults.SHORTCUT_FIX, Defaults.D_SHORTCUT_FIX)) return;
                            try {
                                JSONObject o = new JSONObject(v);
                                param.setResult(entry(o.optJSONObject("leftShortcut"))
                                        + entry(o.optJSONObject("rightShortcut")));
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + "convert failed: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + "hooked SettingsHelper.getShortcutAppList");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "shortcut hook failed: " + t);
        }
    }

    private static String entry(JSONObject s) {
        String comp = s == null ? "" : s.optString("component", "");
        boolean on = s != null && s.optBoolean("enable", false) && !comp.isEmpty();
        return on ? "1;" + comp + ";" : "0;none;";
    }

    // ---- plugin classes (own class loader): hook on first load ----
    private void hookPluginClasses() {
        try {
            XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length == 0 || !(param.args[0] instanceof String)) return;
                    Class<?> c = (Class<?>) param.getResult();
                    if (c == null) return;
                    String name = (String) param.args[0];
                    if (!shadeHooked && SHADE_CLASS.equals(name)) {
                        synchronized (Hook.class) { if (!shadeHooked) hookShade(c); }
                    } else if (ENABLE_CLIP_EXPERIMENT && !clipHooked && CLIP_CLASS.equals(name)) {
                        synchronized (Hook.class) { if (!clipHooked) hookClipHelper(c); }
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "loadClass hook failed: " + t);
        }
    }

    private void hookShade(Class<?> c) {
        try {
            XposedHelpers.findAndHookMethod(c, "onShadeExpandedChanged", boolean.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            if (!Config.bool(Defaults.SHADE_FIX, Defaults.D_SHADE_FIX)) return;
                            XposedBridge.log(TAG + "onShadeExpandedChanged(" + p.args[0] + ") -> forced false");
                            p.args[0] = false;
                        }
                    });
            shadeHooked = true;
            XposedBridge.log(TAG + "hooked " + SHADE_CLASS + ".onShadeExpandedChanged");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "shade hook failed: " + t);
        }
    }

    // r60.a(SemBlurInfo.Builder, Path): remember the text outline the plugin wanted to clip with.
    private void hookClipHelper(Class<?> c) {
        try {
            XposedBridge.hookAllMethods(c, "a", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length == 2 && p.args[1] instanceof Path) {
                        LAST_PATH.set(new Path((Path) p.args[1]));
                        NATIVE_CLIP.remove();
                        applyRectAndBitmap(p.args[0], (Path) p.args[1]);
                        // Look for a clip method under any name (this framework prefixes some with "hidden_").
                        try {
                            for (java.lang.reflect.Method m : p.args[0].getClass().getDeclaredMethods()) {
                                if (m.getName().toLowerCase().contains("clippath")
                                        && m.getParameterTypes().length == 1
                                        && m.getParameterTypes()[0] == Path.class) {
                                    m.setAccessible(true);
                                    m.invoke(p.args[0], p.args[1]);
                                    NATIVE_CLIP.set(Boolean.TRUE);
                                    XposedBridge.log(TAG + "called native clip method " + m.getName());
                                    break;
                                }
                            }
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "native clip call failed: " + t);
                        }
                    }
                }
            });
            clipHooked = true;
            XposedBridge.log(TAG + "hooked " + CLIP_CLASS + ".a (clip path capture)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "clip helper hook failed: " + t);
        }
    }


    // Use what this framework's SemBlurInfo.Builder offers instead of setBackgroundClipPath.
    private static void applyRectAndBitmap(Object builder, Path path) {
        if (Config.bool(Defaults.GLASS_ENABLED, Defaults.D_GLASS_ENABLED)) return;
        try {
            RectF b = new RectF();
            path.computeBounds(b, true);
            if (b.isEmpty()) return;
            Class<?> bc = builder.getClass();
            boolean did = false;
            if (ENABLE_RECT_CLIP) {
                try {
                    int l = (int) Math.floor(b.left), t = (int) Math.floor(b.top);
                    int r = (int) Math.ceil(b.right), bt = (int) Math.ceil(b.bottom);
                    bc.getMethod("setBackgroundClipRect", int.class, int.class, int.class, int.class)
                            .invoke(builder, l, t, r, bt);
                    XposedBridge.log(TAG + "setBackgroundClipRect " + l + "," + t + "," + r + "," + bt);
                    did = true;
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "clip rect failed: " + t);
                }
            }
            if (ENABLE_BITMAP_MASK) {
                try {
                    // Bitmap sized exactly to the clip rectangle, digits drawn relative to its top-left.
                    int l = (int) Math.floor(b.left), t = (int) Math.floor(b.top);
                    int w = (int) Math.ceil(b.right) - l;
                    int h = (int) Math.ceil(b.bottom) - t;
                    Bitmap bm = Bitmap.createBitmap(Math.max(w, 1), Math.max(h, 1), Bitmap.Config.ARGB_8888);
                    Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                    paint.setColor(Color.WHITE);
                    Path shifted = new Path(path);
                    shifted.offset(-l, -t);
                    new Canvas(bm).drawPath(shifted, paint);
                    bc.getMethod("setBitmap", Bitmap.class).invoke(builder, bm);
                    XposedBridge.log(TAG + "setBitmap mask " + w + "x" + h);
                    did = true;
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "bitmap mask failed: " + t);
                }
            }
            if (did) NATIVE_CLIP.set(Boolean.TRUE);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "rect/bitmap clip failed: " + t);
        }
    }

    // ---- blur container ----
    private static boolean isBlurTag(Object tag) {
        return "lock_clock_blur".equals(tag) || "lock_clock_blur_on_lockeditor".equals(tag)
                || "Clock_Blur_Container".equals(tag);
    }

    private void hookBlurContainer() {
        try {
            XposedBridge.hookAllMethods(View.class, "findViewWithTag", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length != 1) return;
                    Object tag = param.args[0];
                    if (!isBlurTag(tag)) return;
                    if (param.getResult() != null) {
                        if (param.getResult() instanceof View)
                            lastBox = new java.lang.ref.WeakReference<>((View) param.getResult());
                        return;
                    }
                    if (!Config.bool(Defaults.CONTAINER, Defaults.D_CONTAINER)) return;
                    if (!(param.thisObject instanceof FrameLayout)) {
                        XposedBridge.log(TAG + "blur container: root is "
                                + param.thisObject.getClass().getName() + ", not a FrameLayout");
                        return;
                    }
                    try {
                        FrameLayout root = (FrameLayout) param.thisObject;
                        FrameLayout box = new FrameLayout(root.getContext());
                        box.setTag(tag);
                        box.setClickable(false);
                        box.setFocusable(false);
                        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                        root.addView(box, 0, new ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                        lastBox = new java.lang.ref.WeakReference<>(box);
                        param.setResult(box);
                        XposedBridge.log(TAG + "created blur container '" + tag + "'");
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "blur container failed: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "hooked View.findViewWithTag for blur container");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "blur container hook failed: " + t);
        }
    }

    // ---- glass: replace Samsung's blur on the clock container with our own drawing ----
    private void hookSetBlurInfo() {
        try {
            XposedBridge.hookAllMethods(View.class, "semSetBlurInfo", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Path p = LAST_PATH.get();
                    LAST_PATH.remove();
                    if (param.args.length != 1) return;
                    View v = (View) param.thisObject;
                    if (!isBlurTag(v.getTag())) return;

                    if (Config.bool(Defaults.GLASS_ENABLED, Defaults.D_GLASS_ENABLED)) {
                        long t0 = System.nanoTime();
                        try {
                            if (param.args[0] == null) {
                                // plugin clears the blur: remove our glass too
                                android.graphics.drawable.Drawable old = v.getBackground();
                                if (old instanceof Glass.GlassDrawable) ((Glass.GlassDrawable) old).release();
                                v.setBackground(null);
                                param.setResult(null);
                                return;
                            }
                            int radius = Glass.radiusFor(Config.num(Defaults.BLUR, Defaults.D_BLUR));
                            int tintA = Config.num(Defaults.TINT, Defaults.D_TINT);
                            int galpha = 100; // fixed: any lower value makes the glass blend into the wallpaper
                            int bright = Config.num(Defaults.BRIGHTNESS, Defaults.D_BRIGHTNESS);
                            int sat = Config.num(Defaults.SATURATION, Defaults.D_SATURATION);
                            int outline = Config.num(Defaults.OUTLINE, Defaults.D_OUTLINE);
                            android.graphics.drawable.Drawable cur = v.getBackground();
                            if (cur instanceof Glass.GlassDrawable) {
                                Glass.GlassDrawable gd = (Glass.GlassDrawable) cur;
                                android.graphics.Bitmap nb = Glass.blurredWallpaper(v.getContext(), radius);
                                if (nb != null) gd.style(nb, tintA, galpha, bright, sat, outline);
                                if (p != null) gd.setPath(new Path(p));
                                param.setResult(null);
                                return;
                            }
                            android.graphics.Bitmap bm = Glass.blurredWallpaper(v.getContext(), radius);
                            if (bm == null) return; // fall back to Samsung's (rectangle) blur
                            // p can be null (e.g. in the editor, where the outline helper is not hooked):
                            // the drawable then builds the outline from the clock's own text views.
                            Glass.GlassDrawable gd = new Glass.GlassDrawable(v, bm, p == null ? null : new Path(p));
                            gd.style(bm, tintA, galpha, bright, sat, outline);
                            v.setBackground(gd);
                            param.setResult(null); // skip the system blur
                            XposedBridge.log(TAG + "glass drawable installed ("
                                    + (System.nanoTime() - t0) / 1000000 + " ms)");
                        } catch (Throwable t) {
                            XposedBridge.log(TAG + "glass failed: " + t);
                        }
                        return;
                    }

                    // old experiment: clip outline
                    if (Boolean.TRUE.equals(NATIVE_CLIP.get())) { NATIVE_CLIP.remove(); return; }
                    if (p == null || param.args[0] == null) return;
                    try {
                        final Path clip = p;
                        v.setOutlineProvider(new ViewOutlineProvider() {
                            @Override
                            public void getOutline(View view, Outline outline) {
                                outline.setPath(clip);
                            }
                        });
                        v.setClipToOutline(true);
                        v.invalidateOutline();
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "clip outline failed: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "hooked View.semSetBlurInfo");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "semSetBlurInfo hook failed: " + t);
        }
    }

    // ---- diagnostics: what does this framework's SemBlurInfo.Builder offer? ----
    private void logBuilderMethods() {
        try {
            Class<?> b = Class.forName("android.view.SemBlurInfo$Builder");
            for (java.lang.reflect.Method m : b.getDeclaredMethods()) {
                XposedBridge.log(TAG + "Builder method: " + m.getName()
                        + java.util.Arrays.toString(m.getParameterTypes()));
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "SemBlurInfo.Builder lookup failed: " + t);
        }
    }
}
