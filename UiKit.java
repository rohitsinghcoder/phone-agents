package dev.rohit.phoneagents;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/** Pure Android SDK UI builders with cached resources, TalkBack semantics, and zero double-layout overhead. */
final class UiKit {
    final Context ctx;
    final float density;
    final Typeface regular;
    final Typeface medium;
    final Typeface semibold;
    final Typeface titleBold;
    final Typeface mono;
    final Typeface monoBold;
    final ColorStateList rippleLight;
    final ColorStateList rippleDark;
    final ColorStateList switchThumb;
    final ColorStateList switchTrack;

    static final View.AccessibilityDelegate BUTTON_DELEGATE = new View.AccessibilityDelegate() {
        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
        }
    };

    UiKit(Context context) {
        this.ctx = context;
        this.density = context.getResources().getDisplayMetrics().density;
        this.regular = Typeface.create("sans-serif", Typeface.NORMAL);
        this.medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        this.semibold = Typeface.create(Typeface.DEFAULT, 600, false);
        this.titleBold = Typeface.create(Typeface.DEFAULT, 650, false);
        this.mono = Typeface.MONOSPACE;
        this.monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        this.rippleLight = ColorStateList.valueOf(Theme.RIPPLE);
        this.rippleDark = ColorStateList.valueOf(Theme.RIPPLE_DARK);

        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        this.switchThumb = new ColorStateList(states, new int[]{Theme.ACCENT, Theme.SWITCH_THUMB_OFF});
        this.switchTrack = new ColorStateList(states, new int[]{Theme.SWITCH_TRACK_ON, Theme.SWITCH_TRACK_OFF});
    }

    int dp(int points) {
        return Math.round(points * density);
    }

    int dp(float points) {
        return Math.round(points * density);
    }

    LinearLayout box(boolean column) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!column) l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    void add(LinearLayout parent, View child, int w, int h, float weight, int leftDp, int topDp) {
        addMargins(parent, child, w, h, weight, leftDp, topDp, 0, 0);
    }

    void addMargins(LinearLayout parent, View child, int w, int h, float weight,
            int leftDp, int topDp, int rightDp, int bottomDp) {
        int width = w > 0 ? dp(w) : w;
        int height = h > 0 ? dp(h) : h;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height, weight);
        lp.setMargins(dp(leftDp), dp(topDp), dp(rightDp), dp(bottomDp));
        parent.addView(child, lp);
    }

    GradientDrawable shape(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    GradientDrawable borderedShape(int fill, int strokeColor, int strokeWidthDp, int radiusDp) {
        GradientDrawable d = shape(fill, radiusDp);
        if (strokeColor != 0 && strokeWidthDp > 0) {
            d.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return d;
    }

    GradientDrawable topRoundedShape(int fill, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        float r = dp(radiusDp);
        d.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    RippleDrawable ripple(int fill, int strokeColor, int radiusDp, boolean darkRipple) {
        GradientDrawable content = borderedShape(fill, strokeColor, strokeColor == 0 ? 0 : 1, radiusDp);
        GradientDrawable mask = shape(Color.WHITE, radiusDp);
        return new RippleDrawable(darkRipple ? rippleDark : rippleLight, content, mask);
    }

    TextView text(String s, int sp, int color, boolean isMedium) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(isMedium ? medium : regular);
        t.setIncludeFontPadding(false);
        return t;
    }

    TextView semibold(String s, int sp, int color) {
        TextView t = text(s, sp, color, true);
        t.setTypeface(semibold);
        return t;
    }

    TextView body(String s, int sp, int color) {
        TextView t = text(s, sp, color, false);
        t.setLineSpacing(dp(2.5f), 1f);
        return t;
    }

    TextView mono(String s, int sp, int color, boolean bold) {
        TextView t = text(s, sp, color, bold);
        t.setTypeface(bold ? monoBold : mono);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    TextView sectionHeading(String title) {
        TextView t = semibold(title, 13, Theme.MUTED);
        t.setFontFeatureSettings("tnum");
        setHeading(t);
        return t;
    }

    static void setHeading(View v) {
        v.setAccessibilityHeading(true);
    }

    static void markDecorative(View v) {
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static void setStateDesc(View v, CharSequence desc) {
        if (Build.VERSION.SDK_INT >= 30) {
            v.setStateDescription(desc);
        }
    }

    static void setTabCollection(View container, int count) {
        container.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCollectionInfo(buildCollectionInfo(1, count));
            }
        });
    }

    static void setTabItem(View tab, int index, boolean selected) {
        tab.setSelected(selected);
        setStateDesc(tab, selected ? "Selected" : "Not selected");
        tab.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setSelected(selected);
                info.setCollectionItemInfo(buildCollectionItemInfo(index, selected));
            }
        });
    }

    private static AccessibilityNodeInfo.CollectionInfo buildCollectionInfo(int rows, int cols) {
        if (Build.VERSION.SDK_INT >= 30) {
            return new AccessibilityNodeInfo.CollectionInfo(rows, cols, false);
        }
        return legacyCollectionInfo(rows, cols);
    }

    @SuppressWarnings("deprecation")
    private static AccessibilityNodeInfo.CollectionInfo legacyCollectionInfo(int rows, int cols) {
        return AccessibilityNodeInfo.CollectionInfo.obtain(rows, cols, false);
    }

    private static AccessibilityNodeInfo.CollectionItemInfo buildCollectionItemInfo(int col, boolean selected) {
        if (Build.VERSION.SDK_INT >= 33) {
            return new AccessibilityNodeInfo.CollectionItemInfo.Builder()
                    .setRowIndex(0)
                    .setRowSpan(1)
                    .setColumnIndex(col)
                    .setColumnSpan(1)
                    .setHeading(false)
                    .setSelected(selected)
                    .build();
        }
        return legacyCollectionItemInfo(col, selected);
    }

    @SuppressWarnings("deprecation")
    private static AccessibilityNodeInfo.CollectionItemInfo legacyCollectionItemInfo(int col, boolean selected) {
        return AccessibilityNodeInfo.CollectionItemInfo.obtain(0, 1, col, 1, false, selected);
    }

    void applyRoundedOutline(View v, int radiusDp) {
        final float r = dp(radiusDp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        v.setClipToOutline(true);
    }

    /** Zero-double-layout centered button with optional leading vector icon. */
    LinearLayout actionButton(String label, String iconName, int fgColor, int iconColor,
            int fill, int strokeColor, boolean darkRipple, boolean singleLine, Runnable onClick) {
        LinearLayout btn = box(false);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(ripple(fill, strokeColor, 13, darkRipple));
        btn.setPadding(dp(14), dp(12), dp(14), dp(12));
        btn.setMinimumHeight(dp(48));
        btn.setFocusable(true);
        btn.setClickable(true);
        btn.setAccessibilityDelegate(BUTTON_DELEGATE);
        if (onClick != null) btn.setOnClickListener(v -> onClick.run());

        if (iconName != null && !iconName.isEmpty()) {
            ImageView iv = new ImageView(ctx);
            iv.setImageDrawable(new Symbol(iconName, iconColor, dp(17)));
            iv.setScaleType(ImageView.ScaleType.CENTER);
            markDecorative(iv);
            addMargins(btn, iv, 17, 17, 0f, 0, 0, label != null && !label.isEmpty() ? 8 : 0, 0);
        }
        if (label != null && !label.isEmpty()) {
            TextView tv = text(label, 15, fgColor, true);
            tv.setGravity(Gravity.CENTER);
            if (singleLine) {
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
            } else {
                tv.setMaxLines(2);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setLineSpacing(dp(1.5f), 1f);
            }
            add(btn, tv, -2, -2, 0f, 0, 0);
        }
        return btn;
    }

    /** Busy-state button showing a small tinted indeterminate ProgressBar inline. */
    LinearLayout busyButton(String label, int fgColor, int fill, int strokeColor) {
        LinearLayout btn = box(false);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(borderedShape(fill, strokeColor, strokeColor == 0 ? 0 : 1, 13));
        btn.setPadding(dp(14), dp(12), dp(14), dp(12));
        btn.setMinimumHeight(dp(48));
        btn.setClickable(false);
        btn.setEnabled(false);

        if (Theme.motionEnabled(ctx)) {
            ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleSmall);
            pb.setIndeterminate(true);
            pb.setIndeterminateTintList(ColorStateList.valueOf(fgColor));
            markDecorative(pb);
            addMargins(btn, pb, 16, 16, 0f, 0, 0, 8, 0);
        }
        TextView tv = text(label, 15, fgColor, true);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        add(btn, tv, -2, -2, 0f, 0, 0);
        return btn;
    }

    /** 48x48dp icon button with rock-solid container so inner Symbol can animate freely. */
    FrameLayout iconButton(String iconName, String contentDesc, int iconColor,
            int fill, int strokeColor, int radiusDp, Runnable onClick) {
        return iconButton(new Symbol(iconName, iconColor, dp(21)), contentDesc, fill, strokeColor, radiusDp, onClick);
    }

    FrameLayout iconButton(Symbol symbol, String contentDesc, int fill, int strokeColor, int radiusDp, Runnable onClick) {
        FrameLayout frame = new FrameLayout(ctx);
        frame.setBackground(ripple(fill, strokeColor, radiusDp, false));
        frame.setContentDescription(contentDesc);
        frame.setFocusable(true);
        frame.setClickable(true);
        frame.setMinimumWidth(dp(48));
        frame.setMinimumHeight(dp(48));
        frame.setAccessibilityDelegate(BUTTON_DELEGATE);
        if (onClick != null) frame.setOnClickListener(v -> onClick.run());

        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(symbol);
        iv.setScaleType(ImageView.ScaleType.CENTER);
        markDecorative(iv);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        frame.addView(iv, lp);
        return frame;
    }

    /** Semantic status pill (optionally tappable for copyable chips). */
    LinearLayout statusPill(String label, int dotColor, int fgColor, int bgColor, int borderColor,
            boolean useMono, String trailingIcon, int trailingColor, Runnable onClick) {
        LinearLayout pill = box(false);
        pill.setPadding(dp(9), dp(5), dp(9), dp(5));
        if (onClick != null) {
            pill.setBackground(ripple(bgColor, borderColor, 10, false));
            pill.setFocusable(true);
            pill.setClickable(true);
            pill.setAccessibilityDelegate(BUTTON_DELEGATE);
            pill.setOnClickListener(v -> onClick.run());
        } else {
            pill.setBackground(borderedShape(bgColor, borderColor, borderColor == 0 ? 0 : 1, 10));
        }

        ImageView dot = new ImageView(ctx);
        dot.setImageDrawable(new Symbol("dot", dotColor, dp(8)));
        dot.setScaleType(ImageView.ScaleType.CENTER);
        markDecorative(dot);
        addMargins(pill, dot, 8, 8, 0f, 0, 0, 6, 0);

        TextView tv = useMono ? mono(label, 13, fgColor, false) : text(label, 13, fgColor, true);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        add(pill, tv, -2, -2, 0f, 0, 0);

        if (trailingIcon != null && !trailingIcon.isEmpty()) {
            ImageView tr = new ImageView(ctx);
            tr.setImageDrawable(new Symbol(trailingIcon, trailingColor, dp(13)));
            tr.setScaleType(ImageView.ScaleType.CENTER);
            markDecorative(tr);
            addMargins(pill, tr, 13, 13, 0f, 6, 0, 0, 0);
        }
        return pill;
    }

    /** Expands a compact chip's hit target to at least minHeightDp inside its parent. */
    void expandTouchTarget(View parent, View child, int minHeightDp) {
        final int targetH = dp(minHeightDp);
        parent.post(() -> {
            Rect rect = new Rect();
            child.getHitRect(rect);
            int padY = Math.max(0, (targetH - rect.height()) / 2);
            rect.top -= padY;
            rect.bottom += padY;
            rect.left -= dp(6);
            rect.right += dp(6);
            parent.setTouchDelegate(new TouchDelegate(rect, child));
        });
    }

    /** Actionable warning/error status banner with Dismiss and optional contextual actions. */
    LinearLayout bannerCard(String message, boolean isError,
            String primaryLabel, Runnable primaryAction,
            String secondaryLabel, Runnable secondaryAction,
            Runnable onDismiss) {
        int bg = isError ? Theme.ERR_BG : Theme.WARN_BG;
        int border = isError ? Theme.ERR_BORDER : Theme.WARN_BORDER;
        int accent = isError ? Theme.ERR : Theme.WARN;
        int fg = isError ? Theme.ERR_FG : Theme.WARN_FG;
        int chipBg = isError ? 0xFF3E2225 : 0xFF3C2D19;

        LinearLayout card = box(true);
        card.setBackground(borderedShape(bg, border, 1, 16));
        card.setPadding(dp(14), dp(10), dp(6), dp(12));
        card.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE);

        LinearLayout top = box(false);
        ImageView icon = new ImageView(ctx);
        icon.setImageDrawable(new Symbol("alert", accent, dp(20)));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        markDecorative(icon);
        addMargins(top, icon, 20, 20, 0f, 0, 0, 10, 0);

        TextView msg = body(message, 14, fg);
        add(top, msg, 0, -2, 1f, 0, 0);

        if (onDismiss != null) {
            FrameLayout dismiss = iconButton("close", "Dismiss notice", fg, Color.TRANSPARENT, 0, 24, onDismiss);
            add(top, dismiss, 48, 48, 0f, 4, 0);
        }
        add(card, top, -1, -2, 0f, 0, 0);

        if (primaryLabel != null || secondaryLabel != null) {
            LinearLayout actions = box(false);
            actions.setPadding(0, dp(6), dp(8), 0);
            if (primaryLabel != null && primaryAction != null) {
                LinearLayout b1 = actionButton(primaryLabel, null, fg, fg, chipBg, border, false, true, primaryAction);
                add(actions, b1, -2, -2, 0f, 0, 0);
            }
            if (secondaryLabel != null && secondaryAction != null) {
                LinearLayout b2 = actionButton(secondaryLabel, null, fg, fg, chipBg, border, false, true, secondaryAction);
                add(actions, b2, -2, -2, 0f, primaryLabel != null ? 8 : 0, 0);
            }
            add(card, actions, -1, -2, 0f, 0, 0);
        }
        return card;
    }

    /** Coherent full-row clickable switch that TalkBack announces as one native toggle. */
    LinearLayout toggleRow(String title, String hint, boolean checked,
            CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = box(false);
        row.setBackground(ripple(Color.TRANSPARENT, 0, 12, false));
        row.setPadding(dp(4), dp(10), dp(4), dp(10));
        row.setMinimumHeight(dp(56));
        row.setFocusable(true);
        row.setClickable(true);

        LinearLayout copy = box(true);
        add(copy, text(title, 16, Theme.FG, true), -1, -2, 0f, 0, 0);
        if (hint != null && !hint.isEmpty()) {
            add(copy, body(hint, 13, Theme.MUTED), -1, -2, 0f, 0, 4);
        }
        addMargins(row, copy, 0, -2, 1f, 0, 0, 12, 0);

        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setThumbTintList(switchThumb);
        sw.setTrackTintList(switchTrack);
        sw.setClickable(false);
        sw.setFocusable(false);
        markDecorative(sw);
        add(row, sw, -2, -2, 0f, 0, 0);

        Runnable syncA11y = () -> {
            boolean on = sw.isChecked();
            setStateDesc(row, on ? "On" : "Off");
            row.setContentDescription(hint == null || hint.isEmpty() ? title : title + ". " + hint);
        };
        syncA11y.run();

        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                setCheckedCompat(info, sw.isChecked());
            }
        });
        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next);
            syncA11y.run();
            if (listener != null) listener.onCheckedChanged(sw, next);
        });
        return row;
    }

    /** Lightweight loading skeleton card with lifecycle-safe pulse animation. */
    LinearLayout skeletonCard(boolean agentCard) {
        LinearLayout card = box(true);
        card.setBackground(borderedShape(Theme.SURFACE, Theme.BORDER, 1, agentCard ? 20 : 16));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        markDecorative(card);

        LinearLayout header = box(false);
        View avatar = new View(ctx);
        avatar.setBackground(shape(Theme.SKELETON_BAR, agentCard ? 12 : 10));
        int sz = agentCard ? 46 : 40;
        add(header, avatar, sz, sz, 0f, 0, 0);

        LinearLayout lines = box(true);
        View line1 = new View(ctx);
        line1.setBackground(shape(Theme.SKELETON_BAR, 6));
        add(lines, line1, agentCard ? 132 : 148, 16, 0f, 0, 0);
        View line2 = new View(ctx);
        line2.setBackground(shape(Theme.SKELETON_BAR, 6));
        add(lines, line2, agentCard ? 94 : 84, 12, 0f, 0, 8);
        add(header, lines, 0, -2, 1f, 13, 0);
        add(card, header, -1, -2, 0f, 0, 0);

        if (agentCard) {
            LinearLayout btns = box(false);
            View b1 = new View(ctx);
            b1.setBackground(shape(Theme.SKELETON_BAR, 13));
            add(btns, b1, 0, 46, 1f, 0, 0);
            View b2 = new View(ctx);
            b2.setBackground(shape(Theme.SKELETON_BAR, 13));
            add(btns, b2, 96, 46, 0f, 8, 0);
            add(card, btns, -1, -2, 0f, 0, 16);
        }

        if (Theme.motionEnabled(ctx)) {
            attachPulse(card);
        }
        return card;
    }

    static void attachPulse(View view) {
        final ObjectAnimator anim = ObjectAnimator.ofFloat(view, "alpha", 1f, 0.55f);
        anim.setDuration(850L);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setRepeatMode(ValueAnimator.REVERSE);
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                if (!anim.isStarted()) anim.start();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                anim.cancel();
            }
        });
    }

    @SuppressWarnings("deprecation")
    private static void setCheckedCompat(AccessibilityNodeInfo info, boolean checked) {
        info.setChecked(checked);
    }

    /** Disables clickable controls without double-dimming nested children. */
    static void disableActions(View view, View exempt, boolean parentDimmed) {
        if (view == null || view == exempt) return;
        boolean dimmed = parentDimmed;
        if (view.isClickable()) {
            view.setEnabled(false);
            if (!parentDimmed) {
                view.setAlpha(0.50f);
                dimmed = true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                disableActions(group.getChildAt(i), exempt, dimmed);
            }
        }
    }
}
