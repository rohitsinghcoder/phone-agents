package dev.rohit.phoneagents;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Phone Agents coordinator activity: OLED dark Operate UI with zero external dependencies. */
public class Main extends Activity {
    static final long FRESH_MS = 30_000L;
    static final String TERMUX_BACKGROUND =
            "Termux did not come to the front. Open it to check the new tab.";

    UiKit ui;
    Sheets sheets;
    SharedPreferences prefs;
    DateFormat timeFormat;
    final Handler handler = new Handler(Looper.getMainLooper());

    final Drawable[] iconCache = new Drawable[AgentSpec.ALL.length];
    Drawable appIconCache;

    // Chrome views
    FrameLayout windowRoot;
    LinearLayout root;
    LinearLayout headerShell;
    LinearLayout navHost;
    FrameLayout tabTrack;
    View tabPill;
    final TextView[] tabs = new TextView[2];
    ProgressBar busyBar;
    FrameLayout refreshButton;
    Symbol refreshSymbol;
    ValueAnimator refreshSpin;
    ImageView summaryDot;
    TextView summary;
    ScrollView scroll;
    FrameLayout pageHolder;
    LinearLayout page;
    FrameLayout snackbarHost;

    // State
    JSONObject states = new JSONObject();
    JSONObject meta = new JSONObject();
    JSONObject terminals = new JSONObject();
    JSONObject diagnostics = new JSONObject();
    boolean terminalPage;
    boolean returnToTab;
    boolean wake;
    boolean visible;
    boolean loaded;
    boolean refreshAfterReturn;
    boolean openingTermux;
    boolean compactLandscape;
    boolean termuxShutDown;
    String busy = "";
    String problem = "";
    String updated = "";
    String terminalFilter = "all";
    String lastFavLabel = "";
    String previousPinKey = "";
    String copiedHost = "";
    long copiedHostUntil;
    long lastRefresh;
    String deferredNotice = "";
    long deferredUntil;
    String pendingRestoreToken = "";
    AgentSpec nextAgent;
    AgentSpec pendingTerminal;

    TermuxBridge.DispatchHandle activeHandle;
    Runnable timeoutRunnable;
    Runnable snackbarHide;
    final int[] scrollOffsets = new int[2];
    int renderedPage = -1;
    Insets lastInsets = Insets.NONE;
    View activeBusyCard;

    GestureDetector swipeDetector;
    Object backCallback;
    boolean backRegistered;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("preferences", MODE_PRIVATE);
        ui = new UiKit(this);
        sheets = new Sheets(this, ui);
        timeFormat = android.text.format.DateFormat.getTimeFormat(this);
        warmIconCache();

        buildShell();
        setContentView(windowRoot);
        Theme.applyEdgeToEdge(getWindow());
        initSwipeGesture();

        if (state != null) {
            terminalPage = state.getBoolean("terminal_page", false);
            terminalFilter = state.getString("filter", "all");
            updated = state.getString("updated", "");
            loaded = state.getBoolean("loaded", false);
            wake = state.getBoolean("wake", false);
            states = parseJsonObj(state.getString("states_json", "{}"));
            meta = parseJsonObj(state.getString("meta_json", "{}"));
            terminals = parseJsonObj(state.getString("terminals_json", "{}"));
            diagnostics = parseJsonObj(state.getString("diagnostics_json", "{}"));
            pendingRestoreToken = state.getString("pending_token", "");
            busy = state.getString("pending_busy", "");
            nextAgent = AgentSpec.fromId(state.getString("next_agent", ""));
            pendingTerminal = AgentSpec.fromId(state.getString("pending_terminal", ""));
            returnToTab = state.getBoolean("return_to_tab", false);
        }

        handleLaunchIntent(getIntent(), state == null);
        if (!(this instanceof Quick)) {
            Shortcuts.ensureDynamic(this, prefs);
        }

