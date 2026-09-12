package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Test

class CrashCountTest {
    @Test
    fun anUpdateIsNotACrashAndACleanRunResetsTheCount() {
        // Died early on the same version: a crash.
        assertEquals(2, UpdateCheck.nextCrashCount(previous = 1, wasAlive = true, aliveVersion = 11, current = 11))
        // Died early because an update was installed: not a crash.
        assertEquals(0, UpdateCheck.nextCrashCount(previous = 1, wasAlive = true, aliveVersion = 11, current = 12))
        // The previous run passed its alive checkpoint: healthy.
        assertEquals(0, UpdateCheck.nextCrashCount(previous = 3, wasAlive = false, aliveVersion = 12, current = 12))
        // First start with this rule (no version recorded yet).
        assertEquals(0, UpdateCheck.nextCrashCount(previous = 1, wasAlive = true, aliveVersion = -1, current = 12))
    }
}
