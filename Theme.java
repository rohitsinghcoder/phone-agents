package dev.rohit.phoneagents;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.graphics.Insets;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.PathInterpolator;

/** Design tokens and platform window/motion helpers for pure Android SDK 36. */
final class Theme {
    private Theme() {}

    // OLED obsidian surfaces & structural strokes
    static final int BG = 0xFF0A0B0E;
    static final int SURFACE = 0xFF14151A;
    static final int SURFACE_ACTIVE = 0xFF171B23;
    static final int SURFACE_ELEVATED = 0xFF1C1E26;
    static final int CONTROL = 0xFF252832;
    static final int CONTROL_SELECTED = 0xFF323644;
    static final int BORDER = 0xFF23262F;
    static final int BORDER_ACTIVE = 0xFF2A3A52;
    static final int BORDER_ELEVATED = 0xFF2F3340;
    static final int SKELETON_BAR = 0xFF21242E;
    static final int HANDLE = 0xFF4C5060;
    static final int SCRIM = 0x99000000;
    static final int CODE_BG = 0xFF101218;

    // Foreground & interaction ripples
    static final int FG = 0xFFF4F5F8;
    static final int MUTED = 0xFFA2A5B3;
    static final int SUBTLE = 0xFF707485;
    static final int INK = 0xFF101218;
    static final int CTA_PRIMARY_BG = 0xFFEEF0F6;
    static final int RIPPLE = 0x33FFFFFF;
    static final int RIPPLE_DARK = 0x22000000;
    static final int IDLE_DOT = 0xFF6E7282;

    // Brand / interactive accent
    static final int ACCENT = 0xFF94B5FF;
    static final int ACCENT_BG = 0xFF1A2540;
    static final int ACCENT_BORDER = 0xFF2E4578;
    static final int ACCENT_FG = 0xFFD4E2FF;
    static final int BRAND_BADGE = 0xFF385FF2;

    // Semantic: live / healthy
    static final int OK = 0xFF5CE0A8;
    static final int OK_BG = 0xFF112920;
    static final int OK_BORDER = 0xFF1F4A39;
    static final int OK_FG = 0xFFC2F7E0;

    // Semantic: warning / action needed
    static final int WARN = 0xFFFFCA80;
    static final int WARN_BG = 0xFF2A2013;
    static final int WARN_BORDER = 0xFF4D381D;
    static final int WARN_FG = 0xFFFCE6C7;

    // Semantic: error / destructive
    static final int ERR = 0xFFFF9B9B;
    static final int ERR_BG = 0xFF2D191B;
    static final int ERR_BORDER = 0xFF52282C;
    static final int ERR_FG = 0xFFFFD8D6;

    // Switch tint colors
    static final int SWITCH_TRACK_ON = 0xFF2B4075;
    static final int SWITCH_TRACK_OFF = 0xFF282B36;
    static final int SWITCH_THUMB_OFF = 0xFF8E91A0;

    static TimeInterpolator emphasizedDecelerate() {
        return new PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f);
    }

    static Insets safeArea(WindowInsets in) {
        if (Build.VERSION.SDK_INT >= 30) {
            return in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        }
        return legacySafeArea(in);
    }

    @SuppressWarnings("deprecation")
    private static Insets legacySafeArea(WindowInsets in) {
        return in.getSystemWindowInsets();
    }

    static boolean motionEnabled(Context context) {
        try {
            return Settings.Global.getFloat(
                    context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f) > 0f;
        } catch (Exception e) {
            return true;
        }
    }

    static void applyEdgeToEdge(Window window) {
        if (window == null) return;
        window.getDecorView();
        window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= 30) {
            if (Build.VERSION.SDK_INT < 35) {
                disableDecorFits(window);
            }
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(0, lightBars);
            }
        } else {
            applyLegacyEdgeToEdge(window);
        }
    }

    @SuppressWarnings("deprecation")
    private static void disableDecorFits(Window window) {
        window.setDecorFitsSystemWindows(false);
    }

    @SuppressWarnings("deprecation")
    private static void applyLegacyEdgeToEdge(Window window) {
        View decor = window.getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }
}
