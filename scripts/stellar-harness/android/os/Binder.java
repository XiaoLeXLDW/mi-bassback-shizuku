package android.os;

public final class Binder {
    private static final ThreadLocal<Integer> UID = ThreadLocal.withInitial(() -> 10510);
    public static int getCallingUid() { return UID.get(); }
    public static long clearCallingIdentity() {
        int old = UID.get();
        UID.set(Process.myUid());
        return old;
    }
    public static void restoreCallingIdentity(long value) { UID.set((int) value); }
}
