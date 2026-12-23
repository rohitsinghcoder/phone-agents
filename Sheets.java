package dev.rohit.phoneagents;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Flush-bottom modal sheets with swipe-to-dismiss, edge-to-edge insets, and secure code wipe. */
final class Sheets {
    private final Main host;
    private final UiKit ui;
    private Dialog activeDialog;
    private boolean activeSecure;
    private TextView secureCodeView;

    Sheets(Main host, UiKit ui) {
        this.host = host;
        this.ui = ui;
    }

    boolean isShowing() {
        return activeDialog != null && activeDialog.isShowing();
    }

    void dismissSecure() {
        if (!activeSecure) return;
        wipeSecureCode();
        dismissImmediate();
    }

    void dismissAll() {
        wipeSecureCode();
        dismissImmediate();
    }

    private void wipeSecureCode() {
        if (secureCodeView != null) {
            secureCodeView.setText("");
            secureCodeView = null;
        }
        activeSecure = false;
    }

    private void dismissImmediate() {
        Dialog d = activeDialog;
        activeDialog = null;
        if (d != null && d.isShowing()) {
            try {
                d.dismiss();
            } catch (Exception ignored) {}
        }
    }

    private static final class Sheet {
        final LinearLayout panel;
        final LinearLayout heading;
        final LinearLayout dragArea;
        Runnable dismissAction;

        Sheet(LinearLayout panel, LinearLayout heading, LinearLayout dragArea) {
            this.panel = panel;
            this.heading = heading;
            this.dragArea = dragArea;
        }
    }

    private Sheet create(String title, String message) {
        LinearLayout panel = ui.box(true);
        panel.setBackground(ui.topRoundedShape(Theme.SURFACE_ELEVATED, Theme.BORDER_ELEVATED, 28));

        LinearLayout dragArea = ui.box(true);
        View handle = new View(host);
        handle.setBackground(ui.shape(Theme.HANDLE, 2));
        UiKit.markDecorative(handle);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.topMargin = ui.dp(8);
        handleLp.bottomMargin = ui.dp(6);
        dragArea.addView(handle, handleLp);

        LinearLayout heading = ui.box(false);
        TextView titleView = ui.semibold(title, 21, Theme.FG);
        titleView.setLetterSpacing(-0.015f);
        UiKit.setHeading(titleView);
        ui.add(heading, titleView, 0, -2, 1f, 0, 0);
        ui.add(dragArea, heading, -1, -2, 0f, 0, 0);
        ui.add(panel, dragArea, -1, -2, 0f, 0, 0);

        if (message != null && !message.isEmpty()) {
            ui.add(panel, ui.body(message, 14, Theme.MUTED), -1, -2, 0f, 0, 8);
        }
        return new Sheet(panel, heading, dragArea);
    }

    private Dialog present(Sheet sheet, boolean secure) {
        if (host.isFinishing() || host.isDestroyed()) return null;
        dismissAll();

        int themeId = host.getResources().getIdentifier("BottomSheetTheme", "style", host.getPackageName());
        final Dialog dialog = themeId != 0 ? new Dialog(host, themeId) : new Dialog(host);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final FrameLayout backdrop = new FrameLayout(host);
        backdrop.setBackgroundColor(Theme.SCRIM);

        final FrameLayout container = new FrameLayout(host);
        container.setClickable(true);

        ScrollView scroller = new ScrollView(host);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.addView(sheet.panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(scroller, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        int widthDp = host.getResources().getConfiguration().screenWidthDp;
        int sheetWidth = widthDp >= 600 ? ui.dp(520) : ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams containerLp = new FrameLayout.LayoutParams(
                sheetWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        backdrop.addView(container, containerLp);

        final boolean[] closing = new boolean[]{false};
        final Runnable dismissAnimated = () -> {
            if (closing[0]) return;
            closing[0] = true;
            if (!dialog.isShowing()) return;
            if (Theme.motionEnabled(host) && container.getHeight() > 0) {
                backdrop.animate().alpha(0f).setDuration(140L).start();
                container.animate()
                        .translationY(container.getHeight())
                        .setDuration(160L)
                        .withEndAction(() -> {
                            try {
                                dialog.dismiss();
                            } catch (Exception ignored) {}
                        })
                        .start();
            } else {
                try {
                    dialog.dismiss();
                } catch (Exception ignored) {}
            }
        };
        sheet.dismissAction = dismissAnimated;

        FrameLayout closeBtn = ui.iconButton("close", "Close", Theme.MUTED,
                Color.TRANSPARENT, 0, 24, dismissAnimated);
        ui.add(sheet.heading, closeBtn, 48, 48, 0f, 6, 0);

        backdrop.setOnClickListener(v -> dismissAnimated.run());
        attachDragToDismiss(sheet.dragArea, container, backdrop, dismissAnimated);

        backdrop.setOnApplyWindowInsetsListener((v, in) -> {
            Insets safe = Theme.safeArea(in);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) container.getLayoutParams();
            lp.topMargin = safe.top + ui.dp(32);
            lp.leftMargin = safe.left;
            lp.rightMargin = safe.right;
            container.setLayoutParams(lp);
            sheet.panel.setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(24) + safe.bottom);
            return in;
        });

        dialog.setContentView(backdrop);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                wipeSecureCode();
                activeDialog = null;
            }
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            Theme.applyEdgeToEdge(w);
            if (secure) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }

