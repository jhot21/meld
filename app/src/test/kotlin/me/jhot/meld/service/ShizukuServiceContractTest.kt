package me.jhot.meld.service

import android.os.IBinder
import me.jhot.meld.IShizukuService
import org.junit.Assert.assertEquals
import org.junit.Test

class ShizukuServiceContractTest {

    /**
     * Shizuku stops a user service by sending this fixed transaction. A `destroy` with any other
     * code is never called, and every bind leaves a helper process behind.
     */
    @Test
    fun destroyUsesTheTransactionShizukuSends() {
        val field = IShizukuService.Stub::class.java.getDeclaredField("TRANSACTION_destroy")
        field.isAccessible = true
        assertEquals(IBinder.FIRST_CALL_TRANSACTION + 16777114, field.getInt(null))
    }
}
