package android.content;

public final class Context {
    public static final int MODE_PRIVATE = 0;
    public String[] packages = {"moe.xldw.bassback"};

    public Context getPackageManager() { return this; }
    public String[] getPackagesForUid(int uid) { return uid == 10510 ? packages : null; }
    public Object getLaunchIntentForPackage(String name) { throw new AssertionError(); }
    public SharedPreferences getSharedPreferences(String name, int mode) { throw new AssertionError(); }
}
