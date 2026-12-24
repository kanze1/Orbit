package com.limelight;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import com.limelight.binding.input.evdev.EvdevListener;
import com.limelight.preferences.OrbitMouseMode;

import static com.limelight.binding.input.KeyboardTranslator.*;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** An opt-in overlay. Empty space stays with the stream and the close button never scrolls away. */
public final class OrbitInputBar {
    public static final String SHOW_ON_CONNECT = "orbit_show_input_bar";
    interface Input {
        void mouse(int button, boolean pressed);
        void chord(short... keys);
        void scroll(byte distance);
        void mode();
        void ime();
        void keyboard();
    }

    private final FrameLayout parent;
    private final LinearLayout rail, row;
    private final Button mode, close;
    private final Input input;
    private final int inset;
    private int held;
    private Button heldView;

    /** A local exercise with the real toolbar and no transport or game instance. */
    public static void preview(Context context, int selected) {
        FrameLayout stage = new FrameLayout(context);
        int unit = Math.round(context.getResources().getDisplayMetrics().density * 16);
        TextView feedback = new TextView(context);
        feedback.setGravity(Gravity.CENTER);
        feedback.setTextSize(17);
        feedback.setTextColor(0xff242328);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        feedback.setText("点按任意键，或长按鼠标键后松开");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER);
        lp.setMargins(unit, 6 * unit, unit, 6 * unit);
        stage.addView(feedback, lp);

