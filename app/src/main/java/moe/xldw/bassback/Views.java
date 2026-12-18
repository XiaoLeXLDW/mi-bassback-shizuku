package moe.xldw.bassback;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.IntConsumer;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Measured-height controls: allow text to flow even on narrow, large-font displays. */
final class Views {
    private final Activity activity;

    Views(Activity activity) { this.activity = activity; }

    int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(activity);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    <T extends View> T add(LinearLayout parent, T child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.topMargin = dp(gap);
        parent.addView(child, params);
        return child;
    }

    LinearLayout panel(LinearLayout parent, boolean hero) {
        LinearLayout panel = add(parent, column(), hero ? 0 : 14);
        panel.setBackgroundResource(hero ? R.drawable.hero : R.drawable.panel);
        panel.setPadding(dp(18), dp(18), dp(18), dp(18));
        return panel;
    }

    TextView text(int label, int sp, int color, boolean emphasis) {
        TextView view = new TextView(activity);
        if (label != 0) view.setText(label);
        view.setTextColor(activity.getColor(color));
        view.setTextSize(sp);
        if (emphasis) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    // Snapshot polling changes counters frequently. Keep unchanged text layouts and selection.
    static void display(TextView view, int resource) {
        display(view, view.getContext().getString(resource));
    }

    static void display(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    GradientDrawable shape(int fill, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(activity.getColor(fill));
        background.setCornerRadius(dp(radius));
        return background;
    }

    Button button(LinearLayout parent, int label, int gap, int fill, int ink) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setEllipsize(null);
        button.setMinWidth(0);
        button.setMinHeight(dp(50));
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3509879A), shape(fill, 15), null));
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setTextColor(activity.getColor(ink));
        if (label != 0) button.setText(label);
        if (parent != null) add(parent, button, gap);
        return button;
    }

    Button field(LinearLayout parent, int label) {
        TextView caption = add(parent, text(label, 13, R.color.muted, false), 14);
        Button field = button(parent, 0, 6, R.color.well, R.color.ink);
        field.setId(View.generateViewId());
        caption.setLabelFor(field.getId());
        field.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        field.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0);
        field.setCompoundDrawablePadding(dp(6));
        return field;
    }

    void divider(LinearLayout parent) {
        View line = new View(activity);
        line.setBackgroundResource(R.color.divider);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, dp(1));
        params.topMargin = dp(12);
        parent.addView(line, params);
    }

    Dialog choose(int title, String[] entries, int index, IntConsumer onSelect) {
        Dialog dialog = new Dialog(activity, R.style.ChooserTheme);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = column();
        list.setPadding(dp(18), dp(18), dp(18), dp(12));
        add(list, text(title, 18, R.color.ink, true), 0);
        for (int i = 0; i < entries.length; i++) {
            final int position = i;
            RadioButton option = add(list, new RadioButton(activity), 6);
            option.setText(entries[i]);
            option.setSingleLine(false);
            option.setEllipsize(null);
            option.setTextColor(activity.getColor(R.color.ink));
            option.setChecked(i == index);
            option.setMinHeight(dp(48));
            option.setOnClickListener(v -> {
                dialog.dismiss();
                if (index != position) onSelect.accept(position);
            });
        }
        button(list, R.string.cancel, 10, R.color.well, R.color.teal)
                .setOnClickListener(v -> dialog.dismiss());
        scroll.addView(list);
        dialog.setContentView(scroll);
        dialog.show();
        dialog.getWindow().setLayout(dialogWidth(), WRAP_CONTENT);
        return dialog;
    }

    int dialogWidth() {
        return Math.max(1, Math.min(activity.getWindow().getDecorView().getWidth() - dp(24), dp(480)));
    }
}
