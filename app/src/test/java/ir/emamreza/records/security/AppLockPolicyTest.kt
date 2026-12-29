package ir.emamreza.records.security

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLockPolicyTest {
    @Test
    fun lockoutStartsAfterFiveFailuresAndIncreasesToAFifteenMinuteCap() {
        assertEquals(0L, AppLockManager.lockoutDelayMs(0))
        assertEquals(0L, AppLockManager.lockoutDelayMs(4))
        assertEquals(30_000L, AppLockManager.lockoutDelayMs(5))
        assertEquals(60_000L, AppLockManager.lockoutDelayMs(6))
        assertEquals(120_000L, AppLockManager.lockoutDelayMs(7))
        assertEquals(240_000L, AppLockManager.lockoutDelayMs(8))
        assertEquals(480_000L, AppLockManager.lockoutDelayMs(9))
        assertEquals(900_000L, AppLockManager.lockoutDelayMs(10))
        assertEquals(900_000L, AppLockManager.lockoutDelayMs(100))
    }
}
