package moe.xldw.bassback.audio;

import android.content.Context;

public final class PrivilegedAudioContext {
    public static Context systemContext() { return new Context(); }
}
