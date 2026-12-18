package moe.xldw.bassback;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public final class UserServiceBinderHelperTest {
    @Test
    public void destroyTransactionMatchesShizukuUserServiceContract() {
        assertEquals(16_777_115, UserServiceBinderHelper.destroyTransactionCode());
        assertEquals(IBassBackService.Stub.TRANSACTION_destroy,
                UserServiceBinderHelper.destroyTransactionCode());
    }
}