        if (Theme.motionEnabled(host)) {
            backdrop.setAlpha(0f);
            container.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    container.getViewTreeObserver().removeOnPreDrawListener(this);
                    container.setTranslationY(container.getHeight());
                    backdrop.animate().alpha(1f).setDuration(180L).start();
                    container.animate()
                            .translationY(0f)
                            .setDuration(220L)
                            .setInterpolator(Theme.emphasizedDecelerate())
                            .start();
                    return true;
                }
            });
        }

        activeDialog = dialog;
        activeSecure = secure;
        dialog.show();
        return dialog;
    }

    private void attachDragToDismiss(View dragArea, View sheetView, View backdrop, Runnable dismiss) {
        dragArea.setOnTouchListener(new View.OnTouchListener() {
            private float startY;
            private float offsetY;
            private VelocityTracker tracker;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startY = ev.getRawY();
                        offsetY = 0f;
                        if (tracker != null) tracker.recycle();
                        tracker = VelocityTracker.obtain();
                        tracker.addMovement(ev);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (tracker != null) tracker.addMovement(ev);
                        float dy = Math.max(0f, ev.getRawY() - startY);
                        offsetY = dy;
                        sheetView.setTranslationY(dy);
                        int h = Math.max(1, sheetView.getHeight());
                        backdrop.setAlpha(Math.max(0.2f, 1f - dy / (h * 1.4f)));
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float vy = 0f;
                        if (tracker != null) {
                            tracker.addMovement(ev);
                            tracker.computeCurrentVelocity(1000);
                            vy = tracker.getYVelocity();
                            tracker.recycle();
                            tracker = null;
                        }
                        int height = Math.max(1, sheetView.getHeight());
                        if (offsetY > height * 0.25f || vy > 1200f) {
                            dismiss.run();
                        } else if (Theme.motionEnabled(host)) {
                            sheetView.animate()
                                    .translationY(0f)
                                    .setDuration(180L)
                                    .setInterpolator(Theme.emphasizedDecelerate())
                                    .start();
                            backdrop.animate().alpha(1f).setDuration(150L).start();
                        } else {
                            sheetView.setTranslationY(0f);
                            backdrop.setAlpha(1f);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void option(Sheet sheet, String title, String icon, Runnable work) {
        LinearLayout btn = ui.actionButton(title, icon, Theme.FG, Theme.MUTED,
                Theme.CONTROL, 0, false, false, () -> {
                    if (sheet.dismissAction != null) sheet.dismissAction.run();
                    work.run();
                });
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12));
        ui.add(sheet.panel, btn, -1, -2, 0f, 0, 10);
    }

    void pairDialog(String code) {
        Sheet s = create("Pair with ChatGPT",
                "In ChatGPT, choose Remote → Pair manually and enter this temporary code.");

        LinearLayout codeBox = ui.box(true);
        codeBox.setBackground(ui.ripple(Theme.CODE_BG, Theme.BORDER_ELEVATED, 16, false));
        codeBox.setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(18));
        codeBox.setFocusable(true);
        codeBox.setClickable(true);
        codeBox.setContentDescription("Pairing code " + code + ". Tap to copy.");
        codeBox.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);

        TextView codeView = ui.mono(code, 28, Theme.FG, true);
        codeView.setLetterSpacing(0.12f);
        codeView.setGravity(Gravity.CENTER);
        ui.add(codeBox, codeView, -1, -2, 0f, 0, 0);
        ui.add(s.panel, codeBox, -1, -2, 0f, 0, 16);

        TextView copiedHint = ui.text("", 13, Theme.OK, true);
        copiedHint.setGravity(Gravity.CENTER);
        copiedHint.setVisibility(View.GONE);
        ui.add(s.panel, copiedHint, -1, -2, 0f, 0, 8);

        Runnable copySecret = () -> {
            ClipboardManager cm = host.getSystemService(ClipboardManager.class);
            if (cm == null) return;
            ClipData clip = ClipData.newPlainText("Codex pairing code", code);
            PersistableBundle extras = new PersistableBundle();
            String sensitiveKey = Build.VERSION.SDK_INT >= 33
                    ? ClipDescription.EXTRA_IS_SENSITIVE
                    : "android.content.extra.IS_SENSITIVE";
            extras.putBoolean(sensitiveKey, true);
            clip.getDescription().setExtras(extras);
            cm.setPrimaryClip(clip);
            host.hapticConfirm(codeBox);
            copiedHint.setText("Copied · hidden from clipboard preview");
            copiedHint.setVisibility(View.VISIBLE);
        };
        codeBox.setOnClickListener(v -> copySecret.run());

        LinearLayout copyBtn = ui.actionButton("Copy code", "copy", Theme.ACCENT_FG, Theme.ACCENT,
                Theme.ACCENT_BG, Theme.ACCENT_BORDER, false, true, copySecret);
        ui.add(s.panel, copyBtn, -1, -2, 0f, 0, 14);

        LinearLayout openBtn = ui.actionButton("Open ChatGPT", "open", Theme.INK, Theme.INK,
                Theme.CTA_PRIMARY_BG, 0, true, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                    host.openAgentApp(AgentSpec.CODEX);
                });
        ui.add(s.panel, openBtn, -1, -2, 0f, 0, 10);

        if (present(s, true) != null) {
            secureCodeView = codeView;
        }
    }

    void settings(SharedPreferences prefs, JSONObject diagnostics) {
        Sheet s = create("Settings", null);

        ui.add(s.panel, ui.toggleRow(
                "Vibrate on tab switch",
                "Feel a light tap when switching between Agents and Terminals.",
                prefs.getBoolean("haptic", false),
                (v, on) -> prefs.edit().putBoolean("haptic", on).apply()),
                -1, -2, 0f, 0, 12);

        ui.add(s.panel, ui.toggleRow(
                "Refresh on return",
                "Check again after 30 seconds or a session change. Turn off for manual refresh after startup.",
                prefs.getBoolean("auto", true),
                (v, on) -> prefs.edit().putBoolean("auto", on).apply()),
                -1, -2, 0f, 0, 6);

        // Background reliability diagnostics (Termux battery optimization + phantom process count)
        ui.add(s.panel, ui.sectionHeading("Background reliability"), -1, -2, 0f, 4, 20);
        PowerManager pm = host.getSystemService(PowerManager.class);
        boolean unrestricted = pm != null && pm.isIgnoringBatteryOptimizations(TermuxBridge.TERMUX_PKG);
        int procCount = -1;
        if (diagnostics != null) {
            if (diagnostics.has("proc_count")) procCount = diagnostics.optInt("proc_count", -1);
            else if (diagnostics.has("procs")) procCount = diagnostics.optInt("procs", -1);
            else if (diagnostics.has("processes")) procCount = diagnostics.optInt("processes", -1);
        }

        LinearLayout diagCard = ui.box(true);
        boolean warnDiag = !unrestricted || procCount >= 24;
        diagCard.setBackground(ui.borderedShape(
                warnDiag ? Theme.WARN_BG : Theme.SURFACE,
                warnDiag ? Theme.WARN_BORDER : Theme.BORDER, 1, 14));
        diagCard.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));

        LinearLayout batRow = ui.box(false);
        ImageView batIcon = new ImageView(host);
        batIcon.setImageDrawable(new Symbol("battery", unrestricted ? Theme.OK : Theme.WARN, ui.dp(18)));
        UiKit.markDecorative(batIcon);
        ui.addMargins(batRow, batIcon, 18, 18, 0f, 0, 0, 10, 0);
        String batText = unrestricted
                ? "Termux battery optimization: Unrestricted"
                : "Termux battery is restricted — Android may suspend running agents.";
        ui.add(batRow, ui.body(batText, 13, unrestricted ? Theme.OK_FG : Theme.WARN_FG), 0, -2, 1f, 0, 0);
        ui.add(diagCard, batRow, -1, -2, 0f, 0, 0);

        if (procCount >= 0) {
            boolean highProcs = procCount >= 24;
            String procLine = highProcs
                    ? "Active Termux processes: " + procCount + " / 32 — approaching Android's phantom process limit."
                    : "Active Termux processes: " + procCount + " / 32";
            TextView procView = ui.body(procLine, 13, highProcs ? Theme.WARN_FG : Theme.MUTED);
            procView.setFontFeatureSettings("tnum");
            ui.add(diagCard, procView, -1, -2, 0f, 0, 8);
        }
        ui.add(s.panel, diagCard, -1, -2, 0f, 0, 10);

        option(s, "Battery optimization settings", "battery", this::openBatterySettings);
        option(s, "Shut down Termux", "power", host::confirmShutdownTermux);

        // Termux agent alerts toggle (shown when backend reports alert hook availability)
        if (diagnostics != null && diagnostics.optBoolean("alerts_available", false)) {
            ui.add(s.panel, ui.sectionHeading("Termux alerts"), -1, -2, 0f, 4, 20);
            ui.add(s.panel, ui.toggleRow(
                    "Mute Termux agent alerts",
                    "Silence Termux notifications posted when agents pause or need input.",
                    diagnostics.optBoolean("alerts_muted", false),
                    (v, on) -> host.send("alerts-mute", on ? "on" : "off")),
                    -1, -2, 0f, 0, 8);
        }

        ui.add(s.panel, ui.sectionHeading("Termux notifications"), -1, -2, 0f, 4, 20);
        ui.add(s.panel, ui.body(
                "Commands can make the Termux App notification buzz. Turn off vibration in Android for this channel to silence it across Termux.",
                13, Theme.MUTED), -1, -2, 0f, 4, 8);

        option(s, "Termux vibration settings", "settings", host::openNotificationSettings);

        LinearLayout done = ui.actionButton("Done", null, Theme.FG, Theme.FG,
                Theme.CONTROL, 0, false, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                });
        ui.add(s.panel, done, -1, -2, 0f, 0, 10);

        present(s, false);
    }

    private void openBatterySettings() {
        Intent[] intents = new Intent[]{
                new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + TermuxBridge.TERMUX_PKG))
        };
        for (Intent intent : intents) {
            try {
                host.startActivity(intent);
                return;
            } catch (Exception ignored) {}
        }
        host.showNotice("Open Android Settings → Apps → Termux → Battery → Unrestricted.");
    }

    void claudeLogin() {
        Sheet s = create("Sign in to Claude Code",
                "Finish signing in once in Termux. Then return here or use your Claude Code shortcut.");
        LinearLayout btn = ui.actionButton("Sign in via Termux", "terminal", Theme.INK, Theme.INK,
                Theme.CTA_PRIMARY_BG, 0, true, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                    host.send("login", AgentSpec.CLAUDE.id);
                });
        ui.add(s.panel, btn, -1, -2, 0f, 0, 18);
        present(s, false);
    }

    void stopConfirm(AgentSpec spec) {
        String title = spec == null ? "Stop all agents?" : "Stop " + spec.name + "?";
        String msg = "This interrupts any work in progress in "
                + (spec == null ? "these sessions." : "this session.");
        Sheet s = create(title, msg);

        LinearLayout confirm = ui.actionButton(
                spec == null ? "Stop all" : "Stop session",
                "stop", Theme.ERR_FG, Theme.ERR, Theme.ERR_BG, Theme.ERR_BORDER,
                false, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                    host.send("stop", spec == null ? "all" : spec.id);
                });
        ui.add(s.panel, confirm, -1, -2, 0f, 0, 18);

        LinearLayout cancel = ui.actionButton("Cancel", null, Theme.FG, Theme.FG,
                Theme.CONTROL, 0, false, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                });
        ui.add(s.panel, cancel, -1, -2, 0f, 0, 10);
        present(s, false);
    }

    void shutdownTermuxConfirm(int activeAgents, int liveTabs, int detachedMux) {
        List<String> impact = new ArrayList<>();
        if (activeAgents > 0) impact.add(activeAgents + (activeAgents == 1 ? " running agent" : " running agents"));
        if (liveTabs > 0) impact.add(liveTabs + (liveTabs == 1 ? " Termux tab" : " Termux tabs"));
        if (detachedMux > 0) impact.add(detachedMux + (detachedMux == 1 ? " tmux session" : " tmux sessions"));
        String detail = impact.isEmpty()
                ? "Stops all agents, closes every Termux tab and tmux session, releases the wake lock, and exits Termux completely to save battery."
                : "Stops " + android.text.TextUtils.join(", ", impact)
                + ", releases the wake lock, and exits Termux completely to save battery.";
        Sheet s = create("Shut down Termux?", detail);

        LinearLayout confirm = ui.actionButton(
                "Shut down Termux",
                "power", Theme.ERR_FG, Theme.ERR, Theme.ERR_BG, Theme.ERR_BORDER,
                false, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                    host.send("shutdown-termux", "all");
                });
        ui.add(s.panel, confirm, -1, -2, 0f, 0, 18);

        LinearLayout cancel = ui.actionButton("Cancel", null, Theme.FG, Theme.FG,
                Theme.CONTROL, 0, false, true, () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                });
        ui.add(s.panel, cancel, -1, -2, 0f, 0, 10);
        present(s, false);
    }

    void agentMore(AgentSpec spec, String state, boolean active, String hostname) {
        Sheet s = create(spec.name, null);

        if (spec == AgentSpec.AGY && hostname != null && !hostname.isEmpty()) {
            option(s, "Copy hostname · " + hostname, "copy", () -> host.copyHostname(hostname));
        }
        option(s, "Add to home screen", "pin", () -> host.pinAgent(spec));
        if (active || AgentSpec.isError(state)) {
            option(s, "Restart session", "restart", () -> {
                host.nextAgent = spec;
                host.send("restart", spec.id);
            });
        }
        if (active) {
            option(s, "Inspect host terminal", "terminal", () -> {
                if (spec == AgentSpec.AGY) host.findTerminal(spec);
                else host.send("attach", spec.id);
            });
        }
        if (spec == AgentSpec.CODEX || active) {
            option(s, "View terminals", "next", () -> host.selectPage(true));
        }
        if (spec == AgentSpec.AGY) {
            option(s, "Open Antigravity Agent View", "resume", () -> host.send("resumecli", "agy"));
        } else if (spec == AgentSpec.CODEX) {
            option(s, "Resume a saved chat in Termux", "resume", () -> host.send("resumecli", "codex"));
            option(s, "Pair directly with ChatGPT", "open", () -> host.send("link", "codex"));
            option(s, "Show manual code", "copy", () -> host.send("pair", "codex"));
        } else if (spec == AgentSpec.CLAUDE) {
            option(s, "Resume a saved Claude chat", "resume", () -> host.send("resumecli", "claude"));
            option(s, "Sign in to Claude Code", "open", this::claudeLogin);
        }
        option(s, "Open " + spec.targetApp + " only", "open", () -> host.openAgentApp(spec));

        present(s, false);
    }

    void codexCliPicker() {
        Sheet s = create("Codex in Termux",
                "The remote host runs in the background. Resume a saved chat or start a new CLI.");
        option(s, "Resume a saved chat", "resume", () -> host.send("resumecli", "codex"));
        option(s, "New Codex CLI", "plus", () -> host.send("newcli", "codex"));
        present(s, false);
    }

    void shortcuts(String favoriteSubtitle) {
        Sheet s = create("Home screen shortcuts",
                "Each shortcut starts or reuses its Termux session and opens the matching app.");

        // Consistent leading-badge + title/subtitle + pin row for Favorite Terminal
        LinearLayout favRow = shortcutRow(
                null,
                "My favorite terminal",
                favoriteSubtitle == null || favoriteSubtitle.isEmpty()
                        ? "Jump to your starred tab"
                        : "Follows " + favoriteSubtitle,
                () -> {
                    if (s.dismissAction != null) s.dismissAction.run();
                    host.pinFavorite();
                });
        ui.add(s.panel, favRow, -1, -2, 0f, 0, 14);

        for (AgentSpec spec : AgentSpec.ALL) {
            LinearLayout row = shortcutRow(
                    host.cachedLogo(spec),
                    spec.name,
                    "Start & open " + spec.targetApp,
                    () -> {
                        if (s.dismissAction != null) s.dismissAction.run();
                        host.pinAgent(spec);
                    });
            ui.add(s.panel, row, -1, -2, 0f, 0, 10);
        }
        present(s, false);
    }

    private LinearLayout shortcutRow(Drawable icon, String title, String subtitle, Runnable action) {
        LinearLayout row = ui.box(false);
        row.setBackground(ui.ripple(Theme.CONTROL, 0, 14, false));
        row.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        row.setMinimumHeight(ui.dp(58));
        row.setFocusable(true);
        row.setClickable(true);
        row.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
        row.setOnClickListener(v -> action.run());

        if (icon != null) {
            ImageView iv = new ImageView(host);
            iv.setImageDrawable(icon);
            ui.applyRoundedOutline(iv, 10);
            UiKit.markDecorative(iv);
            ui.add(row, iv, 36, 36, 0f, 0, 0);
        } else {
            FrameLayout badge = new FrameLayout(host);
            badge.setBackground(ui.borderedShape(Theme.ACCENT_BG, Theme.ACCENT_BORDER, 1, 10));
            ImageView iv = new ImageView(host);
            iv.setImageDrawable(new Symbol("terminal", Theme.ACCENT, ui.dp(18)));
            iv.setScaleType(ImageView.ScaleType.CENTER);
            UiKit.markDecorative(iv);
            badge.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
            UiKit.markDecorative(badge);
            ui.add(row, badge, 36, 36, 0f, 0, 0);
        }

        LinearLayout copy = ui.box(true);
        ui.add(copy, ui.text(title, 15, Theme.FG, true), -1, -2, 0f, 0, 0);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = ui.text(subtitle, 13, Theme.MUTED, false);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(copy, sub, -1, -2, 0f, 0, 3);
        }
        ui.addMargins(row, copy, 0, -2, 1f, 12, 0, 10, 0);

        ImageView pinIcon = new ImageView(host);
        pinIcon.setImageDrawable(new Symbol("pin", Theme.ACCENT, ui.dp(20)));
        UiKit.markDecorative(pinIcon);
        ui.add(row, pinIcon, 20, 20, 0f, 0, 0);
        return row;
    }

    void newInTermux(List<String> recentDirs) {
        Sheet s = create("New in Termux",
                "Open a shell or interactive CLI in a fresh Termux tab.");

        final String[] selectedDir = new String[]{""};
        List<String> dirs = new ArrayList<>();
        dirs.add(""); // Home ~
        if (recentDirs != null) {
            for (String d : recentDirs) {
                if (d != null && !d.isEmpty() && !d.equals("~") && !d.equals(TermuxBridge.HOME) && !dirs.contains(d)) {
                    dirs.add(d);
                }
            }
        }

        if (dirs.size() > 1) {
            ui.add(s.panel, ui.sectionHeading("Working folder"), -1, -2, 0f, 4, 14);
            HorizontalScrollView hsv = new HorizontalScrollView(host);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout chipRow = ui.box(false);
            final List<TextView> chips = new ArrayList<>();

            for (int i = 0; i < dirs.size(); i++) {
                final String dirPath = dirs.get(i);
                final String label = dirPath.isEmpty() ? "~" : shortDirName(dirPath);
                final TextView chip = ui.mono(label, 13, i == 0 ? Theme.ACCENT_FG : Theme.MUTED, i == 0);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
                chip.setMinimumHeight(ui.dp(44));
                chip.setFocusable(true);
                chip.setClickable(true);
                chip.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
                chip.setBackground(ui.ripple(
                        i == 0 ? Theme.ACCENT_BG : Theme.CONTROL,
                        i == 0 ? Theme.ACCENT_BORDER : 0, 12, false));
                UiKit.setStateDesc(chip, i == 0 ? "Selected" : "Not selected");

                final int idx = i;
                chip.setOnClickListener(v -> {
                    selectedDir[0] = dirPath;
                    for (int j = 0; j < chips.size(); j++) {
                        boolean sel = j == idx;
                        TextView c = chips.get(j);
                        c.setTextColor(sel ? Theme.ACCENT_FG : Theme.MUTED);
                        c.setTypeface(sel ? ui.monoBold : ui.mono);
                        c.setBackground(ui.ripple(
                                sel ? Theme.ACCENT_BG : Theme.CONTROL,
                                sel ? Theme.ACCENT_BORDER : 0, 12, false));
                        UiKit.setStateDesc(c, sel ? "Selected" : "Not selected");
                    }
                });
                chips.add(chip);
                ui.add(chipRow, chip, -2, -2, 0f, i == 0 ? 0 : 8, 0);
            }
            hsv.addView(chipRow);
            ui.add(s.panel, hsv, -1, -2, 0f, 0, 8);
        }

        ui.add(s.panel, ui.sectionHeading("Launch"), -1, -2, 0f, 4, 14);
        option(s, "New shell", "terminal", () -> host.sendDir("newshell", selectedDir[0]));
        option(s, "Antigravity CLI", "start", () -> host.sendCli("newcli", "agy", selectedDir[0]));
        option(s, "Antigravity Agent View", "resume", () -> host.sendCli("resumecli", "agy", selectedDir[0]));
        option(s, "Resume Codex chat", "resume", () -> host.sendCli("resumecli", "codex", selectedDir[0]));
        option(s, "New Codex CLI", "plus", () -> host.sendCli("newcli", "codex", selectedDir[0]));
        option(s, "Resume Claude chat", "resume", () -> host.sendCli("resumecli", "claude", selectedDir[0]));
        option(s, "New Claude CLI", "plus", () -> host.sendCli("newcli", "claude", selectedDir[0]));

        present(s, false);
    }

    void terminalActions(JSONObject item, boolean isMux, boolean isPinned) {
        String key = item.optString("key");
        String title = item.optString("title", isMux ? "tmux session" : "Termux tab");
        String folder = item.optString("folder", "");
        String cwd = item.optString("cwd", "");
        String tabKey = isMux ? item.optString("tab", "") : key;
        JSONObject tmuxObj = isMux ? null : item.optJSONObject("tmux");
        String muxKey = isMux ? key : (tmuxObj != null ? tmuxObj.optString("key", "") : item.optString("mux_key", ""));
        String tabTty = isMux ? "" : item.optString("tty", "");
        boolean isDup = tmuxObj != null && tmuxObj.optBoolean("duplicate", false);

        String subtitle;
        if (isMux) {
            String server = item.optString("server", "tmux");
            subtitle = "Detached tmux session · " + server;
        } else {
            int num = item.optInt("number");
            String suffix = tmuxObj != null
                    ? ("tmux · " + tmuxObj.optString("server", "tmux"))
                    : folder;
            subtitle = "Tab " + num + (suffix.isEmpty() ? "" : " · " + suffix);
        }

        Sheet s = create(title, subtitle);

        String primaryLabel = (isMux && tabKey.isEmpty()) ? "Attach in Termux" : "Jump to tab";
        option(s, primaryLabel, "open", () -> host.openTerminalRow(item, isMux));

        String pinTarget = isMux ? ("mux:" + key) : key;
        option(s, isPinned ? "Remove favorite" : "Star as favorite",
                isPinned ? "starred" : "star",
                () -> host.toggleFavorite(pinTarget, isPinned));

        if (!muxKey.isEmpty() && (!isMux || !tabKey.isEmpty())) {
            String detachArg = (!isMux && !tabTty.isEmpty()) ? (muxKey + "@" + tabTty) : muxKey;
            String detachLabel = isDup ? "Detach duplicate tab" : (isMux ? "Detach tmux clients" : "Detach this tab");
            option(s, detachLabel, "close", () -> host.send("detach", detachArg));
        }

        String effectiveDir = !cwd.isEmpty() ? cwd : (folder.equals("~") ? TermuxBridge.HOME : "");
        if (!effectiveDir.isEmpty()) {
            String dirLabel = shortDirName(effectiveDir);
            option(s, "New shell in " + dirLabel, "terminal", () -> host.sendDir("newshell", effectiveDir));
            option(s, "Open Codex in " + dirLabel, "plus", () -> host.sendCli("newcli", "codex", effectiveDir));
            option(s, "Open Claude in " + dirLabel, "plus", () -> host.sendCli("newcli", "claude", effectiveDir));
            option(s, "Open Antigravity in " + dirLabel, "plus", () -> host.sendCli("newcli", "agy", effectiveDir));
        }

        present(s, false);
    }

    static String shortDirName(String path) {
        if (path == null || path.isEmpty() || path.equals("~") || path.equals(TermuxBridge.HOME)) {
            return "~";
        }
        String p = path.endsWith("/") && path.length() > 1 ? path.substring(0, path.length() - 1) : path;
        int slash = p.lastIndexOf('/');
        return slash >= 0 && slash < p.length() - 1 ? p.substring(slash + 1) : p;
    }
}
