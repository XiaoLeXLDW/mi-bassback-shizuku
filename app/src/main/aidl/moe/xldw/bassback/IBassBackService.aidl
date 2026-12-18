package moe.xldw.bassback;

import android.os.Bundle;

interface IBassBackService {
    Bundle configure(in Bundle settings, boolean bypass) = 1;
    Bundle snapshot() = 2;
    String disable() = 3;
    int getProtocolVersion() = 4;
    int getServiceGeneration() = 5;
    void destroy() = 16777114;
}
