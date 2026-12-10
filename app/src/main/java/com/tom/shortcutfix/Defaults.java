package com.tom.shortcutfix;

/** Setting keys and default values. No Xposed imports: used by the app UI and the hook. */
final class Defaults {
    private Defaults() {}

    static final String PREFS = "cfg";
    static final String BUILD = "2.7 (fixed opacity, async settings)";

    static final String GLASS_ENABLED = "glass_enabled";
    static final String BLUR = "blur_strength";       // 0..100
    static final String TINT = "tint";               // 0..255 white overlay inside the digits
    static final String GLASS_ALPHA = "glass_alpha"; // 0..100 % opacity of the blurred wallpaper
    static final String BRIGHTNESS = "brightness";   // -80..80
    static final String SATURATION = "saturation";   // 0..200 %
    static final String OUTLINE = "outline";         // 0..255 white edge line around the digits
    static final String SHORTCUT_FIX = "shortcut_fix";
    static final String SHADE_FIX = "shade_fix";
    static final String CONTAINER = "container_hook";
    static final String CUSTOM_WALL = "custom_wall";         // use the image picked in the app
    static final String CUSTOM_WALL_VER = "custom_wall_ver"; // bumps when a new image is picked

    static final boolean D_GLASS_ENABLED = true;
    static final int D_BLUR = 60;
    static final int D_TINT = 90;
    static final int D_GLASS_ALPHA = 100;
    static final int D_BRIGHTNESS = 25;
    static final int D_SATURATION = 120;
    static final int D_OUTLINE = 70;
    static final boolean D_SHORTCUT_FIX = true;
    static final boolean D_SHADE_FIX = true;
    static final boolean D_CONTAINER = true;
}
