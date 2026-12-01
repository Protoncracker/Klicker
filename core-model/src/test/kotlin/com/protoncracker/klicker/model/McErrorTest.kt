package com.protoncracker.klicker.model

import org.junit.Assert.assertEquals
import org.junit.Test

public class McErrorTest {
    @Test public fun rootAndEveryFamilyAreExhaustivelyMatchable() {
        val errors: List<McError> = listOf(ErrConfig.EmptyPointSet(1, 0), ErrStore.BadMagic("file"),
            ErrBackend.Unavailable(BackendId.Root, "missing"), ErrPermission.Denied("overlay"),
            ErrRecord.Empty, ErrResilience.UncleanShutdown("profile"), McError.AllocationFailed)
        assertEquals((0..6).toList(), errors.map { error ->
            when (error) {
                is ErrConfig -> config(error)
                is ErrStore -> store(error)
                is ErrBackend -> backend(error)
                is ErrPermission -> permission(error)
                is ErrRecord -> record(error)
                is ErrResilience -> resilience(error)
                McError.AllocationFailed -> 6
            }
        })
    }
    private fun config(error: ErrConfig): Int = when(error) {
        is ErrConfig.OutOfBounds, is ErrConfig.EmptyPointSet, is ErrConfig.TooManyPoints,
        is ErrConfig.PeriodTooSmall, is ErrConfig.ModeMismatch -> 0
    }
    private fun store(error: ErrStore): Int = when(error) {
        is ErrStore.Io, is ErrStore.NoSpace, is ErrStore.Serialize, is ErrStore.BadMagic,
        is ErrStore.TruncatedFrame, is ErrStore.FutureVersion, is ErrStore.Oversize,
        is ErrStore.BadJson, is ErrStore.DuplicateKey, is ErrStore.UncertainDurability -> 1
    }
    private fun backend(error: ErrBackend): Int = when(error) {
        is ErrBackend.Unavailable, is ErrBackend.ProbeFailed, is ErrBackend.Rejected,
        is ErrBackend.Overrun, is ErrBackend.NotRunning, is ErrBackend.ReleaseFailed,
        is ErrBackend.HelperDead, is ErrBackend.HelperProtocol, is ErrBackend.LostMidRun -> 2
    }
    private fun permission(error: ErrPermission): Int = when(error) {
        is ErrPermission.Denied, is ErrPermission.Revoked, ErrPermission.OverlayMissing, ErrPermission.ServiceDisabled -> 3
    }
    private fun record(error: ErrRecord): Int = when(error) {
        ErrRecord.Aborted, ErrRecord.Empty, is ErrRecord.LimitReached, is ErrRecord.ScreenChanged -> 4
    }
    private fun resilience(error: ErrResilience): Int = when(error) {
        is ErrResilience.UncleanShutdown, is ErrResilience.BootRestoreFailed, is ErrResilience.CapabilityLost -> 5
    }
}
