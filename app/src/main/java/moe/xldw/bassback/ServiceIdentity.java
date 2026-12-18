package moe.xldw.bassback;

/** Stable manager identities. Bump generation when existing daemons must be replaced. */
public final class ServiceIdentity {
    public static final int PROTOCOL_VERSION = 1;
    // Generation 2 tore down the mix even for millisecond gaps between clips.
    public static final int USER_SERVICE_GENERATION = 3;
    public static final String STELLAR_PROCESS_SUFFIX = "bassback_stellar";
    public static final String SHIZUKU_PROCESS_SUFFIX = "bassback_shizuku";
    public static final String SHIZUKU_SERVICE_TAG = "moe.xldw.bassback.audio";

    private ServiceIdentity() { }
}
