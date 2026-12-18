package moe.xldw.bassback;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

public final class BassBackTileService extends TileService {
    private BackendController controller;
    private boolean listening;
    private boolean awaitingStart;
    private final Runnable listener = this::render;

    @Override public void onCreate() {
        super.onCreate();
        controller = BackendController.get(this);
    }

    @Override public void onStartListening() {
        super.onStartListening();
        listening = true;
        controller.addListener(listener);
        render();
        controller.refresh();
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (listening) render();
    }

    @Override public void onStopListening() {
        listening = false;
        awaitingStart = false;
        controller.removeListener(listener);
        super.onStopListening();
    }

    @Override public void onDestroy() {
        listening = false;
        if (controller != null) controller.removeListener(listener);
        super.onDestroy();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::toggle);
        else toggle();
    }

    private void toggle() {
        Bundle data = controller.snapshot();
        if (data.getBoolean("busy")) return;
        if (data.getBoolean("needsPermission")) {
            openActivity();
        } else if (data.getBoolean("running")) {
            controller.stop();
        } else {
            awaitingStart = true;
            controller.start(false);
        }
    }

    private void render() {
        if (!listening) return;
        Bundle data = controller.snapshot();
        boolean needsAccess = data.getBoolean("needsPermission");
        boolean busy = data.getBoolean("busy");
        boolean active = data.getBoolean("running");
        if (awaitingStart && !busy && (active || needsAccess || !data.getString("error", "").isEmpty())) {
            awaitingStart = false;
            if (needsAccess) openActivity();
        }
        Context local = AppLanguage.localized(this);
        String label = local.getString(R.string.app_name);
        String sub = local.getString(PanelState.status(data.getString("state", "STOPPED"), busy, needsAccess));
        try {
            Tile tile = getQsTile();
            if (tile == null) return;
            int state = busy ? Tile.STATE_UNAVAILABLE :
                    active && !needsAccess ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE;
            if (state == tile.getState() && label.equals(tile.getLabel()) && sub.equals(tile.getSubtitle())) {
                return;
            }
            tile.setLabel(label);
            tile.setSubtitle(sub);
            if (Build.VERSION.SDK_INT >= 30) tile.setStateDescription(sub);
            tile.setContentDescription(local.getString(R.string.tile_description, label, sub));
            tile.setState(state);
            tile.updateTile();
        } catch (IllegalStateException | SecurityException disconnected) {
            Log.d("BassBackTile", "Tile session ended", disconnected);
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private void openActivity() {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(intent);
            }
        } catch (RuntimeException disconnected) {
            Log.w("BassBackTile", "Cannot open settings", disconnected);
        }
    }
}
