package moe.xldw.bassback;

import android.app.Activity;
import android.app.Dialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Insets;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Arrays;
import java.util.Set;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static moe.xldw.bassback.Views.display;

public final class MainActivity extends Activity {
    private static final String[] BACKENDS = {"AUTO", "STELLAR", "SHIZUKU"};
    private static final String[] MODES = {"SELECTED_APPS", "GLOBAL_UNSPATIALIZED"};

    private final Runnable listener = this::render;
    private BackendController controller;
    private Settings settings;
    private Views ui;
    private ScrollView scroll;
    private TextView badge, hint, error, backendLock, globalHint, listTitle;
    private Button power, compare, backend, mode, apps;
    private Switch speaker;
    private AudioCard audio;
    private Dialog dialog;
    private String[] backendNames, modeNames;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.localized(base));
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        controller = BackendController.get(this);
        ui = new Views(this);
        backendNames = new String[] {getString(R.string.auto_backend),
                getString(R.string.stellar), getString(R.string.shizuku)};
        modeNames = new String[] {getString(R.string.selected), getString(R.string.global)};

        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.setVerticalScrollBarEnabled(false);
        installInsets();
        LinearLayout page = ui.column();
        page.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(24));
        buildControls(ui.panel(page, true));
        audio = new AudioCard(this, ui, ui.panel(page, false));
        buildSettings(ui.panel(page, false));
        ui.add(page, ui.text(R.string.privacy, 13, R.color.muted, false), 16);
        scroll.addView(page);
        setContentView(scroll);
        render();
        if (saved != null) scroll.post(() -> scroll.scrollTo(0, saved.getInt("scroll")));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("scroll", scroll.getScrollY());
        super.onSaveInstanceState(out);
    }

    @Override protected void onStart() {
        super.onStart();
        controller.addListener(listener);
        render();
        controller.refresh();
    }

    @Override protected void onStop() {
        controller.removeListener(listener);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    private void installInsets() {
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else {
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe;
            if (Build.VERSION.SDK_INT >= 30) {
                safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            } else {
                safe = insets.getSystemWindowInsets();
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) safe = Insets.max(safe, Insets.of(cutout.getSafeInsetLeft(),
                        cutout.getSafeInsetTop(), cutout.getSafeInsetRight(), cutout.getSafeInsetBottom()));
            }
            int width = ui.dp(getResources().getConfiguration().screenWidthDp);
            int margin = Math.max(0, (width - safe.left - safe.right - ui.dp(640)) / 2);
            view.setPadding(margin + safe.left, safe.top, margin + safe.right, safe.bottom);
            return insets;
        });
    }

    private void buildControls(LinearLayout hero) {
        LinearLayout header = ui.add(hero, ui.row(), 0);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.brand_app_icon);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setBackground(ui.shape(R.color.hero_plate, 16));
        icon.setClipToOutline(true);
        header.addView(icon, ui.dp(60), ui.dp(60));
        LinearLayout title = ui.column();
        title.setPaddingRelative(ui.dp(14), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        ui.add(title, ui.text(R.string.app_name, 24, R.color.hero_ink, true), 0);
        badge = ui.text(0, 12, R.color.hero_cyan, true);
        badge.setBackground(ui.shape(R.color.hero_plate, 20));
        badge.setPadding(ui.dp(11), ui.dp(4), ui.dp(11), ui.dp(4));
        LinearLayout.LayoutParams pill = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        pill.topMargin = ui.dp(4);
        title.addView(badge, pill);
        hint = ui.add(hero, ui.text(0, 14, R.color.hero_muted, false), 16);
        error = ui.add(hero, ui.text(0, 13, R.color.on_error, false), 8);
        error.setTextIsSelectable(true);

        power = ui.button(hero, 0, 16, R.color.amber, R.color.on_amber);
        power.setOnClickListener(v -> {
            if (controller.snapshot().getBoolean("running")) controller.stop();
            else controller.start(true);
        });
        compare = ui.button(hero, 0, 10, R.color.hero_plate, R.color.hero_cyan);
        compare.setOnClickListener(v -> controller.setBypass(!controller.snapshot().getBoolean("bypass")));
    }

    private void buildSettings(LinearLayout group) {
        ui.add(group, ui.text(R.string.strategy, 18, R.color.ink, true), 0);
        backend = ui.field(group, R.string.backend);
        backendLock = ui.add(group, ui.text(R.string.backend_locked, 13, R.color.muted, false), 6);
        backend.setOnClickListener(v -> dialog = ui.choose(R.string.backend, backendNames,
                indexOf(BACKENDS, settings.backend), i -> controller.update(new Settings(
                        BACKENDS[i], settings.mode, settings.selected, settings.excluded, settings.speakerOnly))));
        mode = ui.field(group, R.string.scope);
        globalHint = ui.add(group, ui.text(R.string.hint_global, 13, R.color.muted, false), 6);
        mode.setOnClickListener(v -> dialog = ui.choose(R.string.scope, modeNames,
                indexOf(MODES, settings.mode), i -> controller.update(new Settings(
                        settings.backend, MODES[i], settings.selected, settings.excluded, settings.speakerOnly))));
        listTitle = ui.add(group, ui.text(0, 13, R.color.muted, false), 14);
        apps = ui.button(group, 0, 6, R.color.well, R.color.teal);
        apps.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        apps.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0);
        apps.setId(View.generateViewId());
        listTitle.setLabelFor(apps.getId());
        apps.setOnClickListener(v -> editApps());
        ui.divider(group);

        speaker = ui.add(group, new Switch(this), 10);
        speaker.setText(R.string.speaker_only);
        speaker.setSingleLine(false);
        speaker.setEllipsize(null);
        speaker.setTextColor(getColor(R.color.ink));
        speaker.setTextSize(15);
        speaker.setSwitchPadding(ui.dp(12));
        speaker.setMinHeight(ui.dp(48));
        speaker.setOnClickListener(v -> controller.update(new Settings(settings.backend, settings.mode,
                settings.selected, settings.excluded, speaker.isChecked())));
        ui.add(group, ui.text(R.string.speaker_hint, 13, R.color.muted, false), 4);
        ui.divider(group);

        Button language = ui.field(group, R.string.language);
        String[] options = AppLanguage.options(this);
        language.setText(options[AppLanguage.current(this)]);
        language.setOnClickListener(v -> dialog = ui.choose(R.string.language, options,
                AppLanguage.current(this), index -> AppLanguage.select(this, index)));
        ui.button(group, R.string.add_tile, 12, R.color.well, R.color.teal)
                .setOnClickListener(v -> addTile());
    }

    private void editApps() {
        boolean global = MODES[1].equals(settings.mode);
        Set<String> initial = global ? settings.excluded : settings.selected;
        dialog = new AppPicker(this, ui, initial).show(global ? R.string.exclusions : R.string.targets,
                names -> controller.update(new Settings(settings.backend, settings.mode,
                        global ? settings.selected : names, global ? names : settings.excluded, settings.speakerOnly)));
    }

    private void addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                getSystemService(StatusBarManager.class).requestAddTileService(
                        new ComponentName(this, BassBackTileService.class), getString(R.string.app_name),
                        Icon.createWithResource(this, R.drawable.ic_qs_tile), getMainExecutor(), result -> {
                            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                    || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                                toast(R.string.tile_added);
                            } else if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                                toast(R.string.tile_fallback);
                            }
                        });
                return;
            } catch (RuntimeException unavailable) {
                // Some OEM control centers only support manual placement.
            }
        }
        toast(R.string.tile_fallback);
    }

    private void toast(int message) {
        if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void render() {
        Bundle data = controller.snapshot();
        settings = Settings.load(this);
        String state = data.getString("state", "STOPPED");
        String failure = data.getString("error", "");
        boolean busy = data.getBoolean("busy");
        boolean running = data.getBoolean("running");
        boolean access = data.getBoolean("needsPermission");
        boolean global = MODES[1].equals(settings.mode);

        display(badge, PanelState.status(state, busy, access));
        badge.setTextColor(getColor(access || !failure.isEmpty() ? R.color.amber : R.color.hero_cyan));
        int message = running && access ? R.string.hint_stop : PanelState.hint(state, failure, access,
                !global && settings.selected.isEmpty(), data.getString("guard", ""));
        display(hint, message == R.string.hint_relay && data.getBoolean("outputSleeping")
                ? R.string.hint_output_sleep : message);
        error.setVisibility(failure.isEmpty() ? View.GONE : View.VISIBLE);
        display(error, failure);
        display(power, running ? R.string.disable : R.string.enable);
        compare.setVisibility(running && !access && !"ERROR".equals(state) ? View.VISIBLE : View.GONE);
        display(compare, data.getBoolean("bypass") ? R.string.ab_relay : R.string.ab_original);
        audio.render(data);

        display(backend, backendNames[indexOf(BACKENDS, settings.backend)]);
        backendLock.setVisibility(running ? View.VISIBLE : View.GONE);
        display(mode, modeNames[indexOf(MODES, settings.mode)]);
        globalHint.setVisibility(global ? View.VISIBLE : View.GONE);
        display(listTitle, global ? R.string.exclusions : R.string.targets);
        display(apps, getString(R.string.number_selected,
                (global ? settings.excluded : settings.selected).size()));
        speaker.setChecked(settings.speakerOnly);
        setAvailable(backend, !busy && !running);
        for (View control : new View[] {power, compare, mode, apps, speaker}) setAvailable(control, !busy);
    }

    private static int indexOf(String[] items, String item) {
        return Math.max(0, Arrays.asList(items).indexOf(item));
    }

    private static void setAvailable(View control, boolean available) {
        control.setEnabled(available);
        control.setAlpha(available ? 1f : 0.6f);
    }
}
