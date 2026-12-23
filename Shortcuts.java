package dev.rohit.phoneagents;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Background dynamic shortcut registration and launcher-native adaptive shortcut icons. */
final class Shortcuts {
    private Shortcuts() {}

    private static final String PREF_VERSION = "shortcuts_v5";
    private static final int ICON_SIZE = 216;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    static void ensureDynamic(Context context, SharedPreferences prefs) {
        final Context app = context.getApplicationContext();
        EXEC.execute(() -> {
            ShortcutManager sm = app.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            try {
                if (sm.isRateLimitingActive()) return;
                if (sm.getDynamicShortcuts().size() == 4 && prefs.contains(PREF_VERSION)) return;
                String favLabel = prefs.getString("tile_fav_label", "");
                List<ShortcutInfo> all = Arrays.asList(
                        agentShortcut(app, AgentSpec.AGY),
                        agentShortcut(app, AgentSpec.CODEX),
                        agentShortcut(app, AgentSpec.CLAUDE),
                        favoriteShortcut(app, favLabel));
                sm.setDynamicShortcuts(all);
                // Refresh existing pinned shortcuts on home screen so icon/badge fixes apply automatically.
                sm.updateShortcuts(all);
                prefs.edit().putBoolean(PREF_VERSION, true).apply();
            } catch (IllegalStateException | SecurityException ignored) {}
        });
    }

    static void updateFavoriteLabel(Context context, String label) {
        final Context app = context.getApplicationContext();
        final String safeLabel = label == null ? "" : label.trim();
        EXEC.execute(() -> {
            ShortcutManager sm = app.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            try {
                if (sm.isRateLimitingActive()) return;
                sm.updateShortcuts(Collections.singletonList(favoriteShortcut(app, safeLabel)));
            } catch (IllegalStateException | SecurityException ignored) {}
        });
    }

    static boolean pin(Context context, ShortcutInfo item) {
        ShortcutManager sm = context.getSystemService(ShortcutManager.class);
        if (sm == null) return false;
        try {
            return sm.isRequestPinShortcutSupported() && sm.requestPinShortcut(item, null);
        } catch (IllegalStateException | SecurityException e) {
            return false;
        }
    }

    static Drawable loadAgentIcon(Context context, AgentSpec spec) {
        try {
            return context.getPackageManager().getApplicationIcon(spec.appPackage);
        } catch (Exception e) {
            return context.getApplicationInfo().loadIcon(context.getPackageManager());
        }
    }

    /**
     * Renders the provider icon as an adaptive bitmap with no duplicate manual badge;
     * Android's launcher already stamps the Phone Agents badge on pinned shortcuts.
     */
    static ShortcutInfo agentShortcut(Context ctx, AgentSpec spec) {
        Bitmap bmp = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Drawable d = loadAgentIcon(ctx, spec);
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) d;
            Drawable bg = adaptive.getBackground();
            if (bg != null) {
                bg.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
                bg.draw(canvas);
            }
            Drawable fg = adaptive.getForeground();
            if (fg != null) {
                fg.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
                fg.draw(canvas);
            }
        } else {
            canvas.drawColor(Theme.BG);
            int inset = 36;
            d.setBounds(inset, inset, ICON_SIZE - inset, ICON_SIZE - inset);
            d.draw(canvas);
        }

        Intent launch = new Intent(ctx, Quick.class).setAction("start." + spec.id);
        return new ShortcutInfo.Builder(ctx, spec.id)
                .setShortLabel(spec.name)
                .setLongLabel("Start " + spec.name)
                .setIcon(Icon.createWithAdaptiveBitmap(bmp))
                .setIntent(launch)
                .build();
    }

    /** Distinct dark adaptive terminal icon (`>_`), masked cleanly to match launcher icon shape. */
    static ShortcutInfo favoriteShortcut(Context ctx, String favLabel) {
        Bitmap bmp = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        canvas.drawColor(0xFF111521);

        int glyph = 88;
        int offset = (ICON_SIZE - glyph) / 2;
        Symbol term = new Symbol("terminal", Theme.ACCENT, glyph);
        term.setBounds(offset, offset, offset + glyph, offset + glyph);
        term.draw(canvas);

        String longLabel = (favLabel == null || favLabel.isEmpty())
                ? "My favorite terminal"
                : "Open " + favLabel;
        Intent launch = new Intent(ctx, Quick.class).setAction("favorite");
        return new ShortcutInfo.Builder(ctx, "favorite")
                .setShortLabel("My terminal")
                .setLongLabel(longLabel)
                .setIcon(Icon.createWithAdaptiveBitmap(bmp))
                .setIntent(launch)
                .build();
    }
}
