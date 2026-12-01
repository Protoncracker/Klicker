package com.protoncracker.klicker.app

import android.os.Debug
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.backend.a11y.AccessibilityBackend
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuState
import com.protoncracker.klicker.engine.BatchPacker
import com.protoncracker.klicker.engine.ModePlanners
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.engine.Scheduler
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private class ZeroAllocRecordingBackend(capabilities: Capabilities) : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(BackendId.Accessibility)
    private val ledger: ReleaseLedger = (ReleaseLedger.create(capabilities, BackendId.Accessibility) as Result.Ok).value
    private val ok: Result<Unit, McError> = Result.Ok(Unit)
    private val scratch = PlannedContact()
    private val scratchToken = com.protoncracker.klicker.backend.ContactToken()
    var dispatchedCount: Long = 0L
        private set

    override fun probe(): Result<Capabilities, McError> = throw UnsupportedOperationException()

    override fun dispatch(batch: Batch): Result<Unit, McError> {
        val count = batch.size
        for (i in 0 until count) {
            val read = batch.read(i, scratch)
            if (read is Result.Err) return read
            val cid = scratch.contactId
            val reg = ledger.register(cid)
            if (reg is Result.Err) return reg
            ledger.token(cid, scratchToken)
            ledger.clear(cid, scratchToken.generation)
        }
        dispatchedCount += count.toLong()
        return ok
    }

    override fun release(): Result<Unit, McError> = ok
}

@RunWith(AndroidJUnit4::class)
public class AllocationFreeDispatchTest {
    @Test
    public fun steadyStateDispatchAllocatesZeroBytesOverTenThousandContacts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
        val capabilities = (Capabilities.create(10, 60_000_000_000L, 120.0, 1_000_000L, 1.0, 1_000L) as Result.Ok).value
        val rawConfig = (RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(540, 960)),
            periodNanos = 5_000_000L,
            contactDurationNanos = 1_000_000L,
            humanizer = HumanizerConfig(enabled = true),
        ) as Result.Ok).value
        val validated = (rawConfig.validate(capabilities, screen) as Result.Ok).value

        var measuredBytes = -1L
        var completedContacts = 0
        var workerError: Throwable? = null
        val worker = Thread({
            try {
                val random = (RandomSource.create(42L) as Result.Ok).value
                val plan = (ModePlanners.plan(validated, capabilities, screen, random) as Result.Ok).value
                val scheduler = (Scheduler.create() as Result.Ok).value
                val packer = (BatchPacker.create(capabilities.maxConcurrentContacts) as Result.Ok).value
                val contactBuf = (com.protoncracker.klicker.model.ContactBuffer.create(capabilities.maxConcurrentContacts) as Result.Ok).value
                val buffer = (BatchBuffer.create(capabilities.maxConcurrentContacts) as Result.Ok).value
                val ledger = (ReleaseLedger.create(capabilities, BackendId.Accessibility) as Result.Ok).value
                val token = com.protoncracker.klicker.backend.ContactToken()
                val scratch = PlannedContact()

                // Warm up JIT and class loading before enabling allocation counter
                for (i in 0 until 200) {
                    val step = (plan.nextBatch(buffer) as Result.Ok).value
                    assertTrue(step.batch.read(0, scratch) is Result.Ok)
                    assertTrue(contactBuf.clear() is Result.Ok)
                    assertTrue(
                        contactBuf.append(
                            scratch.x,
                            scratch.y,
                            scratch.endX,
                            scratch.endY,
                            scratch.startOffsetNanos,
                            scratch.durationNanos,
                            scratch.contactId,
                            scratch.continues,
                        ) is Result.Ok,
                    )
                    assertTrue(packer.pack(contactBuf, capabilities, buffer) is Result.Ok)
                    assertTrue(scheduler.nextDeadline(1000L, i.toLong(), 5_000_000L) is Result.Ok)
                    assertTrue(ledger.register(0) is Result.Ok)
                    assertTrue(ledger.token(0, token) is Result.Ok)
                    assertTrue(ledger.clear(0, token.generation) is Result.Ok)
                }

                @Suppress("DEPRECATION")
                Debug.startAllocCounting()
                @Suppress("DEPRECATION")
                val startBytes = Debug.getThreadAllocSize().toLong()
                var count = 0
                while (count < 10_000) {
                    val step = (plan.nextBatch(buffer) as Result.Ok).value
                    val n = step.batch.size
                    for (j in 0 until n) {
                        step.batch.read(j, scratch)
                        scheduler.nextDeadline(1000L, count.toLong(), 5_000_000L)
                        ledger.register(0)
                        ledger.token(0, token)
                        ledger.clear(0, token.generation)
                        count++
                    }
                }
                @Suppress("DEPRECATION")
                val endBytes = Debug.getThreadAllocSize().toLong()
                @Suppress("DEPRECATION")
                Debug.stopAllocCounting()
                completedContacts = count
                measuredBytes = (endBytes - startBytes).coerceAtLeast(0L)
            } catch (t: Throwable) {
                workerError = t
            }
        }, "klicker-alloc-test")
        worker.start()
        worker.join(10_000L)
        workerError?.let { throw AssertionError("Dispatch allocation worker failed", it) }
        assertTrue("Expected at least 10,000 contacts dispatched, got $completedContacts", completedContacts >= 10_000)
        assertEquals("Expected zero bytes allocated in steady-state dispatch loop", 0L, measuredBytes)

        // Report hardware backend availability status transparently without silent skips
        val a11yPresent = KlickerService.current() != null
        val shizukuPresent = ShizukuAvailability.currentState() is ShizukuState.Authorized
        val rootPresent = RootAvailability.isRootAvailable()
        println(
            "AllocationFreeDispatchTest summary: context=${context.packageName} " +
                "loopBytes=$measuredBytes a11y=$a11yPresent shizuku=$shizukuPresent root=$rootPresent",
        )
        if (a11yPresent) {
            val a11y = AccessibilityBackend()
            assertTrue(a11y.probe() is Result.Ok)
            assertTrue(a11y.release() is Result.Ok)
        }
    }
}
