package com.watlis.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

/** The overlay contains only minus, chapter/episode, and plus. Dragging never counts as a tap. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic-only view requires its action callbacks.
final class FloatingChapterView extends LinearLayout {
    interface Actions {
        void increment(int delta);
        void open();
        void close();
        void drag(float dx, float dy, boolean finished);
        void beginResize();
        void resize(int edges, float dx, float dy, boolean finished);
        void scale(float factor, boolean finished);
    }
    private final Actions actions;
    private final TextView minus, plus, unit, number;
    private final LinearLayout middle;
    private final int slop;
    private float lastX, lastY, startX, startY;
    private static final int IDLE = 0, DRAG = 1, EDGE = 2, PINCH = 3, BLOCKED = 4;
    private int gesture, edges, firstPointer, secondPointer;
    private float initialSpan, scaleFactor = 1;
    private boolean edgeMoved;
    private int fittedWidth, fittedHeight;
    private int buttonRadius = 14, accentColor = Color.rgb(199, 237, 154);
    FloatingChapterView(Context context, Actions actions) {
        super(context); this.actions = actions; slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL); setPadding(dp(8), dp(8), dp(8), dp(8));
        setBackground(surface(Color.rgb(16, 20, 18), Color.rgb(57, 66, 60), 22)); setElevation(dp(10));
        setContentDescription(context.getString(R.string.floating_controls));
        minus = button("−", R.string.floating_decrease); plus = button("+", R.string.floating_increase);
        middle = new LinearLayout(context); middle.setOrientation(VERTICAL); middle.setGravity(Gravity.CENTER);
        middle.setPadding(dp(6), dp(2), dp(6), dp(2)); middle.setMinimumHeight(dp(48)); middle.setFocusable(true);
        middle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33C7ED9A), surface(Color.TRANSPARENT, Color.TRANSPARENT, 12), null));
        unit = label(11, Color.rgb(166, 176, 168)); unit.setText(R.string.floating_loading);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(unit, 6, 11, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        number = label(20, Color.rgb(243, 246, 241)); number.setTypeface(Typeface.DEFAULT, Typeface.BOLD); number.setText("—");
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(number, 4, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        number.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); unit.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        middle.addView(unit, new LayoutParams(-1, dp(16))); middle.addView(number, new LayoutParams(-1, -2));
        addView(minus, new LayoutParams(dp(48), dp(48)));
        LayoutParams center = new LayoutParams(0, -2, 1); center.setMargins(dp(4), 0, dp(4), 0); addView(middle, center);
        addView(plus, new LayoutParams(dp(48), dp(48)));
        minus.setOnClickListener(v -> actions.increment(-1)); plus.setOnClickListener(v -> actions.increment(1));
        middle.setOnClickListener(v -> actions.open());
        middle.setOnLongClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); actions.close(); return true; });
        ViewCompat.replaceAccessibilityAction(middle, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                context.getString(R.string.floating_close), (v, args) -> { actions.close(); return true; });
        ViewCompat.replaceAccessibilityAction(this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_DISMISS,
                context.getString(R.string.floating_close), (v, args) -> { actions.close(); return true; });
        loading();
    }
    void loading() { minus.setEnabled(false); plus.setEnabled(false); middle.setEnabled(false); number.setText("—"); }
    void render(FloatingChapterStore.State state, double shown, boolean enabled) {
        unit.setText(state.unit); number.setText(format(shown));
        middle.setContentDescription(getContext().getString(R.string.floating_open_description, state.title, state.unit, format(shown)));
        middle.setEnabled(enabled); minus.setEnabled(enabled && shown > 0); plus.setEnabled(enabled);
        minus.setAlpha(enabled && shown > 0 ? 1 : .35f); plus.setAlpha(enabled ? 1 : .35f);
        accentColor = state.accent; minus.setTextColor(state.accent);
        plus.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface(state.accent, Color.TRANSPARENT, buttonRadius), null));
        plus.setTextColor(Color.rgb(16, 20, 18));
    }
    static String format(double value) { return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString(); }
    /** Actual measured controls reflow; no scaled bitmap or oversized invisible touch surface. */
    void fitWindow(int width, int height) {
        if (width == fittedWidth && height == fittedHeight) return;
        fittedWidth = width; fittedHeight = height;
        boolean portrait = height > width;
        int shortSide = Math.min(width, height), pad = Math.max(dp(3), Math.min(dp(8), shortSide / 8));
        int gap = Math.max(dp(2), Math.min(dp(4), shortSide / 16));
        setOrientation(portrait ? VERTICAL : HORIZONTAL); setGravity(Gravity.CENTER);
        setPadding(pad, pad, pad, pad);
        int buttonSize = Math.max(1, Math.min(dp(48), Math.min(shortSide - pad * 2,
                (Math.max(width, height) - pad * 2 - gap * 2) / 3)));
        LayoutParams minusSize = new LayoutParams(buttonSize, buttonSize); minusSize.gravity = Gravity.CENTER;
        LayoutParams plusSize = new LayoutParams(buttonSize, buttonSize); plusSize.gravity = Gravity.CENTER;
        minus.setLayoutParams(minusSize); plus.setLayoutParams(plusSize);
        buttonRadius = Math.max(4, Math.round(buttonSize / getResources().getDisplayMetrics().density * .32f));
        minus.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface(Color.rgb(27, 33, 29), Color.TRANSPARENT, buttonRadius), null));
        plus.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), surface(accentColor, Color.TRANSPARENT, buttonRadius), null));
        LayoutParams center = new LayoutParams(portrait ? -1 : 0, portrait ? 0 : -1, 1);
        center.setMargins(portrait ? 0 : gap, portrait ? gap : 0, portrait ? 0 : gap, portrait ? gap : 0);
        middle.setLayoutParams(center); middle.setMinimumHeight(0); middle.setPadding(0, 0, 0, 0);
        int centerWidth = portrait ? width - 2 * pad : width - 2 * (pad + buttonSize + gap);
        int centerHeight = portrait ? height - 2 * (pad + buttonSize + gap) : height - 2 * pad;
        boolean showUnit = centerWidth >= dp(54) && centerHeight >= dp(40);
        unit.setVisibility(showUnit ? VISIBLE : GONE);
        number.setLayoutParams(new LayoutParams(-1, Math.max(1, Math.min(dp(28), centerHeight - (showUnit ? dp(16) : 0)))));
        // A compact user-selected window deliberately has smaller targets than the default 48dp.
        for (TextView button : new TextView[]{minus, plus})
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(button, 8, 25, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    }
    private int hitEdges(float x, float y) {
        float band = Math.min(dp(7), Math.min(getWidth(), getHeight()) / 6f);
        int hit = x < band ? FloatingWindowBounds.LEFT : x > getWidth() - band ? FloatingWindowBounds.RIGHT : 0;
        return hit | (y < band ? FloatingWindowBounds.TOP : y > getHeight() - band ? FloatingWindowBounds.BOTTOM : 0);
    }
    private void cancelChildren(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event); cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel); cancel.recycle();
    }
    private float span(MotionEvent event) {
        int a = event.findPointerIndex(firstPointer), b = event.findPointerIndex(secondPointer);
        if (a < 0 || b < 0) return initialSpan;
        // Screen coordinates avoid feedback/jumps as WindowManager moves the window during resize.
        return (float) Math.hypot(event.getRawX(a) - event.getRawX(b), event.getRawY(a) - event.getRawY(b));
    }
    private void endGesture() {
        if (gesture == PINCH) actions.scale(scaleFactor, true);
        else if (gesture == EDGE && edgeMoved) actions.resize(edges, lastX - startX, lastY - startY, true);
        else if (gesture == DRAG) actions.drag(0, 0, true);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = lastX = event.getRawX(); startY = lastY = event.getRawY(); edgeMoved = false;
            edges = hitEdges(event.getX(), event.getY()); gesture = edges == 0 ? IDLE : EDGE;
            if (gesture == EDGE) { actions.beginResize(); return true; }
            super.dispatchTouchEvent(event); return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && gesture != PINCH && gesture != BLOCKED) {
            if (gesture == IDLE) cancelChildren(event); else endGesture();
            gesture = PINCH; firstPointer = event.getPointerId(0); secondPointer = event.getPointerId(1);
            initialSpan = Math.max(1, span(event)); scaleFactor = 1; actions.beginResize(); return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP && gesture == PINCH) {
            int lifted = event.getPointerId(event.getActionIndex());
            if (lifted == firstPointer || lifted == secondPointer) { endGesture(); gesture = BLOCKED; }
            return true; // Remaining fingers cannot become a chapter tap or a new drag.
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (gesture == PINCH) { scaleFactor = Math.max(.01f, span(event) / initialSpan); actions.scale(scaleFactor, false); return true; }
            float x = event.getRawX(), y = event.getRawY();
            boolean moved = Math.hypot(x - startX, y - startY) > slop;
            if (gesture == IDLE && moved) { cancelChildren(event); gesture = DRAG; }
            if (gesture == DRAG) actions.drag(x - lastX, y - lastY, false);
            else if (gesture == EDGE && (moved || edgeMoved)) { edgeMoved = true; actions.resize(edges, x - startX, y - startY, false); }
            if (gesture != IDLE) { lastX = x; lastY = y; return true; }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (gesture != IDLE) { endGesture(); gesture = IDLE; return true; }
        }
        if (gesture != IDLE) return true;
        return super.dispatchTouchEvent(event);
    }
    private TextView button(String value, int description) {
        TextView view = label(25, Color.rgb(199, 237, 154)); view.setText(value); view.setGravity(Gravity.CENTER); view.setFocusable(true);
        view.setContentDescription(getContext().getString(description));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33C7ED9A), surface(Color.rgb(27, 33, 29), Color.TRANSPARENT, 14), null));
        return view;
    }
    private TextView label(int size, int color) {
        TextView view = new TextView(getContext()); view.setTextSize(size); view.setTextColor(color); view.setGravity(Gravity.CENTER);
        view.setSingleLine(true); view.setIncludeFontPadding(false); return view;
    }
    private GradientDrawable surface(int color, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) drawable.setStroke(dp(1), stroke); return drawable;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
