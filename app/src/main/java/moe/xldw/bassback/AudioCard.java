package moe.xldw.bassback;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioDeviceInfo;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static moe.xldw.bassback.Views.display;

final class AudioCard {
    private final Context context;
    private final Views ui;
    private final LinearLayout panel;
    private final Map<String, String> labels = new HashMap<>();
    private final TextView backend, spatial, output, target, underruns, blocks;

    AudioCard(Context context, Views ui, LinearLayout panel) {
        this.context = context;
        this.ui = ui;
        this.panel = panel;
        ui.add(panel, ui.text(R.string.diagnostics, 18, R.color.ink, true), 0);
        backend = metric(R.string.backend);
        spatial = metric(R.string.spatializer);
        output = metric(R.string.device);
        target = metric(R.string.target);
        target.setTextColor(context.getColor(R.color.teal));
        underruns = metric(R.string.underruns);
        ui.divider(panel);
        blocks = ui.add(panel, ui.text(0, 12, R.color.muted, false), 12);
    }

    private TextView metric(int label) {
        Configuration config = context.getResources().getConfiguration();
        boolean stacked = config.screenWidthDp < 360 || config.fontScale > 1.15f;
        LinearLayout line = ui.add(panel, stacked ? ui.column() : ui.row(), 12);
        TextView key = ui.text(label, 13, R.color.muted, false);
        TextView value = ui.text(0, 14, R.color.ink, true);
        if (stacked) {
            ui.add(line, key, 0);
            ui.add(line, value, 2);
        } else {
            line.addView(key, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.37f));
            value.setGravity(Gravity.END);
            value.setPaddingRelative(ui.dp(8), 0, 0, 0);
            line.addView(value, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 0.63f));
        }
        return value;
    }

    void render(Bundle data) {
        int id = data.getInt("uid", -1);
        String name = switch (data.getString("backend", "")) {
            case "STELLAR" -> context.getString(R.string.stellar);
            case "SHIZUKU" -> context.getString(R.string.shizuku);
            default -> context.getString(R.string.unknown);
        };
        display(backend, id < 0 ? name : context.getString(R.string.backend_uid, name, id));
        int enabled = data.getInt("spatialEnabled", -1);
        int capable = data.getInt("spatialCapable", -1);
        display(spatial, enabled < 0 && capable < 0 ? context.getString(R.string.unknown) :
                context.getString(R.string.spatial_detail,
                        flag(enabled, R.string.enabled, R.string.disabled),
                        flag(capable, R.string.supported, R.string.unsupported)));
        display(output, deviceName(data.getInt("device")));
        display(target, targets(data));
        int misses = data.getInt("underruns");
        display(underruns, data.containsKey("underruns") ?
                context.getString(R.string.count, misses) : context.getString(R.string.unknown));
        underruns.setTextColor(context.getColor(misses > 0 ? R.color.error : R.color.ink));
        display(blocks, context.getString(R.string.blocks, data.getLong("blocks"), data.getLong("signalBlocks")));
    }

    private String flag(int value, int yes, int no) {
        return context.getString(value < 0 ? R.string.unknown : value == 1 ? yes : no);
    }

    private String targets(Bundle data) {
        String[] packages = data.getStringArray("packages");
        if (!"RELAYING".equals(data.getString("state")) || packages == null || packages.length == 0) {
            labels.clear();
            return context.getString("STANDBY".equals(data.getString("state"))
                    ? R.string.listening : R.string.unknown);
        }
        Set<String> apps = new LinkedHashSet<>();
        for (String pkg : packages) apps.add(labels.computeIfAbsent(pkg, this::label));
        String text = String.join(", ", apps);
        int rate = data.getInt("rate");
        return rate > 0 ? context.getString(R.string.target_rate, text, rate / 1000) : text;
    }

    private String label(String name) {
        try {
            PackageManager pm = context.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            return name;
        }
    }

    private String deviceName(int type) {
        int label = switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE ->
                    R.string.device_speaker;
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> R.string.device_earpiece;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES ->
                    R.string.device_wired;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
                    AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID -> R.string.device_bt;
            case AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.device_usb;
            default -> 0;
        };
        if (type <= 0) return context.getString(R.string.unknown);
        return label == 0 ? context.getString(R.string.device_type, type) : context.getString(label);
    }
}
