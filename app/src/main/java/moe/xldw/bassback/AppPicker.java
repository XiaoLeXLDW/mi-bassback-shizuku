package moe.xldw.bassback;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Edits one independent set. Filtering and Cancel never modify persisted selections. */
final class AppPicker {
    private final Activity activity;
    private final Views ui;
    private final Set<String> selected;
    private final Options adapter = new Options();
    private final List<AppList.Entry> all = new ArrayList<>();
    private TextView empty;
    private EditText search;
    private ListView list;

    AppPicker(Activity activity, Views ui, Set<String> initial) {
        this.activity = activity;
        this.ui = ui;
        selected = new LinkedHashSet<>(initial);
    }

    Dialog show(int title, Consumer<Set<String>> save) {
        Dialog dialog = new Dialog(activity, R.style.ChooserTheme);
        int maximum = Math.min(activity.getWindow().getDecorView().getHeight() - ui.dp(64), ui.dp(600));
        TextView heading = ui.text(title, 17, R.color.ink, true);
        // A floating window gets a smaller height budget when the keyboard appears.
        // Keep search and actions visible while the list alone gives up space.
        LinearLayout panel = new LinearLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int height = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                        ? maximum : Math.min(maximum, MeasureSpec.getSize(heightSpec));
                heading.setVisibility(height < ui.dp(340) ? GONE : VISIBLE);
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.max(1, height), MeasureSpec.EXACTLY));
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        ui.add(panel, heading, 0);
        search = ui.add(panel, new EditText(activity), 4);
        search.setHint(R.string.search);
        search.setContentDescription(activity.getString(R.string.search));
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setMinHeight(ui.dp(48));
        search.setImeOptions(EditorInfo.IME_ACTION_DONE);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { filter(); }
        });

        empty = ui.text(R.string.loading, 14, R.color.muted, false);
        empty.setGravity(Gravity.CENTER);
        panel.addView(empty, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        list = new ListView(activity);
        list.setDivider(null);
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        panel.addView(list, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        LinearLayout actions = ui.add(panel, ui.row(), 8);
        Button cancel = ui.button(null, R.string.cancel, 0, R.color.well, R.color.teal);
        Button apply = ui.button(null, R.string.save, 0, R.color.amber, R.color.on_amber);
        actions.addView(cancel, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        right.setMarginStart(ui.dp(8));
        actions.addView(apply, right);
        cancel.setOnClickListener(v -> dialog.dismiss());
        apply.setEnabled(false);
        apply.setAlpha(0.6f);
        apply.setOnClickListener(v -> {
            dialog.dismiss();
            save.accept(new LinkedHashSet<>(selected));
        });

        dialog.setContentView(panel);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        dialog.getWindow().setLayout(ui.dialogWidth(), WRAP_CONTENT);

        Thread loader = new Thread(() -> {
            try {
                List<AppList.Entry> entries = discover();
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    all.addAll(entries);
                    empty.setText(R.string.empty);
                    apply.setEnabled(true);
                    apply.setAlpha(1);
                    filter();
                });
            } catch (RuntimeException unavailable) {
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) empty.setText(R.string.load_failed);
                });
            }
        }, "BassBack-app-list");
        dialog.setOnDismissListener(ignored -> loader.interrupt());
        loader.start();
        return dialog;
    }

    private List<AppList.Entry> discover() {
        PackageManager pm = activity.getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, AppList.Entry> entries = new HashMap<>();
        for (ResolveInfo result : pm.queryIntentActivities(launcher, 0)) {
            if (Thread.currentThread().isInterrupted()) return new ArrayList<>();
            if (result.activityInfo == null || !result.activityInfo.exported) continue;
            ApplicationInfo app = result.activityInfo.applicationInfo;
            if (app == null || app.uid == Process.myUid() || app.uid < Process.FIRST_APPLICATION_UID
                    || entries.containsKey(app.packageName)) continue;
            String label;
            try {
                label = pm.getApplicationLabel(app).toString().trim();
            } catch (RuntimeException unavailable) {
                label = app.packageName;
            }
            entries.put(app.packageName, new AppList.Entry(app.packageName, label, true));
        }
        for (String name : selected) entries.putIfAbsent(name,
                new AppList.Entry(name, activity.getString(R.string.missing), false));
        List<AppList.Entry> found = new ArrayList<>(entries.values());
        Locale locale = activity.getResources().getConfiguration().getLocales().get(0);
        AppList.sort(found, locale);
        return found;
    }

    private void filter() {
        adapter.entries = AppList.matching(all, search.getText().toString());
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private final class Options extends BaseAdapter {
        List<AppList.Entry> entries = new ArrayList<>();
        @Override public int getCount() { return entries.size(); }
        @Override public AppList.Entry getItem(int index) { return entries.get(index); }
        @Override public long getItemId(int index) { return index; }

        @Override public View getView(int index, View recycled, ViewGroup parent) {
            LinearLayout row;
            if (recycled == null) {
                row = ui.column();
                TextView header = ui.add(row, ui.text(0, 13, R.color.teal, true), 10);
                header.setAccessibilityHeading(true);
                CheckBox choice = ui.add(row, new CheckBox(activity), 0);
                choice.setTextSize(14);
                choice.setMinHeight(ui.dp(56));
                choice.setSingleLine(false);
                choice.setTextColor(activity.getColor(R.color.ink));
                choice.setPaddingRelative(ui.dp(6), ui.dp(8), ui.dp(4), ui.dp(8));
            } else {
                row = (LinearLayout) recycled;
            }
            AppList.Entry item = getItem(index);
            TextView header = (TextView) row.getChildAt(0);
            boolean section = index == 0 || item.common != getItem(index - 1).common;
            header.setVisibility(section ? View.VISIBLE : View.GONE);
            if (section) header.setText(item.common ? R.string.common
                    : index == 0 ? R.string.all_apps : R.string.other);

            CheckBox choice = (CheckBox) row.getChildAt(1);
            int start = item.label.length() + 1;
            SpannableString details = new SpannableString(item.label + "\n" + item.name);
            details.setSpan(new RelativeSizeSpan(0.84f), start, details.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            details.setSpan(new ForegroundColorSpan(activity.getColor(R.color.muted)),
                    start, details.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            choice.setText(details);
            choice.setOnCheckedChangeListener(null);
            choice.setChecked(selected.contains(item.name));
            choice.setOnCheckedChangeListener((v, checked) -> {
                if (checked) selected.add(item.name);
                else selected.remove(item.name);
            });
            return row;
        }
    }
}
