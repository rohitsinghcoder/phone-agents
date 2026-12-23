package dev.rohit.phoneagents;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Background dynamic shortcut registration and adaptive-safe home screen icon rendering. */
final class Shortcuts {
    private Shortcuts() {}

    private static final String PREF_VERSION = "shortcuts_v4";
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
                sm.setDynamicShortcuts(Arrays.asList(
                        agentShortcut(app, AgentSpec.AGY),
                        agentShortcut(app, AgentSpec.CODEX),
                        agentShortcut(app, AgentSpec.CLAUDE),
                        favoriteShortcut(app, favLabel)));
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

    static ShortcutInfo agentShortcut(Context ctx, AgentSpec spec) {
        Bitmap bmp = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        // Draw provider icon inset inside launcher safe mask with smooth rounded clip.
        Path clip = new Path();
        clip.addRoundRect(new RectF(14f, 14f, 178f, 178f), 34f, 34f, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        Drawable d = loadAgentIcon(ctx, spec);
        d.setBounds(14, 14, 178, 178);
        d.draw(canvas);
        canvas.restore();

        // Corner Phone Agents badge kept cleanly inside 192x192 bounds.
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Theme.BG);
        canvas.drawCircle(144f, 144f, 37f, paint);
        paint.setColor(Theme.BRAND_BADGE);
        canvas.drawCircle(144f, 144f, 32f, paint);

        int markId = ctx.getResources().getIdentifier("mark", "drawable", ctx.getPackageName());
        if (markId != 0) {
            Drawable badge = ctx.getDrawable(markId);
            if (badge != null) {
                badge.setBounds(108, 108, 180, 180);
                badge.draw(canvas);
            }
        }

        Intent launch = new Intent(ctx, Quick.class).setAction("start." + spec.id);
        return new ShortcutInfo.Builder(ctx, spec.id)
                .setShortLabel(spec.name)
                .setLongLabel("Start " + spec.name)
                .setIcon(Icon.createWithBitmap(bmp))
                .setIntent(launch)
                .build();
    }

    static ShortcutInfo favoriteShortcut(Context ctx, String favLabel) {
        Bitmap bmp = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        // Distinct dark obsidian tile + electric terminal prompt + favorite star badge.
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(0xFF10131C);
        RectF card = new RectF(12f, 12f, 180f, 180f);
        canvas.drawRoundRect(card, 40f, 40f, fill);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(4f);
        stroke.setColor(Theme.BORDER_ACTIVE);
        canvas.drawRoundRect(card, 40f, 40f, stroke);

        Symbol term = new Symbol("terminal", Theme.ACCENT, 96);
        term.setBounds(38, 52, 134, 148);
        term.draw(canvas);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setColor(0xFF10131C);
        canvas.drawCircle(144f, 52f, 30f, ring);
        ring.setColor(Theme.BRAND_BADGE);
        canvas.drawCircle(144f, 52f, 25f, ring);

        Symbol star = new Symbol("starred", Theme.FG, 30);
        star.setBounds(129, 37, 159, 67);
        star.draw(canvas);

        String longLabel = (favLabel == null || favLabel.isEmpty())
                ? "My favorite terminal"
                : "Open " + favLabel;
        Intent launch = new Intent(ctx, Quick.class).setAction("favorite");
        return new ShortcutInfo.Builder(ctx, "favorite")
                .setShortLabel("My terminal")
                .setLongLabel(longLabel)
                .setIcon(Icon.createWithBitmap(bmp))
                .setIntent(launch)
                .build();
    }
}
