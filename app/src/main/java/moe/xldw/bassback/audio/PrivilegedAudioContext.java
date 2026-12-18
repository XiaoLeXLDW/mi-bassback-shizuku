package moe.xldw.bassback.audio;

import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Looper;
import android.os.Process;

/** Created only in the root/shell UserService. App and system contexts have the wrong op UID. */
public final class PrivilegedAudioContext {
    private PrivilegedAudioContext() { }

    static Context create(Context serviceContext) throws Exception {
        int uid = Process.myUid();
        if (uid != Process.SHELL_UID && uid != 0) throw new SecurityException("E_CALLER_UID " + uid);
        Context system = serviceContext != null ? serviceContext : systemContext();
        PackageManager pm = system.getPackageManager();
        String name = "com.android.shell";
        Context base = system;
        if (uid == Process.SHELL_UID) {
            if (pm.getPackageUid(name, 0) != uid) throw new SecurityException("E_SHELL_PACKAGE");
            base = system.createPackageContext(name, 0);
        } else {
            // AOSP root often has no installed APK. Do not attribute UID 0 to the shell package.
            String[] owners = pm.getPackagesForUid(uid);
            if (owners != null && owners.length > 0) {
                name = owners[0];
                base = system.createPackageContext(name, 0);
            } else {
                name = pm.getNameForUid(uid);
                if (name == null || name.isEmpty()) name = "root";
            }
        }
        String opPkg = name;
        Context wrapper = Build.VERSION.SDK_INT >= 31 ? attributed(base, opPkg)
                : new ContextWrapper(base) {
                    @Override public String getOpPackageName() { return opPkg; }
                };
        checkRouting(wrapper);
        return wrapper;
    }

    public static synchronized Context systemContext() throws Exception {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Object current = type.getMethod("currentActivityThread").invoke(null);
        if (current == null) {
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper();
            current = type.getMethod("systemMain").invoke(null);
        }
        return (Context) type.getMethod("getSystemContext").invoke(current);
    }

    @android.annotation.TargetApi(31)
    private static Context attributed(Context base, String opPkg) throws Exception {
        AttributionSource.Builder builder = new AttributionSource.Builder(Process.myUid())
                .setPackageName(opPkg);
        if (Build.VERSION.SDK_INT >= 34) builder.setPid(Process.myPid());
        else {
            try {
                AttributionSource.Builder.class.getMethod("setPid", int.class)
                        .invoke(builder, Process.myPid());
            } catch (NoSuchMethodException ignored) {
                // API 31-era AttributionSource versions without a PID slot carry UID + package.
            }
        }
        AttributionSource source = builder.build();
        return new ContextWrapper(base) {
            @Override public String getOpPackageName() { return opPkg; }
            @Override public AttributionSource getAttributionSource() { return source; }
        };
    }

    static void checkRouting(Context context) {
        if (context.checkSelfPermission("android.permission.MODIFY_AUDIO_ROUTING")
                != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("E_PERMISSION MODIFY_AUDIO_ROUTING");
        }
    }
}
