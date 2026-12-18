package moe.xldw.bassback;

import android.os.Bundle;

interface IBassBackService {
    abstract class Stub implements IBassBackService { }
    Bundle configure(Bundle params, boolean bypass);
    Bundle snapshot();
    String disable();
    void destroy();
    int getProtocolVersion();
    int getServiceGeneration();
}

final class BuildConfig {
    static final String APPLICATION_ID = "moe.xldw.bassback";
}