        androidx.appcompat.app.AlertDialog dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                .setTitle("键鼠条试用")
                .setMessage("只在本机显示操作，不连接电脑。左右滑动查看更多按键。")
                .setView(stage)
                .setPositiveButton("完成", null)
                .create();
        OrbitInputBar sample = new OrbitInputBar(stage, true, new Input() {
            public void mouse(int button, boolean pressed) {
                String name = button == EvdevListener.BUTTON_LEFT ? "左键" :
                        button == EvdevListener.BUTTON_RIGHT ? "右键" : "中键";
                feedback.setText(name + (pressed ? "  ·  按住" : "  ·  已松开"));
            }
            public void chord(short... keys) {
                StringBuilder label = new StringBuilder();
                for (short key : keys) {
                    if (label.length() != 0) label.append(" + ");
                    switch (key) {
                        case VK_LCONTROL: label.append("Ctrl"); break;
                        case VK_LMENU: label.append("Alt"); break;
                        case VK_TAB: label.append("Tab"); break;
                        case VK_LWIN: label.append("Win"); break;
                        case VK_ESCAPE: label.append("Esc"); break;
                        default: label.append((char) key);
                    }
                }
                feedback.setText(label);
            }
            public void scroll(byte distance) { feedback.setText(distance > 0 ? "滚轮向上" : "滚轮向下"); }
            public void mode() { feedback.setText("串流时点这里切换触控模式"); }
            public void ime() { feedback.setText("串流时切换系统输入法"); }
            public void keyboard() { feedback.setText("串流时切换虚拟全键盘"); }
        });
        dialog.setOnDismissListener(d -> sample.release());
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) window.setLayout(
                Math.min(context.getResources().getDisplayMetrics().widthPixels, unit * 68), WRAP_CONTENT);
        sample.toggle(selected);
        // In the exercise, closing the rail also returns to settings.
        sample.close.setOnClickListener(v -> dialog.dismiss());
    }

    OrbitInputBar(Game game, FrameLayout parent) {
        this(parent, game.allowChangeMouseMode, new Input() {
            public void mouse(int button, boolean pressed) { game.mouseButtonEvent(button, pressed); }
            public void chord(short... keys) { game.sendKeys(keys); }
            public void scroll(byte distance) { game.mouseVScroll(distance); }
            public void mode() { game.selectMouseMode(game); }
            public void ime() { game.toggleKeyboard(); }
            public void keyboard() { game.toggleFullKeyboard(); }
        });
    }

    OrbitInputBar(FrameLayout parent, boolean canSelect, Input input) {
        this.parent = parent;
        this.input = input;
        Context context = parent.getContext();
        inset = dp(16);
        rail = new LinearLayout(context);
        rail.setGravity(Gravity.CENTER_VERTICAL);
        rail.setPadding(dp(4), dp(4), dp(4), dp(4));
        rail.setElevation(dp(5));
        rail.setBackground(fill(0xF51C1C20, 16));
        rail.setClickable(true);

        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setHorizontalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(12));
        row = new LinearLayout(context);
        scroll.addView(row);
        rail.addView(scroll, new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1));
        mode = add(row, "触控板", input::mode);
        mode.setTextColor(0xffffa082);
        if (!canSelect) mode.setVisibility(View.GONE);
        add(row, "输入法", input::ime);
        add(row, "全键盘", input::keyboard);
        separator(row);
        mouseButton("左键", EvdevListener.BUTTON_LEFT);
        mouseButton("右键", EvdevListener.BUTTON_RIGHT);
        mouseButton("中键", EvdevListener.BUTTON_MIDDLE);
        add(row, "滚 ↑", () -> input.scroll((byte) 1)).setContentDescription("滚轮向上");
        add(row, "滚 ↓", () -> input.scroll((byte) -1)).setContentDescription("滚轮向下");
        separator(row);
        add(row, "Esc", () -> input.chord((short) VK_ESCAPE));
        add(row, "Win", () -> input.chord((short) VK_LWIN));
        add(row, "Alt Tab", () -> input.chord((short) VK_LMENU, (short) VK_TAB));
        add(row, "Ctrl C", () -> input.chord((short) VK_LCONTROL, (short) VK_C));
        add(row, "Ctrl V", () -> input.chord((short) VK_LCONTROL, (short) VK_V));
        add(row, "Ctrl Z", () -> input.chord((short) VK_LCONTROL, (short) VK_Z));
        separator(rail);
        add(rail, "换边", this::relocate).setContentDescription("在顶部与底部之间移动键鼠条");
        close = add(rail, "收起", this::hide);
    }

    private int dp(int n) { return Math.round(parent.getResources().getDisplayMetrics().density * n); }

    private GradientDrawable fill(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private Button add(LinearLayout line, String label, Runnable action) {
        Button button = new Button(parent.getContext(), null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(Color.WHITE);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setSingleLine(true);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), null, fill(Color.WHITE, 10)));
        button.setOnClickListener(v -> action.run());
        line.addView(button, WRAP_CONTENT, WRAP_CONTENT);
        return button;
    }

    private void separator(LinearLayout line) {
        View divider = new View(parent.getContext());
        divider.setBackgroundColor(0x44FFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(1), dp(20));
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMargins(dp(4), 0, dp(4), 0);
        line.addView(divider, lp);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void mouseButton(String label, int button) {
        Button key = add(row, label, () -> {
            release();
            input.mouse(button, true);
            input.mouse(button, false);
        });
        key.setContentDescription(label + "，长按拖动，松开释放");
        key.setOnLongClickListener(v -> {
            release();
            held = button;
            heldView = key;
            key.setTextColor(0xffffa082);
            row.requestDisallowInterceptTouchEvent(true);
            input.mouse(button, true);
            return true;
        });
        key.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (heldView == key && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
                release();
            }
            return false; // Button dispatches a normal click only if the touch wasn't consumed as a hold.
        });
    }

    void release() {
        if (heldView == null) return;
        heldView.setTextColor(Color.WHITE);
        row.requestDisallowInterceptTouchEvent(false);
        heldView = null;
        input.mouse(held, false);
    }

    boolean isShown() { return rail.getParent() != null; }

    void updateMode(int id) { mode.setText(OrbitMouseMode.shortLabel(id)); }

    void toggle(int id) {
        if (isShown()) { hide(); return; }
        updateMode(id);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(inset, inset, inset, inset);
        parent.addView(rail, lp);
        reveal();
    }

    private void reveal() {
        rail.animate().cancel();
        if (OrbitArt.requestedFps(parent.getContext(), true) == 0) {
            rail.setAlpha(1);
            return;
        }
        rail.setAlpha(0);
        rail.animate().alpha(1).setDuration(parent.getResources().getInteger(android.R.integer.config_shortAnimTime)).start();
    }

    private void relocate() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rail.getLayoutParams();
        int edge = (lp.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP ? Gravity.BOTTOM : Gravity.TOP;
        lp.gravity = Gravity.CENTER_HORIZONTAL | edge;
        rail.setLayoutParams(lp);
        reveal();
    }

    private void hide() {
        release();
        rail.animate().cancel();
        parent.removeView(rail);
    }
}