        if (!pendingRestoreToken.isEmpty() && TermuxBridge.pending.containsKey(pendingRestoreToken)) {
            TermuxBridge.pending.put(pendingRestoreToken, new WeakReference<>(this));
            activeHandle = new TermuxBridge.DispatchHandle(pendingRestoreToken, null);
            armTimeout(pendingRestoreToken, TermuxBridge.timeoutFor(busy));
        }
        draw();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent, true);
        if (visible && TermuxBridge.permitted(this)) {
            if ("overview".equals(busy)) clearRequest();
            if (busy.isEmpty()) {
                if (nextAgent != null) send("start", nextAgent.id);
                else if (returnToTab) send("jump-favorite", "all");
                else draw();
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean wantCompact = isCompactLandscape();
        if (wantCompact != compactLandscape) {
            buildHeaderChrome();
        }
        applyAdaptiveMetrics();
        positionTabPill(false);
        draw();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("terminal_page", terminalPage);
        out.putString("filter", terminalFilter);
        out.putString("updated", updated);
        out.putBoolean("loaded", loaded);
        out.putBoolean("wake", wake);
        out.putString("states_json", states.toString());
        out.putString("meta_json", meta.toString());
        out.putString("terminals_json", terminals.toString());
        out.putString("diagnostics_json", diagnostics.toString());
        if (activeHandle != null && activeHandle.token != null && !activeHandle.token.isEmpty()) {
            out.putString("pending_token", activeHandle.token);
            out.putString("pending_busy", busy);
        }
        if (nextAgent != null) out.putString("next_agent", nextAgent.id);
        if (pendingTerminal != null) out.putString("pending_terminal", pendingTerminal.id);
        out.putBoolean("return_to_tab", returnToTab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        syncBackCallback();
        if (TERMUX_BACKGROUND.equals(problem)) {
            problem = "";
        }
        if (!deferredNotice.isEmpty() && SystemClock.elapsedRealtime() < deferredUntil) {
            String msg = deferredNotice;
            deferredNotice = "";
            showNotice(msg);
        } else {
            deferredNotice = "";
        }
        if (!pendingRestoreToken.isEmpty()) {
            String tok = pendingRestoreToken;
            pendingRestoreToken = "";
            TermuxBridge.DeliveredResult buffered = TermuxBridge.takeDelivered(tok);
            if (buffered != null) {
                activeHandle = new TermuxBridge.DispatchHandle(tok, null);
                receive(tok, buffered.result);
                return;
            }
            if (activeHandle == null) {
                busy = "";
            }
        }
        if (!TermuxBridge.permitted(this)) {
            draw();
            return;
        }
        if (!busy.isEmpty()) {
            updateHeader();
            return;
        }
        if (nextAgent != null) {
            send("start", nextAgent.id);
        } else if (returnToTab) {
            send("jump-favorite", "all");
        } else if (!loaded || (prefs.getBoolean("auto", true)
                && (refreshAfterReturn || SystemClock.elapsedRealtime() - lastRefresh >= FRESH_MS))) {
            refresh();
        } else {
            draw();
        }
    }

    @Override
    protected void onPause() {
        visible = false;
        sheets.dismissSecure();
        if (openingTermux) clearRequest();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterBackCallback();
        sheets.dismissAll();
        stopRefreshSpin();
        if (isFinishing() && activeHandle != null) {
            activeHandle.cancel();
            activeHandle = null;
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (swipeDetector != null && !sheets.isShowing() && TermuxBridge.permitted(this)) {
            swipeDetector.onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (Build.VERSION.SDK_INT < 33 && terminalPage && !(this instanceof Quick)) {
            selectPage(false);
            return;
        }
        super.onBackPressed();
    }

    private void handleLaunchIntent(Intent intent, boolean fresh) {
        if (!(this instanceof Quick) || !fresh || intent == null) return;
        String action = intent.getAction();
        if ("favorite".equals(action)) {
            terminalPage = true;
            returnToTab = true;
            nextAgent = null;
            return;
        }
        AgentSpec spec = AgentSpec.fromShortcutAction(action);
        if (spec != null) {
            terminalPage = false;
            returnToTab = false;
            nextAgent = spec;
        }
    }

    private void warmIconCache() {
        appIconCache = getApplicationInfo().loadIcon(getPackageManager());
        for (int i = 0; i < AgentSpec.ALL.length; i++) {
            iconCache[i] = Shortcuts.loadAgentIcon(this, AgentSpec.ALL[i]);
        }
    }

    Drawable cachedLogo(AgentSpec spec) {
        Drawable d = iconCache[spec.ordinal()];
        return d != null ? d : appIconCache;
    }

    private boolean isCompactLandscape() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp >= 680 && c.screenHeightDp < 480 && c.fontScale < 1.25f;
    }

    private void buildShell() {
        windowRoot = new FrameLayout(this);
        windowRoot.setBackgroundColor(Theme.BG);

        root = ui.box(true);
        windowRoot.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        headerShell = ui.box(true);
        ui.add(root, headerShell, -1, -2, 0f, 0, 0);
        buildHeaderChrome();

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);

        pageHolder = new FrameLayout(this);
        page = ui.box(true);
        pageHolder.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));
        scroll.addView(pageHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.add(root, scroll, -1, 0, 1f, 0, 0);

        snackbarHost = new FrameLayout(this);
        snackbarHost.setVisibility(View.GONE);
        FrameLayout.LayoutParams snackLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        windowRoot.addView(snackbarHost, snackLp);

        windowRoot.setOnApplyWindowInsetsListener((v, in) -> {
            lastInsets = Theme.safeArea(in);
            applyAdaptiveMetrics();
            return in;
        });
        applyAdaptiveMetrics();
    }

    private void buildHeaderChrome() {
        headerShell.removeAllViews();
        compactLandscape = isCompactLandscape();

        LinearLayout top = ui.box(false);
        ImageView badge = new ImageView(this);
        badge.setImageDrawable(appIconCache);
        ui.applyRoundedOutline(badge, 9);
        UiKit.markDecorative(badge);
        int badgeSize = compactLandscape ? 32 : 36;
        ui.add(top, badge, badgeSize, badgeSize, 0f, 0, 0);

        TextView title = ui.text("Phone Agents", compactLandscape ? 20 : 24, Theme.FG, true);
        title.setTypeface(ui.titleBold);
        title.setLetterSpacing(-0.025f);
        title.setAutoSizeTextTypeUniformWithConfiguration(15, compactLandscape ? 20 : 24, 1,
                TypedValue.COMPLEX_UNIT_SP);
        title.setMaxLines(1);
        title.setGravity(Gravity.CENTER_VERTICAL);
        UiKit.setHeading(title);
        ui.add(top, title, 0, 48, 1f, 10, 0);

        navHost = ui.box(true);
        buildSegmentedTabs();

        if (compactLandscape) {
            ui.addMargins(top, tabTrack, 248, -2, 0f, 8, 0, 4, 0);
        }

        refreshSymbol = new Symbol("refresh", Theme.FG, ui.dp(21));
        refreshButton = ui.iconButton(refreshSymbol, "Refresh", Theme.SURFACE, Theme.BORDER, 24, this::refresh);
        ui.add(top, refreshButton, 48, 48, 0f, 6, 0);

        FrameLayout settingsBtn = ui.iconButton("settings", "Settings", Theme.FG,
                Theme.SURFACE, Theme.BORDER, 24, () -> sheets.settings(prefs, diagnostics));
        ui.add(top, settingsBtn, 48, 48, 0f, 8, 0);

        ui.add(headerShell, top, -1, -2, 0f, 0, 0);

        if (!compactLandscape) {
            ui.add(navHost, tabTrack, -1, -2, 0f, 0, 12);
        }

        // Fixed-height busy progress bar slot (INVISIBLE when idle to stop GPU ticking; never shifts layout).
        busyBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        busyBar.setIndeterminate(true);
        busyBar.setIndeterminateTintList(ColorStateList.valueOf(Theme.ACCENT));
        busyBar.setProgressTintList(ColorStateList.valueOf(Theme.ACCENT));
        busyBar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        busyBar.setAlpha(0f);
        busyBar.setVisibility(View.INVISIBLE);
        UiKit.markDecorative(busyBar);
        ui.add(navHost, busyBar, -1, 3, 0f, 0, compactLandscape ? 4 : 8);

        LinearLayout summaryRow = ui.box(false);
        summaryRow.setMinimumHeight(ui.dp(24));
        summaryDot = new ImageView(this);
        summaryDot.setImageDrawable(new Symbol("dot", Theme.IDLE_DOT, ui.dp(8)));
        UiKit.markDecorative(summaryDot);
        ui.addMargins(summaryRow, summaryDot, 8, 8, 0f, 3, 0, 7, 0);

        summary = ui.text("", 13, Theme.MUTED, false);
        summary.setFontFeatureSettings("tnum");
        summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        summary.setMaxLines(1);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(summaryRow, summary, 0, -2, 1f, 0, 0);
        ui.add(navHost, summaryRow, -1, -2, 0f, 0, compactLandscape ? 2 : 4);

        ui.add(headerShell, navHost, -1, -2, 0f, 0, 0);
    }

    private void buildSegmentedTabs() {
        tabTrack = new FrameLayout(this);
        tabTrack.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        tabTrack.setBackground(ui.borderedShape(Theme.SURFACE, Theme.BORDER, 1, 16));

        tabPill = new View(this);
        tabPill.setBackground(ui.borderedShape(Theme.CONTROL_SELECTED, Theme.BORDER_ELEVATED, 1, 12));
        UiKit.markDecorative(tabPill);
        tabTrack.addView(tabPill, new FrameLayout.LayoutParams(0, ui.dp(48)));

        LinearLayout tabsRow = ui.box(false);
        UiKit.setTabCollection(tabsRow, 2);
        for (int i = 0; i < 2; i++) {
            final boolean isTerminals = (i == 1);
            TextView tab = ui.text(isTerminals ? "Terminals" : "Agents", 15, Theme.MUTED, true);
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(ui.dp(48));
            tab.setPadding(ui.dp(10), ui.dp(12), ui.dp(10), ui.dp(12));
            tab.setBackground(ui.ripple(Color.TRANSPARENT, 0, 12, false));
            tab.setFocusable(true);
            tab.setClickable(true);
            tab.setOnClickListener(v -> selectPage(isTerminals));
            tabs[i] = tab;
            ui.add(tabsRow, tab, 0, -2, 1f, 0, 0);
        }
        tabTrack.addView(tabsRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        tabsRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int rowW = r - l;
            int rowH = b - t;
            if (rowW <= 0 || rowH <= 0) return;
            int half = rowW / 2;
            ViewGroup.LayoutParams lp = tabPill.getLayoutParams();
            if (lp.width != half || lp.height != rowH) {
                lp.width = half;
                lp.height = rowH;
                tabPill.post(() -> {
                    tabPill.setLayoutParams(lp);
                    positionTabPill(false);
                });
            } else {
                positionTabPill(false);
            }
        });
    }

    private void positionTabPill(boolean animate) {
        if (tabTrack == null || tabPill == null) return;
        int innerW = tabTrack.getWidth() - tabTrack.getPaddingLeft() - tabTrack.getPaddingRight();
        if (innerW <= 0) return;
        float targetX = terminalPage ? (innerW / 2f) : 0f;
        tabPill.animate().cancel();
        if (animate && Theme.motionEnabled(this)) {
            tabPill.animate()
                    .translationX(targetX)
                    .setDuration(200L)
                    .setInterpolator(Theme.emphasizedDecelerate())
                    .start();
        } else {
            tabPill.setTranslationX(targetX);
        }
    }

    private void applyAdaptiveMetrics() {
        Configuration cfg = getResources().getConfiguration();
        int outerPad = ui.dp(cfg.screenWidthDp < 360 ? 12 : 18);
        int topPad = ui.dp(compactLandscape ? 6 : 10);
        headerShell.setPadding(
                outerPad + lastInsets.left,
                topPad + lastInsets.top,
                outerPad + lastInsets.right,
                0);

        int pageMaxW = cfg.screenWidthDp >= 600 ? ui.dp(620) : ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout.LayoutParams pageLp = (FrameLayout.LayoutParams) page.getLayoutParams();
        pageLp.width = pageMaxW;
        page.setLayoutParams(pageLp);
        page.setPadding(
                outerPad + lastInsets.left,
                0,
                outerPad + lastInsets.right,
                ui.dp(24) + lastInsets.bottom);

        FrameLayout.LayoutParams snackLp = (FrameLayout.LayoutParams) snackbarHost.getLayoutParams();
        snackLp.width = cfg.screenWidthDp >= 600 ? ui.dp(500) : ViewGroup.LayoutParams.MATCH_PARENT;
        snackLp.setMargins(
                outerPad + lastInsets.left,
                0,
                outerPad + lastInsets.right,
                ui.dp(14) + lastInsets.bottom);
        snackbarHost.setLayoutParams(snackLp);
    }

    private void initSwipeGesture() {
        final int minDistance = ui.dp(48);
        swipeDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (Math.abs(dx) < minDistance || Math.abs(dx) < Math.abs(dy) * 1.6f) return false;
                if (Math.abs(vx) < 240f) return false;
                if (dx < 0 && !terminalPage) {
                    selectPage(true);
                    return true;
                }
                if (dx > 0 && terminalPage) {
                    selectPage(false);
                    return true;
                }
                return false;
            }
        });
    }

    private void syncBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        boolean shouldRegister = terminalPage && !(this instanceof Quick);
        if (shouldRegister && !backRegistered) {
            backCallback = BackApi33.register(this, () -> selectPage(false));
            backRegistered = true;
        } else if (!shouldRegister && backRegistered) {
            BackApi33.unregister(this, backCallback);
            backCallback = null;
            backRegistered = false;
        }
    }

    private void unregisterBackCallback() {
        if (Build.VERSION.SDK_INT >= 33 && backRegistered) {
            BackApi33.unregister(this, backCallback);
            backCallback = null;
            backRegistered = false;
        }
    }

    private static final class BackApi33 {
        static Object register(Activity activity, Runnable onBack) {
            OnBackInvokedCallback cb = onBack::run;
            activity.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            return cb;
        }

        static void unregister(Activity activity, Object cb) {
            if (cb instanceof OnBackInvokedCallback) {
                activity.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) cb);
            }
        }
    }

    void hapticConfirm(View anchor) {
        int code = Build.VERSION.SDK_INT >= 30
                ? HapticFeedbackConstants.CONFIRM
                : HapticFeedbackConstants.CONTEXT_CLICK;
        anchor.performHapticFeedback(code);
    }

    void showNotice(String message) {
        showSnackbar(message, null, null);
    }

    void showSnackbar(String message, String actionLabel, Runnable action) {
        if (message == null || message.isEmpty()) return;
        if (!visible) {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            return;
        }
        if (snackbarHide != null) handler.removeCallbacks(snackbarHide);
        snackbarHost.removeAllViews();

        LinearLayout bar = ui.box(false);
        bar.setBackground(ui.borderedShape(Theme.SURFACE_ELEVATED, Theme.BORDER_ELEVATED, 1, 14));
        bar.setPadding(ui.dp(16), ui.dp(12), ui.dp(actionLabel != null ? 8 : 16), ui.dp(12));
        bar.setElevation(ui.dp(6));
        bar.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        TextView txt = ui.body(message, 14, Theme.FG);
        ui.add(bar, txt, 0, -2, 1f, 0, 0);

        if (actionLabel != null && action != null) {
            TextView act = ui.text(actionLabel, 14, Theme.ACCENT, true);
            act.setGravity(Gravity.CENTER);
            act.setMinimumHeight(ui.dp(48));
            act.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
            act.setBackground(ui.ripple(Color.TRANSPARENT, 0, 10, false));
            act.setFocusable(true);
            act.setClickable(true);
            act.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
            act.setOnClickListener(v -> {
                hideSnackbar();
                action.run();
            });
            ui.add(bar, act, -2, -2, 0f, 8, 0);
        }

        snackbarHost.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        snackbarHost.setVisibility(View.VISIBLE);
        if (Theme.motionEnabled(this)) {
            snackbarHost.setAlpha(0f);
            snackbarHost.setTranslationY(ui.dp(16));
            snackbarHost.animate().alpha(1f).translationY(0f).setDuration(180L)
                    .setInterpolator(Theme.emphasizedDecelerate()).start();
        } else {
            snackbarHost.setAlpha(1f);
            snackbarHost.setTranslationY(0f);
        }

        snackbarHide = this::hideSnackbar;
        handler.postDelayed(snackbarHide, actionLabel != null ? 4200L : 2600L);
    }

    private void hideSnackbar() {
        if (snackbarHide != null) {
            handler.removeCallbacks(snackbarHide);
            snackbarHide = null;
        }
        if (snackbarHost.getVisibility() != View.VISIBLE) return;
        if (Theme.motionEnabled(this)) {
            snackbarHost.animate().alpha(0f).translationY(ui.dp(12)).setDuration(140L)
                    .withEndAction(() -> snackbarHost.setVisibility(View.GONE)).start();
        } else {
            snackbarHost.setVisibility(View.GONE);
        }
    }

    boolean working() {
        return !busy.isEmpty() && !"overview".equals(busy);
    }

    void clearRequest() {
        if (activeHandle != null) {
            activeHandle.cancel();
            activeHandle = null;
        }
        if (timeoutRunnable != null) {
            handler.removeCallbacks(timeoutRunnable);
            timeoutRunnable = null;
        }
        busy = "";
        pendingRestoreToken = "";
        nextAgent = null;
        pendingTerminal = null;
        returnToTab = false;
        openingTermux = false;
    }

    void fail(String message) {
        problem = message;
        if (!visible) {
            deferredNotice = message;
            deferredUntil = SystemClock.elapsedRealtime() + 60_000L;
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        }
        draw();
    }

    void refresh() {
        send("overview", "all");
    }

    void sendDir(String op, String dir) {
        if (dir == null || dir.isEmpty()) send(op, "~");
        else send(op, dir);
    }

    void sendCli(String op, String agentId, String dir) {
        if (dir == null || dir.isEmpty()) send(op, agentId);
        else send(op, agentId, dir);
    }

    void send(String op, String... args) {
        if (working()) {
            showNotice("Please wait for the current action to finish.");
            return;
        }
        if ("overview".equals(busy)) {
            if ("overview".equals(op)) return;
            clearRequest();
        }

        boolean interactive = TermuxBridge.isInteractive(op);
        busy = op;
        problem = "";

        if (!interactive) {
            try {
                activeHandle = TermuxBridge.dispatch(this, op, args);
            } catch (Exception e) {
                clearRequest();
                fail("Open Termux once and check the Run commands permission.");
                return;
            }
            armTimeout(activeHandle.token, TermuxBridge.timeoutFor(op));

            // Avoid destroying and flickering the existing UI during a background overview refresh.
            if ("overview".equals(op) && loaded) {
                updateHeader();
            } else {
                draw();
            }
        } else {
            refreshAfterReturn = true;
            openingTermux = true;
            draw();
            timeoutRunnable = () -> {
                clearRequest();
                fail(TERMUX_BACKGROUND);
            };
            handler.postDelayed(timeoutRunnable, TermuxBridge.timeoutFor(op));
            try {
                activeHandle = TermuxBridge.dispatch(this, op, args);
            } catch (Exception e) {
                clearRequest();
                fail("Open Termux once and check the Run commands permission.");
            }
        }
    }

    private void armTimeout(String requestToken, long delayMs) {
        if (timeoutRunnable != null) handler.removeCallbacks(timeoutRunnable);
        timeoutRunnable = () -> {
            if (activeHandle != null && requestToken.equals(activeHandle.token)) {
                receive(requestToken, TermuxBridge.Result.timeout());
            }
        };
        handler.postDelayed(timeoutRunnable, delayMs);
    }

    void receive(String replyToken, TermuxBridge.Result res) {
        if (activeHandle == null || !replyToken.equals(activeHandle.token)) return;
        String op = busy;
        AgentSpec targetAgent = nextAgent;
        AgentSpec requestedTerminal = pendingTerminal;
        boolean wasReturnToTab = returnToTab;
        clearRequest();

        if (res.timedOut) {
            fail("Termux timed out. Open Termux once, then tap Refresh.");
            return;
        }
        if (!res.hasOutput()) {
            String diag = res.diagnosticError();
            fail(diag != null ? diag : "No reply from Termux. Open Termux once, then tap Refresh.");
            return;
        }

        try {
            JSONObject result = new JSONObject(res.stdout);
            if (result.has("tabs")) {
                JSONObject clean = new JSONObject()
                        .put("tabs", result.getJSONArray("tabs"))
                        .put("mux", result.optJSONArray("mux") != null ? result.getJSONArray("mux") : new JSONArray())
                        .put("pin", result.optString("pin", ""))
                        .put("pin_mux", result.optString("pin_mux", ""));
                if (result.has("adb_ready")) clean.put("adb_ready", result.optBoolean("adb_ready"));
                terminals = clean;
            } else if (result.has("terminal_error")) {
                terminals = new JSONObject();
                problem = result.getString("terminal_error");
            }
            if (result.has("diagnostics")) {
                JSONObject diagObj = result.optJSONObject("diagnostics");
                if (diagObj != null) diagnostics = diagObj;
            }
            if (result.has("error")) {
                fail(result.getString("error"));
                return;
            }
            if (result.has("agents")) {
                states = result.getJSONObject("agents");
                JSONObject m = result.optJSONObject("meta");
                meta = m != null ? m : new JSONObject();
                wake = result.optBoolean("wake", false);
                loaded = true;
                termuxShutDown = result.optBoolean("shutdown", false);
                lastRefresh = SystemClock.elapsedRealtime();
                refreshAfterReturn = !termuxShutDown && ("pair".equals(op) || "link".equals(op));
                updated = timeFormat.format(new Date());
            }
            updateTileCache();
            draw();

            if (!visible) {
                if ("start".equals(op) && targetAgent != null) {
                    String s = states.optString(targetAgent.id);
                    if (s.startsWith("host ")) {
                        deferredNotice = "Select " + AgentSpec.hostname(s) + " for this phone";
                        deferredUntil = SystemClock.elapsedRealtime() + 60_000L;
                    }
                }
                return;
            }

            if ("findtab".equals(op) && requestedTerminal != null) {
                openTerminal(requestedTerminal);
                return;
            }
            if ("jump-favorite".equals(op) || (wasReturnToTab && result.has("tabs"))) {
                handleFavoriteJumpResponse(result);
                return;
            }
            if ("pin".equals(op)) {
                String newPin = result.optString("pin", "");
                String newPinMux = result.optString("pin_mux", "");
                boolean cleared = newPin.isEmpty() && newPinMux.isEmpty();
                if (cleared && !previousPinKey.isEmpty()) {
                    final String restoreKey = previousPinKey;
                    previousPinKey = "";
                    showSnackbar("Favorite cleared", "Undo", () -> send("pin", restoreKey));
                } else {
                    previousPinKey = "";
                    showNotice(cleared ? "Favorite cleared" : "Favorite saved");
                }
            }
            if ("detach".equals(op)) {
                showNotice("Session detached");
            }
            if ("alerts-mute".equals(op)) {
                boolean muted = diagnostics.optBoolean("alerts_muted", false);
                showNotice(muted ? "Termux agent alerts muted" : "Termux agent alerts enabled");
            }
            if ("shutdown-termux".equals(op) || result.optBoolean("shutdown", false)) {
                showNotice("Termux shut down · all sessions closed");
            }
            if (result.has("link")) {
                String code = result.optString("link", "");
                if (TermuxBridge.openCodexPairLink(this, code)) {
                    if (this instanceof Quick) finish();
                } else {
                    send("pair", AgentSpec.CODEX.id);
                }
                return;
            }
            if (result.has("pair")) {
                String code = result.optString("pair", "");
                if (!code.trim().isEmpty()) {
                    sheets.pairDialog(code.trim());
                } else {
                    fail("Codex did not return a pairing code.");
                }
                return;
            }
            if (targetAgent != null && ("start".equals(op) || "restart".equals(op))) {
                handlePostStart(targetAgent);
            }
        } catch (Exception e) {
            String diag = res.diagnosticError();
            fail(diag != null ? diag : "Unexpected reply from Termux. Tap Refresh to try again.");
        }
    }

    private void handleFavoriteJumpResponse(JSONObject result) {
        if (result.optBoolean("jumped", false)) {
            openTermuxNow();
            if (this instanceof Quick) finish();
            return;
        }
        String mode = result.optString("mode", "");
        if ("mux".equals(mode)) {
            String muxKey = result.optString("mux_key", result.optString("key", ""));
            if (!muxKey.isEmpty()) {
                send("mux", muxKey);
                return;
            }
        } else if ("tab".equals(mode)) {
            String tabKey = result.optString("key", result.optString("pin", ""));
            if (!tabKey.isEmpty()) {
                jump(tabKey);
                return;
            }
        } else if ("none".equals(mode)) {
            terminalPage = true;
            fail("No favorite is available. Star a live tab or session below.");
            return;
        }
        // Fallback for backend payloads without mode/jumped
        String pinMux = result.optString("pin_mux", "");
        if (!pinMux.isEmpty()) {
            send("mux", pinMux);
            return;
        }
        String pin = result.optString("pin", "");
        if (pin.isEmpty()) {
            terminalPage = true;
            fail("No favorite is available. Star a live tab below.");
        } else {
            jump(pin);
        }
    }

    private void handlePostStart(AgentSpec spec) {
        String s = states.optString(spec.id, "");
        if ("pair".equals(s)) {
            send("link", AgentSpec.CODEX.id);
            return;
        }
        if ("login".equals(s)) {
            sheets.claudeLogin();
            return;
        }
        if (AgentSpec.isReady(s)) {
            if (s.startsWith("host ")) {
                String msg = "Select " + AgentSpec.hostname(s) + " for this phone";
                if (this instanceof Quick) {
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                } else {
                    showNotice(msg);
                }
            }
            openAgentApp(spec);
        } else if (AgentSpec.isRestartableError(s) || "unverified".equals(s)) {
            showNotice("Check your connection. Tap Restart to try again.");
        } else if ("connecting".equals(s)) {
            showNotice("Still connecting. Refresh in a few seconds.");
        } else if ("prompt".equals(s)) {
            fail("Open Antigravity in Termux to review the prompt.");
        } else if ("missing".equals(s)) {
            fail("Install the Claude CLI in Termux, then refresh.");
        } else if ("auth-unavailable".equals(s)) {
            fail("Could not check Claude sign-in. Try again in Termux.");
        } else {
            fail(spec.name + " did not start. Check its setup in Termux.");
        }
    }

    void openAgentApp(AgentSpec spec) {
        String err = TermuxBridge.openApp(this, spec.appPackage, spec.targetApp);
        if (err != null) {
            showNotice(err);
            return;
        }
        if (this instanceof Quick) finish();
    }

    void openTermuxNow() {
        String err = TermuxBridge.openTermux(this);
        if (err != null) showNotice(err);
    }

    void confirmShutdownTermux() {
        int activeAgents = 0;
        for (AgentSpec spec : AgentSpec.ALL) {
            if (AgentSpec.isLive(states.optString(spec.id, "off"))) activeAgents++;
        }
        JSONArray tabList = terminals.optJSONArray("tabs");
        int liveTabs = tabList == null ? 0 : tabList.length();
        int detachedMux = countDetachedMux();
        sheets.shutdownTermuxConfirm(activeAgents, liveTabs, detachedMux);
    }

    void openNotificationSettings() {
        Intent channel = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, TermuxBridge.TERMUX_PKG)
                .putExtra(Settings.EXTRA_CHANNEL_ID, "termux_notification_channel");
        Intent app = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, TermuxBridge.TERMUX_PKG);
        for (Intent intent : new Intent[]{channel, app}) {
            try {
                startActivity(intent);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {}
        }
        showNotice("In Android Settings, open Termux notifications and choose Termux App.");
    }

    void pinAgent(AgentSpec spec) {
        if (!Shortcuts.pin(this, Shortcuts.agentShortcut(this, spec))) {
            showNotice("Long-press Phone Agents on your home screen and drag out the shortcut.");
        }
    }

    void pinFavorite() {
        if (!Shortcuts.pin(this, Shortcuts.favoriteShortcut(this, lastFavLabel))) {
            showNotice("Long-press Phone Agents on your home screen and drag out the shortcut.");
        }
    }

    void copyHostname(String hostname) {
        if (hostname == null || hostname.isEmpty()) return;
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Antigravity hostname", hostname));
        }
        hapticConfirm(root);
        copiedHost = hostname;
        copiedHostUntil = SystemClock.elapsedRealtime() + 1800L;
        draw();
        handler.postDelayed(() -> {
            if (SystemClock.elapsedRealtime() >= copiedHostUntil && !copiedHost.isEmpty()) {
                copiedHost = "";
                draw();
            }
        }, 1850L);
        if (Build.VERSION.SDK_INT < 33) {
            showNotice("Copied " + hostname);
        }
    }

    void selectPage(boolean terminalsView) {
        if (terminalPage == terminalsView) return;
        if (renderedPage >= 0) scrollOffsets[renderedPage] = scroll.getScrollY();
        terminalPage = terminalsView;
        syncBackCallback();
        if (prefs.getBoolean("haptic", false)) {
            navHost.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        positionTabPill(true);
        draw();
        if (Theme.motionEnabled(this)) {
            page.setAlpha(0f);
            page.animate().alpha(1f).setDuration(150L)
                    .setInterpolator(Theme.emphasizedDecelerate()).start();
        }
    }

    void findTerminal(AgentSpec spec) {
        if (working()) {
            showNotice("Please wait for the current action to finish.");
            return;
        }
        pendingTerminal = spec;
        send("findtab", spec.id);
    }

    void openTerminal(AgentSpec spec) {
        JSONArray tabList = terminals.optJSONArray("tabs");
        JSONArray muxList = terminals.optJSONArray("mux");
        if (tabList == null || muxList == null) {
            fail("Could not find terminals. Tap Refresh to retry.");
            return;
        }
        String favorite = terminals.optString("pin", "");
        String match = "";
        String fallbackMatch = "";
        for (int n = 0; n < tabList.length(); n++) {
            JSONObject tab = tabList.optJSONObject(n);
            if (tab == null) continue;
            boolean matchesAgent = spec.id.equals(tab.optString("agent"))
                    || spec.cliLabel.equals(tab.optString("title"));
            if (!matchesAgent) continue;
            String key = tab.optString("key");
            String mode = tab.optString("mode", "");
            if ("agentview".equals(mode) || "resume".equals(mode)) {
                if (fallbackMatch.isEmpty() || key.equals(favorite)) fallbackMatch = key;
                continue;
            }
            if (match.isEmpty() || key.equals(favorite)) match = key;
        }
        if (match.isEmpty()) match = fallbackMatch;
        if (!match.isEmpty()) {
            jump(match);
            return;
        }
        if (spec == AgentSpec.AGY) {
            for (int n = 0; n < muxList.length(); n++) {
                JSONObject session = muxList.optJSONObject(n);
                if (session == null) continue;
                boolean matchesAgy = "phone-agents".equals(session.optString("server"))
                        && (spec.id.equals(session.optString("agent"))
                        || spec.cliLabel.equals(session.optString("title")));
                if (matchesAgy) {
                    String tab = session.optString("tab", "");
                    if (tab.isEmpty()) send("mux", session.optString("key"));
                    else jump(tab);
                    return;
                }
            }
        }
        if (spec == AgentSpec.CODEX) {
            sheets.codexCliPicker();
        } else {
            send("newcli", spec.id);
        }
    }

    void openTerminalRow(JSONObject item, boolean isMux) {
        String key = item.optString("key");
        String tab = isMux ? item.optString("tab", "") : key;
        if (tab.isEmpty()) send("mux", key);
        else jump(tab);
    }

    void toggleFavorite(String pinTarget, boolean currentlyPinned) {
        if (currentlyPinned) {
            previousPinKey = pinTarget;
            send("pin", "none");
        } else {
            previousPinKey = "";
            send("pin", pinTarget);
        }
    }

    void jump(String key) {
        if (key == null || key.isEmpty()) {
            fail("Choose a live tab first.");
            return;
        }
        send("jump", key);
        if ("jump".equals(busy)) {
            openTermuxNow();
            if (this instanceof Quick) finish();
        }
    }

    private void updateTileCache() {
        int running = 0;
        int attention = 0;
        for (AgentSpec spec : AgentSpec.ALL) {
            String s = states.optString(spec.id, "off");
            if (AgentSpec.isReady(s) || "connecting".equals(s)) running++;
            else if (AgentSpec.needsAction(s) || AgentSpec.isError(s)) attention++;
            else if (AgentSpec.isLive(s)) running++;
        }

        String favLabel = "";
        int favNum = 0;
        boolean favMux = false;
        String pin = terminals.optString("pin", "");
        String pinMux = terminals.optString("pin_mux", "");
        JSONArray tabList = terminals.optJSONArray("tabs");
        JSONArray muxList = terminals.optJSONArray("mux");

        if (!pin.isEmpty() && tabList != null) {
            for (int i = 0; i < tabList.length(); i++) {
                JSONObject t = tabList.optJSONObject(i);
                if (t != null && pin.equals(t.optString("key"))) {
                    favLabel = t.optString("title", "");
                    favNum = t.optInt("number", 0);
                    break;
                }
            }
        } else if (!pinMux.isEmpty() && muxList != null) {
            for (int i = 0; i < muxList.length(); i++) {
                JSONObject m = muxList.optJSONObject(i);
                if (m != null && pinMux.equals(m.optString("key"))) {
                    favLabel = m.optString("title", "");
                    favMux = true;
                    break;
                }
            }
        }

        boolean favChanged = !favLabel.equals(lastFavLabel);
        lastFavLabel = favLabel;

        prefs.edit()
                .putInt("tile_running", running)
                .putInt("tile_attention", attention)
                .putString("tile_fav_label", favLabel)
                .putInt("tile_fav_num", favNum)
                .putBoolean("tile_fav_mux", favMux)
                .apply();

        AgentsTile.requestUpdate(this);
        TerminalTile.requestUpdate(this);
        if (favChanged && !(this instanceof Quick)) {
            Shortcuts.updateFavoriteLabel(this, favLabel);
        }
    }

    private void startRefreshSpin() {
        if (!Theme.motionEnabled(this)) return;
        if (refreshSpin != null && refreshSpin.isRunning()) return;
        refreshSpin = ValueAnimator.ofFloat(0f, 360f);
        refreshSpin.setDuration(900L);
        refreshSpin.setRepeatCount(ValueAnimator.INFINITE);
        refreshSpin.setInterpolator(new LinearInterpolator());
        refreshSpin.addUpdateListener(anim -> {
            if (refreshSymbol != null) {
                refreshSymbol.setAngle((Float) anim.getAnimatedValue());
            }
        });
        refreshSpin.start();
    }

    private void stopRefreshSpin() {
        if (refreshSpin != null) {
            refreshSpin.cancel();
            refreshSpin = null;
        }
        if (refreshSymbol != null) refreshSymbol.setAngle(0f);
    }

    void updateHeader() {
        boolean allowed = TermuxBridge.permitted(this);
        navHost.setVisibility(allowed ? View.VISIBLE : View.GONE);
        if (compactLandscape) tabTrack.setVisibility(allowed ? View.VISIBLE : View.GONE);
        refreshButton.setVisibility(allowed ? View.VISIBLE : View.GONE);

        boolean idle = busy.isEmpty();
        refreshButton.setEnabled(idle);
        refreshButton.setAlpha(idle ? 1f : 0.65f);
        UiKit.setStateDesc(refreshButton, idle ? "" : "Refreshing");

        if (!idle) {
            startRefreshSpin();
            boolean motion = Theme.motionEnabled(this);
            busyBar.animate().cancel();
            busyBar.setVisibility(View.VISIBLE);
            busyBar.setIndeterminate(motion);
            if (!motion) busyBar.setProgress(100);
            busyBar.animate().alpha(motion ? 1f : 0.7f).setDuration(motion ? 150L : 0L).start();
        } else {
            stopRefreshSpin();
            busyBar.animate().cancel();
            if (busyBar.getVisibility() == View.VISIBLE) {
                if (Theme.motionEnabled(this)) {
                    busyBar.animate().alpha(0f).setDuration(150L)
                            .withEndAction(() -> busyBar.setVisibility(View.INVISIBLE)).start();
                } else {
                    busyBar.setAlpha(0f);
                    busyBar.setVisibility(View.INVISIBLE);
                }
            }
        }

        for (int i = 0; i < 2; i++) {
            boolean selected = terminalPage == (i == 1);
            tabs[i].setTextColor(selected ? Theme.FG : Theme.MUTED);
            UiKit.setTabItem(tabs[i], i, selected);
        }
        positionTabPill(false);

        int runningCount = 0;
        int alertCount = 0;
        boolean hasError = false;
        for (AgentSpec spec : AgentSpec.ALL) {
            String s = states.optString(spec.id, "off");
            if (AgentSpec.isReady(s) || "connecting".equals(s)) runningCount++;
            else if (AgentSpec.isLive(s)) runningCount++;
            if (AgentSpec.needsAction(s)) alertCount++;
            if (AgentSpec.isError(s)) {
                alertCount++;
                hasError = true;
            }
        }

        int dotColor;
        String message;
        switch (busy) {
            case "overview":
                dotColor = Theme.ACCENT;
                message = loaded ? "Refreshing…" : "Checking sessions…";
                break;
            case "terminals":
            case "findtab":
                dotColor = Theme.ACCENT;
                message = "Finding terminal…";
                break;
            case "link":
            case "pair":
                dotColor = Theme.ACCENT;
                message = "Preparing pairing…";
                break;
            case "pin":
                dotColor = Theme.ACCENT;
                message = "Saving favorite…";
                break;
            case "detach":
                dotColor = Theme.ACCENT;
                message = "Detaching session…";
                break;
            case "alerts-mute":
                dotColor = Theme.ACCENT;
                message = "Updating alerts…";
                break;
            case "jump":
            case "jump-favorite":
                dotColor = Theme.ACCENT;
                message = "Switching tab…";
                break;
            case "login":
            case "mux":
            case "attach":
            case "newcli":
            case "resumecli":
            case "newshell":
                dotColor = Theme.ACCENT;
                message = "Opening Termux…";
                break;
            case "stop":
                dotColor = Theme.WARN;
                message = "Stopping…";
                break;
            case "shutdown-termux":
                dotColor = Theme.ERR;
                message = "Shutting down Termux…";
                break;
            case "restart":
                dotColor = Theme.ACCENT;
                message = "Restarting " + (nextAgent == null ? "agent" : nextAgent.name) + "…";
                break;
            case "start":
                dotColor = Theme.ACCENT;
                message = "Starting " + (nextAgent == null ? "agent" : nextAgent.name) + "…";
                break;
            default:
                if (terminalPage) {
                    JSONArray tabList = terminals.optJSONArray("tabs");
                    int tabCount = tabList == null ? 0 : tabList.length();
                    int detachedCount = countDetachedMux();
                    if (!loaded && tabList == null) {
                        message = "Termux";
                    } else if (detachedCount > 0) {
                        message = tabCount + (tabCount == 1 ? " tab" : " tabs")
                                + " · " + detachedCount + " detached";
                    } else {
                        message = tabCount == 0 ? "No live tabs"
                                : tabCount + (tabCount == 1 ? " tab" : " tabs");
                    }
                    if (terminals.optBoolean("adb_ready", false)) {
                        message += " · ADB ready";
                    }
                    dotColor = tabCount > 0 ? Theme.OK : Theme.IDLE_DOT;
                } else {
                    if (!loaded) {
                        message = "Termux";
                        dotColor = Theme.IDLE_DOT;
                    } else if (termuxShutDown) {
                        message = "Termux shut down";
                        dotColor = Theme.IDLE_DOT;
                    } else {
                        message = runningCount + " running";
                        if (alertCount > 0) {
                            message += " · " + alertCount + (alertCount == 1 ? " alert" : " alerts");
                        }
                        dotColor = hasError ? Theme.ERR
                                : alertCount > 0 ? Theme.WARN
                                : runningCount > 0 ? Theme.OK : Theme.IDLE_DOT;
                    }
                }
                if (!updated.isEmpty()) message += "  ·  Checked " + updated;
                break;
        }
        summaryDot.setImageDrawable(new Symbol("dot", dotColor, ui.dp(8)));
        summary.setText(message);
    }

    void draw() {
        updateHeader();
        if (renderedPage >= 0 && !page.isLayoutRequested()) {
            scrollOffsets[renderedPage] = scroll.getScrollY();
        }
        renderedPage = terminalPage ? 1 : 0;
        if (!problem.isEmpty()) scrollOffsets[renderedPage] = 0;

        activeBusyCard = null;
        page.removeAllViews();
        renderPage();
        if (working()) {
            UiKit.disableActions(page, activeBusyCard, false);
        }

        final int targetScroll = scrollOffsets[renderedPage];
        scroll.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                scroll.scrollTo(0, targetScroll);
                return true;
            }
        });
    }

    private void renderPage() {
        if (!TermuxBridge.permitted(this)) {
            renderPermissionOnboarding();
            return;
        }
        if (!problem.isEmpty()) {
            renderProblemBanner();
        }
        if (terminalPage) {
            renderTerminalsPage();
        } else {
            renderAgentsPage();
        }
    }

    private void renderPermissionOnboarding() {
        LinearLayout card = ui.box(true);
        card.setBackground(ui.borderedShape(Theme.SURFACE, Theme.BORDER, 1, 20));
        card.setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(20));

        TextView heading = ui.semibold("Connect to Termux", 20, Theme.FG);
        UiKit.setHeading(heading);
        ui.add(card, heading, -1, -2, 0f, 0, 0);

        ui.add(card, ui.body(
                "Allow Phone Agents to run local commands in Termux so it can start, check, and switch your agent sessions.",
                14, Theme.MUTED), -1, -2, 0f, 0, 10);

        LinearLayout allowBtn = ui.actionButton("Allow Termux access", "open", Theme.INK, Theme.INK,
                Theme.CTA_PRIMARY_BG, 0, true, false,
                () -> requestPermissions(new String[]{TermuxBridge.PERM}, 1));
        ui.add(card, allowBtn, -1, -2, 0f, 0, 20);

        LinearLayout settingsBtn = ui.actionButton("App settings", "settings", Theme.FG, Theme.MUTED,
                Theme.CONTROL, 0, false, false,
                () -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))));
        ui.add(card, settingsBtn, -1, -2, 0f, 0, 10);

        ui.add(card, ui.body(
                "Requires allow-external-apps = true in ~/.termux/termux.properties.",
                12, Theme.MUTED), -1, -2, 0f, 2, 14);

        ui.add(page, card, -1, -2, 0f, 0, 18);
    }

    private void renderProblemBanner() {
        boolean isTermuxBg = TERMUX_BACKGROUND.equals(problem);
        String lower = problem.toLowerCase(Locale.US);
        boolean suggestTermux = isTermuxBg || lower.contains("termux") || lower.contains("setup")
                || lower.contains("claude cli");
        boolean suggestRefresh = !isTermuxBg && (lower.contains("refresh") || lower.contains("try again")
                || lower.contains("timed out") || lower.contains("reply"));
        boolean isError = lower.contains("failed") || lower.contains("could not") || lower.contains("timed out")
                || lower.contains("invalid") || lower.contains("no reply");

        String primaryLbl = suggestTermux ? "Open Termux" : (suggestRefresh ? "Refresh" : null);
        Runnable primaryAct = suggestTermux ? this::openTermuxNow : (suggestRefresh ? this::refresh : null);
        String secondaryLbl = (suggestTermux && suggestRefresh) ? "Refresh" : null;
        Runnable secondaryAct = (suggestTermux && suggestRefresh) ? this::refresh : null;

        LinearLayout banner = ui.bannerCard(problem, isError, primaryLbl, primaryAct,
                secondaryLbl, secondaryAct, () -> {
                    problem = "";
                    draw();
                });
        ui.add(page, banner, -1, -2, 0f, 0, 10);
    }

    private void renderAgentsPage() {
        if (!loaded && !busy.isEmpty()) {
            for (int i = 0; i < 3; i++) {
                ui.add(page, ui.skeletonCard(true), -1, -2, 0f, 0, i == 0 ? 10 : 12);
            }
            return;
        }

        int activeCount = 0;
        for (int i = 0; i < AgentSpec.ALL.length; i++) {
            AgentSpec spec = AgentSpec.ALL[i];
            if (AgentSpec.isLive(states.optString(spec.id, "off"))) activeCount++;
            renderAgentCard(spec, i == 0 ? 10 : 12);
        }

        // Home screen shortcuts row
        LinearLayout tools = ui.box(false);
        tools.setBackground(ui.ripple(Theme.SURFACE, Theme.BORDER, 18, false));
        tools.setPadding(ui.dp(16), ui.dp(14), ui.dp(14), ui.dp(14));
        tools.setMinimumHeight(ui.dp(58));
        tools.setFocusable(true);
        tools.setClickable(true);
        tools.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
        tools.setOnClickListener(v -> sheets.shortcuts(lastFavLabel));

        ImageView pinIcon = new ImageView(this);
        pinIcon.setImageDrawable(new Symbol("pin", Theme.ACCENT, ui.dp(20)));
        UiKit.markDecorative(pinIcon);
        ui.addMargins(tools, pinIcon, 20, 20, 0f, 0, 0, 12, 0);

        ui.add(tools, ui.text("Home screen shortcuts", 15, Theme.FG, true), 0, -2, 1f, 0, 0);

        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(new Symbol("next", Theme.MUTED, ui.dp(18)));
        UiKit.markDecorative(chevron);
        ui.add(tools, chevron, 18, 18, 0f, 8, 0);
        ui.add(page, tools, -1, -2, 0f, 0, 18);

        if (activeCount > 0) {
            LinearLayout stopAll = ui.actionButton("Stop all agents", "stop", Theme.ERR_FG, Theme.ERR,
                    Theme.ERR_BG, Theme.ERR_BORDER, false, true, () -> sheets.stopConfirm(null));
            ui.add(page, stopAll, -1, -2, 0f, 0, 12);
        }

        if (loaded && !termuxShutDown) {
            int shutdownBg = activeCount > 0 ? Theme.SURFACE : Theme.ERR_BG;
            LinearLayout shutdownBtn = ui.actionButton("Shut down Termux", "power", Theme.ERR_FG, Theme.ERR,
                    shutdownBg, Theme.ERR_BORDER, false, true, this::confirmShutdownTermux);
            ui.add(page, shutdownBtn, -1, -2, 0f, 0, 10);
        }

        if (loaded) {
            LinearLayout foot = ui.box(false);
            foot.setGravity(Gravity.CENTER);
            String footText = activeCount == 0
                    ? "Wake lock starts with your first session"
                    : wake ? "Automatic wake lock · Releases when all stop" : "Wake lock unavailable";
            int lockColor = (activeCount > 0 && wake) ? Theme.OK : Theme.SUBTLE;
            ImageView lockIcon = new ImageView(this);
            lockIcon.setImageDrawable(new Symbol("lock", lockColor, ui.dp(14)));
            UiKit.markDecorative(lockIcon);
            ui.addMargins(foot, lockIcon, 14, 14, 0f, 0, 0, 6, 0);
            TextView footLabel = ui.text(footText, 13, Theme.MUTED, false);
            footLabel.setGravity(Gravity.CENTER);
            ui.add(foot, footLabel, -2, -2, 0f, 0, 0);
            ui.add(page, foot, -1, -2, 0f, 0, 16);
        }
    }

    private void renderAgentCard(AgentSpec spec, int topMarginDp) {
        String s = states.optString(spec.id, "off");
        boolean active = AgentSpec.isLive(s);
        boolean ready = AgentSpec.isReady(s);
        boolean warn = AgentSpec.needsAction(s);
        boolean err = AgentSpec.isError(s);
        boolean connecting = "connecting".equals(s);
        boolean waiting = spec == nextAgent
                || (spec == AgentSpec.CODEX && ("link".equals(busy) || "pair".equals(busy)));
        String hostname = spec == AgentSpec.AGY ? AgentSpec.hostname(s) : "";

        // Parse optional enriched metadata for this agent
        JSONObject agentMeta = meta.optJSONObject(spec.id);
        String metaDetail = extractMetaDetail(spec, s, agentMeta);
        boolean approvalNeeded = agentMeta != null && (agentMeta.optBoolean("approval", false)
                || agentMeta.optBoolean("waiting_approval", false)
                || agentMeta.optBoolean("needs_attention", false)
                || "waiting".equals(agentMeta.optString("activity", "")));
        String serverName = agentMeta != null
                ? firstNonEmpty(agentMeta.optString("server_name", ""), agentMeta.optString("serverName", ""))
                : "";

        int cardBg = (ready || connecting || waiting) ? Theme.SURFACE_ACTIVE : Theme.SURFACE;
        int cardBorder = err ? Theme.ERR_BORDER
                : (warn || approvalNeeded) ? Theme.WARN_BORDER
                : (ready || connecting || waiting) ? Theme.BORDER_ACTIVE : Theme.BORDER;

        Configuration cfg = getResources().getConfiguration();
        int pad = ui.dp(cfg.screenWidthDp < 360 ? 14 : 16);

        LinearLayout card = ui.box(true);
        card.setBackground(ui.borderedShape(cardBg, cardBorder, 1, 20));
        card.setPadding(pad, pad, pad, pad);
        if (waiting) activeBusyCard = card;

        // Top header row: icon + title/status + more menu
        LinearLayout header = ui.box(false);
        ImageView appIcon = new ImageView(this);
        appIcon.setImageDrawable(cachedLogo(spec));
        ui.applyRoundedOutline(appIcon, 12);
        UiKit.markDecorative(appIcon);
        ui.add(header, appIcon, 46, 46, 0f, 0, 0);

        LinearLayout labelCol = ui.box(true);
        TextView name = ui.semibold(spec.name, 18, Theme.FG);
        ui.add(labelCol, name, -1, -2, 0f, 0, 0);

        // Status pill / copyable hostname chip
        String statusText = AgentSpec.statusText(s, loaded, !problem.isEmpty());
        if (spec == AgentSpec.CODEX && "connected".equals(s) && !serverName.isEmpty()) {
            statusText = "Paired · " + serverName;
        }
        if (approvalNeeded) {
            statusText = "Waiting for approval";
        }

        if (!hostname.isEmpty() && !approvalNeeded) {
            boolean justCopied = hostname.equals(copiedHost) && SystemClock.elapsedRealtime() < copiedHostUntil;
            String chipText = justCopied ? "Copied · " + hostname : hostname;
            LinearLayout hostPill = ui.statusPill(
                    chipText, Theme.OK, Theme.OK_FG, Theme.OK_BG, Theme.OK_BORDER,
                    true, justCopied ? "check" : "copy", Theme.OK,
                    () -> copyHostname(hostname));
            hostPill.setContentDescription("Copy Antigravity hostname " + hostname);
            ui.add(labelCol, hostPill, -2, -2, 0f, 0, 6);
            ui.expandTouchTarget(labelCol, hostPill, 48);
        } else if (ready && !approvalNeeded) {
            LinearLayout pill = ui.statusPill(statusText, Theme.OK, Theme.OK_FG,
                    Theme.OK_BG, Theme.OK_BORDER, false, null, 0, null);
            ui.add(labelCol, pill, -2, -2, 0f, 0, 6);
        } else if (connecting || waiting) {
            LinearLayout pill = ui.statusPill(statusText, Theme.ACCENT, Theme.ACCENT_FG,
                    Theme.ACCENT_BG, Theme.ACCENT_BORDER, false, null, 0, null);
            if (Theme.motionEnabled(this) && pill.getChildCount() > 0) {
                UiKit.attachPulse(pill.getChildAt(0));
            }
            ui.add(labelCol, pill, -2, -2, 0f, 0, 6);
        } else if (warn || approvalNeeded) {
            LinearLayout pill = ui.statusPill(statusText, Theme.WARN, Theme.WARN_FG,
                    Theme.WARN_BG, Theme.WARN_BORDER, false, null, 0, null);
            ui.add(labelCol, pill, -2, -2, 0f, 0, 6);
        } else if (err) {
            LinearLayout pill = ui.statusPill(statusText, Theme.ERR, Theme.ERR_FG,
                    Theme.ERR_BG, Theme.ERR_BORDER, false, null, 0, null);
            ui.add(labelCol, pill, -2, -2, 0f, 0, 6);
        } else {
            LinearLayout idleRow = ui.box(false);
            ImageView dot = new ImageView(this);
            dot.setImageDrawable(new Symbol("dot", Theme.IDLE_DOT, ui.dp(8)));
            UiKit.markDecorative(dot);
            ui.addMargins(idleRow, dot, 8, 8, 0f, 2, 0, 6, 0);
            ui.add(idleRow, ui.text(statusText, 13, Theme.MUTED, false), -2, -2, 0f, 0, 0);
            ui.add(labelCol, idleRow, -1, -2, 0f, 0, 6);
        }

        if (!metaDetail.isEmpty()) {
            TextView detailView = ui.text(metaDetail, 12, Theme.MUTED, false);
            detailView.setMaxLines(1);
            detailView.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(labelCol, detailView, -1, -2, 0f, 2, 5);
        }

        ui.addMargins(header, labelCol, 0, -2, 1f, 13, 0, 8, 0);

        FrameLayout moreBtn = ui.iconButton("more", spec.name + " options", Theme.MUTED,
                Color.TRANSPARENT, 0, 24, () -> sheets.agentMore(spec, s, active, hostname));
        ui.add(header, moreBtn, 48, 48, 0f, 0, 0);
        ui.add(card, header, -1, -2, 0f, 0, 0);

        // Action row (responsive 2-row stack at 1.25x+ font scale or <350dp width!)
        String primaryTitle = AgentSpec.primaryLabel(spec, s, waiting, busy);
        boolean primaryReady = ready && !waiting;
        boolean primaryAttention = (warn || approvalNeeded) && !waiting;
        boolean primaryRestart = AgentSpec.isRestartableError(s) && !waiting;

        View primaryBtn;
        if (waiting) {
            primaryBtn = ui.busyButton(primaryTitle, Theme.ACCENT_FG, Theme.ACCENT_BG, Theme.ACCENT_BORDER);
        } else {
            int pFg = primaryReady ? Theme.INK
                    : primaryAttention ? Theme.WARN_FG
                    : primaryRestart ? Theme.ERR_FG : Theme.FG;
            int pIcon = primaryReady ? Theme.INK
                    : primaryAttention ? Theme.WARN
                    : primaryRestart ? Theme.ERR : Theme.FG;
            int pBg = primaryReady ? Theme.CTA_PRIMARY_BG
                    : primaryAttention ? Theme.WARN_BG
                    : primaryRestart ? Theme.ERR_BG : Theme.CONTROL;
            int pStroke = primaryReady ? 0
                    : primaryAttention ? Theme.WARN_BORDER
                    : primaryRestart ? Theme.ERR_BORDER : 0;

            boolean needsRefresh = "unverified".equals(s) || "connecting".equals(s);
            primaryBtn = ui.actionButton(primaryTitle, AgentSpec.primaryIcon(s),
                    pFg, pIcon, pBg, pStroke, primaryReady, true, () -> {
                        if ("pair".equals(s)) {
                            send("link", AgentSpec.CODEX.id);
                        } else if (needsRefresh) {
                            refresh();
                        } else if ("login".equals(s)) {
                            sheets.claudeLogin();
                        } else if ("prompt".equals(s)) {
                            findTerminal(spec);
                        } else if (primaryRestart) {
                            nextAgent = spec;
                            send("restart", spec.id);
                        } else if (working()) {
                            showNotice("Please wait for the current action to finish.");
                        } else {
                            nextAgent = spec;
                            send("start", spec.id);
                        }
                    });
        }
        primaryBtn.setContentDescription(spec.openDescription(primaryTitle, s));

        LinearLayout termuxBtn = ui.actionButton("Termux", "terminal", Theme.FG, Theme.MUTED,
                Theme.CONTROL, 0, false, true, () -> findTerminal(spec));
        termuxBtn.setMinimumWidth(ui.dp(96));
        termuxBtn.setContentDescription("Open " + spec.name + " in Termux");

        FrameLayout stopBtn = active
                ? ui.iconButton("stop", "Stop " + spec.name, Theme.ERR,
                Theme.ERR_BG, Theme.ERR_BORDER, 13, () -> sheets.stopConfirm(spec))
                : null;

        boolean stackRows = cfg.fontScale >= 1.25f || cfg.screenWidthDp < 350;
        if (stackRows) {
            ui.add(card, primaryBtn, -1, -2, 0f, 0, 14);
            LinearLayout row2 = ui.box(false);
            ui.add(row2, termuxBtn, 0, -2, 1f, 0, 0);
            if (stopBtn != null) ui.add(row2, stopBtn, 48, 48, 0f, 8, 0);
            ui.add(card, row2, -1, -2, 0f, 0, 8);
        } else {
            LinearLayout row = ui.box(false);
            ui.add(row, primaryBtn, 0, -2, 1f, 0, 0);
            ui.add(row, termuxBtn, -2, -2, 0f, 8, 0);
            if (stopBtn != null) ui.add(row, stopBtn, 48, 48, 0f, 8, 0);
            ui.add(card, row, -1, -2, 0f, 0, 15);
        }

        ui.add(page, card, -1, -2, 0f, 0, topMarginDp);
    }

    private String extractMetaDetail(AgentSpec spec, String state, JSONObject m) {
        if (m == null) {
            String raw = meta.optString(spec.id, "");
            return raw.startsWith("{") ? "" : raw;
        }
        String rawAct = m.optString("activity", "").trim();
        String activity = "";
        if ("working".equalsIgnoreCase(rawAct)) activity = "Working";
        else if ("waiting".equalsIgnoreCase(rawAct)) activity = "Waiting for input";
        else if (!rawAct.isEmpty() && !"idle".equalsIgnoreCase(rawAct)) {
            activity = Character.toUpperCase(rawAct.charAt(0)) + rawAct.substring(1);
        }
        String detail = firstNonEmpty(m.optString("detail", ""), m.optString("summary", ""));
        String project = firstNonEmpty(m.optString("project", ""), m.optString("folder", ""));
        String uptime = m.optString("uptime", "");
        List<String> parts = new ArrayList<>();
        if (!activity.isEmpty()) parts.add(activity);
        if (!detail.isEmpty() && !detail.equalsIgnoreCase(rawAct) && !detail.equalsIgnoreCase(activity)) {
            parts.add(detail);
        } else if (!project.isEmpty() && !activity.contains(project)) {
            parts.add(project);
        }
        if (!uptime.isEmpty() && AgentSpec.isReady(state) && parts.size() < 2) parts.add(uptime);
        return TextUtils.join(" · ", parts);
    }

    private void renderTerminalsPage() {
        JSONArray tabList = terminals.optJSONArray("tabs");
        JSONArray muxList = terminals.optJSONArray("mux");
        if (tabList == null || muxList == null) {
            if (!busy.isEmpty()) {
                for (int i = 0; i < 3; i++) {
                    ui.add(page, ui.skeletonCard(false), -1, -2, 0f, 0, i == 0 ? 10 : 9);
                }
            } else if (problem.isEmpty()) {
                LinearLayout loadBtn = ui.actionButton("Load terminals", "refresh", Theme.FG, Theme.ACCENT,
                        Theme.CONTROL, 0, false, true, this::refresh);
                ui.add(page, loadBtn, -1, -2, 0f, 0, 14);
            }
            return;
        }

        // Only surface an extra row when local ADB is offline (healthy ADB status lives in header summary)
        if (terminals.has("adb_ready") && !terminals.optBoolean("adb_ready", false)) {
            LinearLayout adbRow = ui.box(false);
            adbRow.setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2));
            ImageView dot = new ImageView(this);
            dot.setImageDrawable(new Symbol("dot", Theme.WARN, ui.dp(7)));
            UiKit.markDecorative(dot);
            ui.addMargins(adbRow, dot, 7, 7, 0f, 0, 0, 6, 0);
            ui.add(adbRow, ui.text("Local ADB offline · opens Termux for TABS [N]", 12, Theme.WARN_FG, false),
                    0, -2, 1f, 0, 0);
            ui.add(page, adbRow, -1, -2, 0f, 0, 6);
        }

        String pin = terminals.optString("pin", "");
        String pinMux = terminals.optString("pin_mux", "");
        List<JSONObject> detachedMux = new ArrayList<>();
        for (int i = 0; i < muxList.length(); i++) {
            JSONObject s = muxList.optJSONObject(i);
            if (s != null && s.optString("tab", "").isEmpty()) detachedMux.add(s);
        }

        // Accented Favorite Hero Card (live pinned tab OR pinned detached tmux session)
        renderFavoriteHero(tabList, detachedMux, pin, pinMux);

        // Filter chips automatically shown when tabs + detached >= 6
        int totalItems = tabList.length() + detachedMux.size();
        if (totalItems >= 6) {
            renderTerminalFilterChips();
        } else {
            terminalFilter = "all";
        }

        List<JSONObject> visibleTabs = new ArrayList<>();
        for (int i = 0; i < tabList.length(); i++) {
            JSONObject t = tabList.optJSONObject(i);
            if (t != null && matchesFilter(t, false)) visibleTabs.add(t);
        }
        List<JSONObject> visibleMux = new ArrayList<>();
        for (JSONObject s : detachedMux) {
            if (matchesFilter(s, true)) visibleMux.add(s);
        }

        if (totalItems == 0) {
            renderEmptyTerminalsCard();
        } else {
            if (!visibleTabs.isEmpty() || "all".equals(terminalFilter)) {
                ui.add(page, ui.sectionHeading("Termux tabs  ·  " + visibleTabs.size()), -1, -2, 0f, 4, 20);
                for (JSONObject tab : visibleTabs) {
                    renderTerminalRow(tab, false, pin, pinMux);
                }
                if (visibleTabs.isEmpty()) {
                    ui.add(page, ui.text("No matching live tabs.", 14, Theme.MUTED, false), -1, -2, 0f, 4, 10);
                }
            }
            if (!visibleMux.isEmpty()) {
                ui.add(page, ui.sectionHeading("Detached tmux sessions  ·  " + visibleMux.size()),
                        -1, -2, 0f, 4, 22);
                for (JSONObject session : visibleMux) {
                    renderTerminalRow(session, true, pin, pinMux);
                }
            }
        }

        // Grouped Termux actions
        ui.add(page, ui.sectionHeading("Termux actions"), -1, -2, 0f, 4, 22);
        LinearLayout resumeCodex = ui.actionButton("Resume a saved Codex chat", "resume",
                Theme.FG, Theme.MUTED, Theme.CONTROL, 0, false, false,
                () -> send("resumecli", AgentSpec.CODEX.id));
        ui.add(page, resumeCodex, -1, -2, 0f, 0, 10);

        LinearLayout newTermux = ui.actionButton("New in Termux…", "plus",
                Theme.ACCENT_FG, Theme.ACCENT, Theme.ACCENT_BG, Theme.ACCENT_BORDER, false, true,
                () -> sheets.newInTermux(collectRecentDirs()));
        ui.add(page, newTermux, -1, -2, 0f, 0, 10);

        ui.add(page, ui.body(
                "Long-press any tab or session for quick actions. Star a favorite for one-tap switching.",
                13, Theme.MUTED), -1, -2, 0f, 4, 14);
    }

    private void renderFavoriteHero(JSONArray tabList, List<JSONObject> detachedMux, String pin, String pinMux) {
        JSONObject favTab = null;
        if (!pin.isEmpty()) {
            for (int i = 0; i < tabList.length(); i++) {
                JSONObject t = tabList.optJSONObject(i);
                if (t != null && pin.equals(t.optString("key"))) {
                    favTab = t;
                    break;
                }
            }
        }
        JSONObject favMux = null;
        if (favTab == null && !pinMux.isEmpty()) {
            for (JSONObject m : detachedMux) {
                if (pinMux.equals(m.optString("key"))) {
                    favMux = m;
                    break;
                }
            }
        }
        if (favTab == null && favMux == null) return;

        final boolean isMux = favTab == null;
        final JSONObject target = isMux ? favMux : favTab;
        String title = target.optString("title", "Favorite terminal");
        int num = isMux ? 0 : target.optInt("number");
        String folder = target.optString("folder", "");
        String detail = isMux
                ? "Detached · " + target.optString("server", "tmux") + " · Tap to attach"
                : "Tab " + num + (folder.isEmpty() ? "" : " · " + folder) + " · Tap to jump";

        LinearLayout hero = ui.box(false);
        hero.setBackground(ui.ripple(Theme.ACCENT_BG, Theme.ACCENT_BORDER, 18, false));
        hero.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
        hero.setMinimumHeight(ui.dp(68));
        hero.setFocusable(true);
        hero.setClickable(true);
        hero.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
        hero.setContentDescription("Favorite: " + title + ". " + detail);
        hero.setOnClickListener(v -> openTerminalRow(target, isMux));
        hero.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            sheets.terminalActions(target, isMux, true);
            return true;
        });

        TextView badge = ui.mono(isMux ? ">_" : String.valueOf(num), 15, Theme.INK, true);
        badge.setBackground(ui.shape(Theme.ACCENT, 11));
        badge.setGravity(Gravity.CENTER);
        badge.setMinimumWidth(ui.dp(40));
        badge.setMinimumHeight(ui.dp(40));
        badge.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        UiKit.markDecorative(badge);
        ui.add(hero, badge, -2, -2, 0f, 0, 0);

        LinearLayout copy = ui.box(true);
        LinearLayout titleRow = ui.box(false);
        ImageView star = new ImageView(this);
        star.setImageDrawable(new Symbol("starred", Theme.ACCENT, ui.dp(15)));
        UiKit.markDecorative(star);
        ui.addMargins(titleRow, star, 15, 15, 0f, 0, 0, 6, 0);

        TextView titleView = ui.semibold(title, 16, Theme.FG);
        titleView.setMaxLines(1);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(titleRow, titleView, 0, -2, 1f, 0, 0);
        ui.add(copy, titleRow, -1, -2, 0f, 0, 0);

        TextView subView = ui.text(detail, 13, Theme.ACCENT_FG, false);
        subView.setMaxLines(1);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(copy, subView, -1, -2, 0f, 0, 4);
        ui.addMargins(hero, copy, 0, -2, 1f, 12, 0, 8, 0);

        ImageView openIcon = new ImageView(this);
        openIcon.setImageDrawable(new Symbol("open", Theme.ACCENT, ui.dp(19)));
        UiKit.markDecorative(openIcon);
        ui.add(hero, openIcon, 19, 19, 0f, 0, 0);

        ui.add(page, hero, -1, -2, 0f, 0, 10);
    }

    private void renderTerminalFilterChips() {
        final String[][] filters = new String[][]{
                {"all", "All"},
                {"agents", "Agents"},
                {"tmux", "tmux"},
                {"shells", "Shells"}
        };
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = ui.box(false);
        for (int i = 0; i < filters.length; i++) {
            final String key = filters[i][0];
            final String label = filters[i][1];
            boolean sel = key.equals(terminalFilter);
            TextView chip = ui.text(label, 13, sel ? Theme.ACCENT_FG : Theme.MUTED, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            chip.setMinimumHeight(ui.dp(44));
            chip.setBackground(ui.ripple(
                    sel ? Theme.ACCENT_BG : Theme.SURFACE,
                    sel ? Theme.ACCENT_BORDER : Theme.BORDER, 12, false));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setAccessibilityDelegate(UiKit.BUTTON_DELEGATE);
            UiKit.setStateDesc(chip, sel ? "Selected" : "Not selected");
            chip.setOnClickListener(v -> {
                if (!key.equals(terminalFilter)) {
                    terminalFilter = key;
                    draw();
                }
            });
            ui.add(row, chip, -2, -2, 0f, i == 0 ? 0 : 8, 0);
        }
        hsv.addView(row);
        ui.add(page, hsv, -1, -2, 0f, 0, 12);
    }

    private boolean matchesFilter(JSONObject item, boolean isMux) {
        if ("all".equals(terminalFilter)) return true;
        String agent = item.optString("agent", "");
        String title = item.optString("title", "");
        String folder = item.optString("folder", "");
        boolean isAgent = !agent.isEmpty() || "Antigravity".equals(title)
                || "Codex CLI".equals(title) || "Codex host".equals(title)
                || "Claude Code".equals(title) || "Claude Code host".equals(title);
        boolean isTmux = isMux || item.optJSONObject("tmux") != null
                || !item.optString("mux_key", "").isEmpty() || "tmux".equals(folder);
        switch (terminalFilter) {
            case "agents":
                return isAgent;
            case "tmux":
                return isTmux;
            case "shells":
                return !isAgent && !isTmux;
            default:
                return true;
        }
    }

    private static String formatAge(int seconds) {
        if (seconds < 60) return "";
        int mins = seconds / 60;
        if (mins < 60) return mins + "m";
        int hrs = mins / 60;
        int rem = mins % 60;
        return rem > 0 ? (hrs + "h " + rem + "m") : (hrs + "h");
    }

    private void renderTerminalRow(JSONObject item, boolean isMux, String pin, String pinMux) {
        String key = item.optString("key");
        String title = item.optString("title", isMux ? "tmux session" : "Termux");
        int number = item.optInt("number");
        String folder = item.optString("folder", "");
        String mode = item.optString("mode", "");
        String activeCmd = firstNonEmpty(item.optString("active_cmd", ""), item.optString("cmd", ""));
        String uptime = firstNonEmpty(item.optString("uptime", ""), formatAge(item.optInt("uptime_s", 0)));
        JSONObject tmuxObj = isMux ? null : item.optJSONObject("tmux");
        boolean isDuplicateTmux = tmuxObj != null && tmuxObj.optBoolean("duplicate", false);
        int primaryTab = tmuxObj != null ? tmuxObj.optInt("primary_tab", 0) : 0;
        boolean pinned = isMux ? key.equals(pinMux) : key.equals(pin);

        if (!isMux && "agentview".equals(mode) && !title.contains("Agent View")) {
            title = title + " · Agent View";
        } else if (!isMux && "resume".equals(mode) && !title.contains("Resume")) {
            title = title + " · Resume";
        }

        String detail;
        boolean monoFolder = false;
        int subColor = Theme.MUTED;
        if (isMux) {
            String server = item.optString("server", "tmux");
            int windows = item.optInt("windows", 0);
            List<String> parts = new ArrayList<>();
            parts.add(server);
            if (!folder.isEmpty()) parts.add(folder);
            if (windows > 1) parts.add(windows + " windows");
            detail = TextUtils.join(" · ", parts);
        } else if (isDuplicateTmux) {
            String server = tmuxObj.optString("server", "tmux");
            List<String> parts = new ArrayList<>();
            parts.add(primaryTab > 0 ? ("Same tmux as Tab " + primaryTab) : "Shared tmux view");
            parts.add(server);
            if (!uptime.isEmpty()) parts.add(uptime);
            detail = TextUtils.join(" · ", parts);
            subColor = Theme.WARN_FG;
        } else if (tmuxObj != null) {
            String server = tmuxObj.optString("server", "tmux");
            int windows = tmuxObj.optInt("windows", 1);
            List<String> parts = new ArrayList<>();
            parts.add("tmux · " + server);
            if (!folder.isEmpty() && !folder.equals("~") && !folder.equals("tmux")) parts.add(folder);
            if (windows > 1) parts.add(windows + " wins");
            if (!uptime.isEmpty()) parts.add(uptime);
            detail = TextUtils.join(" · ", parts);
        } else {
            List<String> parts = new ArrayList<>();
            if (!folder.isEmpty()) {
                parts.add(folder);
                monoFolder = !folder.equals("Background service") && !folder.equals("tmux");
            }
            if (!activeCmd.isEmpty()
                    && !activeCmd.equalsIgnoreCase(title)
                    && !activeCmd.equalsIgnoreCase(item.optString("agent", ""))
                    && !activeCmd.startsWith("tmux")) {
                parts.add(activeCmd);
                monoFolder = false;
            }
            if (!uptime.isEmpty()) {
                parts.add(uptime);
                monoFolder = false;
            }
            detail = parts.isEmpty() ? "Termux" : TextUtils.join(" · ", parts);
        }

        LinearLayout row = ui.box(false);
        row.setPadding(ui.dp(14), ui.dp(12), ui.dp(10), ui.dp(12));
        row.setBackground(ui.ripple(
                pinned ? Theme.SURFACE_ACTIVE : Theme.SURFACE,
                pinned ? Theme.BORDER_ACTIVE : (isDuplicateTmux ? Theme.WARN_BORDER : Theme.BORDER), 16, false));
        row.setFocusable(true);
        row.setClickable(true);
        row.setContentDescription((isMux ? "Detached session " : "Tab " + number + " · ")
                + title + " · " + detail);
        row.setOnClickListener(v -> openTerminalRow(item, isMux));
        row.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            sheets.terminalActions(item, isMux, pinned);
            return true;
        });

        TextView index = ui.mono(isMux ? ">_" : String.valueOf(number), 15,
                isMux ? Theme.MUTED : Theme.ACCENT, true);
        index.setBackground(ui.shape(isMux ? Theme.CONTROL : Theme.ACCENT_BG, 10));
        index.setGravity(Gravity.CENTER);
        index.setMinimumWidth(ui.dp(40));
        index.setMinimumHeight(ui.dp(40));
        index.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        UiKit.markDecorative(index);
        ui.add(row, index, -2, -2, 0f, 0, 0);

        LinearLayout info = ui.box(true);
        TextView name = ui.text(title, 16, Theme.FG, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(info, name, -1, -2, 0f, 0, 0);

        TextView sub = monoFolder ? ui.mono(detail, 12, subColor, false)
                : ui.text(detail, 13, subColor, false);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(info, sub, -1, -2, 0f, 0, 4);
        ui.addMargins(row, info, 0, -2, 1f, 12, 0, 6, 0);

        String pinTarget = isMux ? ("mux:" + key) : key;
        String starDesc = (pinned ? "Remove favorite" : "Favorite")
                + (isMux ? " · Session " : " · Tab " + number + " · ") + title;
        FrameLayout favBtn = ui.iconButton(
                pinned ? "starred" : "star", starDesc,
                pinned ? Theme.ACCENT : Theme.MUTED,
                Color.TRANSPARENT, 0, 24,
                () -> toggleFavorite(pinTarget, pinned));
        favBtn.setSelected(pinned);
        UiKit.setStateDesc(favBtn, pinned ? "Favorited" : "Not favorited");
        ui.add(row, favBtn, 48, 48, 0f, 0, 0);

        if (isMux) {
            TextView attachLbl = ui.text("Attach", 12, Theme.MUTED, true);
            UiKit.markDecorative(attachLbl);
            ui.add(row, attachLbl, -2, -2, 0f, 2, 0);
        }

        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(new Symbol("next", Theme.MUTED, ui.dp(17)));
        UiKit.markDecorative(chevron);
        ui.add(row, chevron, 18, 18, 0f, 2, 0);

        ui.add(page, row, -1, -2, 0f, 0, 9);
    }

    private void renderEmptyTerminalsCard() {
        LinearLayout card = ui.box(true);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(ui.borderedShape(Theme.SURFACE, Theme.BORDER, 1, 18));
        card.setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(20));

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new Symbol("terminal", Theme.MUTED, ui.dp(28)));
        UiKit.markDecorative(icon);
        ui.add(card, icon, 28, 28, 0f, 0, 0);

        TextView heading = ui.semibold("No live Termux tabs", 16, Theme.FG);
        heading.setGravity(Gravity.CENTER);
        ui.add(card, heading, -1, -2, 0f, 0, 12);

        TextView hint = ui.body("Open Termux or launch a new session below to manage live tabs here.",
                14, Theme.MUTED);
        hint.setGravity(Gravity.CENTER);
        ui.add(card, hint, -1, -2, 0f, 0, 6);

        LinearLayout openBtn = ui.actionButton("Open Termux", "open", Theme.FG, Theme.ACCENT,
                Theme.CONTROL, 0, false, true, this::openTermuxNow);
        ui.add(card, openBtn, -2, -2, 0f, 0, 16);

        ui.add(page, card, -1, -2, 0f, 0, 14);
    }

    private int countDetachedMux() {
        JSONArray muxList = terminals.optJSONArray("mux");
        if (muxList == null) return 0;
        int count = 0;
        for (int i = 0; i < muxList.length(); i++) {
            JSONObject s = muxList.optJSONObject(i);
            if (s != null && s.optString("tab", "").isEmpty()) count++;
        }
        return count;
    }

    private List<String> collectRecentDirs() {
        Set<String> dirs = new LinkedHashSet<>();
        JSONArray tabList = terminals.optJSONArray("tabs");
        if (tabList != null) {
            for (int i = 0; i < tabList.length(); i++) {
                JSONObject t = tabList.optJSONObject(i);
                if (t == null) continue;
                String cwd = t.optString("cwd", "");
                if (!cwd.isEmpty() && !cwd.equals(TermuxBridge.HOME)) dirs.add(cwd);
            }
        }
        return new ArrayList<>(dirs);
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private static JSONObject parseJsonObj(String raw) {
        if (raw == null || raw.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
