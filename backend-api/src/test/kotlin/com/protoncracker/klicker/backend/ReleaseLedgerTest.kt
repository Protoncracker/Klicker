package com.protoncracker.klicker.backend

import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun <T> Result<T, McError>.value(): T = (this as Result.Ok).value
private val success: Result<Unit, McError> = Result.Ok(Unit)
private fun ReleaseLedger.clearCurrent(id: Int): Result<Unit, McError> {
    val token = ContactToken()
    val result = token(id, token)
    return if (result is Result.Err) result else clear(id, token.generation)
}
private fun ledger(capacity: Int = 4): ReleaseLedger = ReleaseLedger.create(
    Capabilities.create(capacity, 60_000_000_000, 10.0, 1_000_000, 1.0, 1).value(), BackendId.Accessibility).value()

public class ReleaseLedgerTest {
    @Test public fun registrationPrecedesDispatchAndFailedDispatchKeepsContactOpen() {
        val ledger = ledger()
        assertTrue(ledger.register(0) is Result.Ok)
        val dispatchFailure = Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "injected"))
        assertTrue(dispatchFailure is Result.Err)
        assertEquals(1, ledger.openCount)
        var lifted = 0
        val release = ContactReleaser { lifted++; success }
        assertTrue(ledger.release(release) is Result.Ok)
        assertTrue(ledger.release(release) is Result.Ok)
        assertEquals(1, lifted)
        assertEquals(0, ledger.openCount)
    }
    @Test public fun duplicateInvalidAndBatchRegistrationRefusalsAreAtomic() {
        val ledger = ledger(2)
        assertTrue(ledger.register(-1) is Result.Err)
        assertTrue(ledger.register(2) is Result.Err)
        assertTrue(ledger.register(intArrayOf(0, 0), 2) is Result.Err)
        assertEquals(0, ledger.openCount)
        assertTrue(ledger.register(intArrayOf(0, 1), 2) is Result.Ok)
        assertTrue(ledger.register(0) is Result.Err)
        assertEquals(2, ledger.openCount)
        assertTrue(ledger.clearCurrent(0) is Result.Ok)
        assertTrue(ledger.clearCurrent(0) is Result.Ok)
        assertTrue(ledger.register(intArrayOf(0, 1), 2) is Result.Err)
        assertEquals(1, ledger.openCount)
    }
    @Test public fun concurrentReleaseLiftsEveryOpenContactExactlyOnce() {
        val ledger = ledger()
        ledger.register(intArrayOf(0, 1, 2, 3), 4)
        val lifted = AtomicInteger()
        val start = CountDownLatch(1)
        val outcomes = arrayOfNulls<Result<Unit, McError>>(16)
        val threads = List(16) { index -> Thread {
            start.await()
            outcomes[index] = ledger.release(ContactReleaser { lifted.incrementAndGet(); success })
        } }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(5000); assertTrue(!it.isAlive) }
        outcomes.forEach { assertTrue(it is Result.Ok) }
        assertEquals(4, lifted.get())
        assertEquals(0, ledger.openCount)
    }
    @Test public fun registrationDuringReleaseIsRefusedAndCompletionCanClear() {
        val ledger = ledger()
        ledger.register(0)
        val entered = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val thread = Thread { ledger.release(ContactReleaser {
            entered.countDown()
            assertTrue(completed.await(5, TimeUnit.SECONDS))
            success
        }) }
        thread.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertTrue(ledger.register(1) is Result.Err)
        assertTrue(ledger.clearCurrent(0) is Result.Ok)
        completed.countDown()
        thread.join(5000)
        assertTrue(!thread.isAlive)
        assertEquals(0, ledger.openCount)
    }
    @Test public fun releaseRefusalOrThrownCallbackRetainsContactsForRetry() {
        val ledger = ledger()
        ledger.register(0)
        val refused = ledger.release(ContactReleaser { Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "injected")) })
        assertTrue(refused is Result.Err && refused.error is ErrBackend.ReleaseFailed)
        assertEquals(listOf(0), ((refused as Result.Err).error as ErrBackend.ReleaseFailed).openContactIds)
        assertEquals(1, ledger.openCount)
        assertTrue(ledger.release(ContactReleaser { throw IllegalStateException("injected") }) is Result.Err)
        assertEquals(1, ledger.openCount)
        assertTrue(ledger.release(ContactReleaser { success }) is Result.Ok)
        assertEquals(0, ledger.openCount)
    }
    @Test public fun warmedRegisterClearAndAtomicBatchPathsAllocateZeroBytes() {
        val ledger = ledger()
        val ids = intArrayOf(0, 1)
        val token = ContactToken()
        repeat(200_000) { cycle(ledger, ids, token) }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(thread)
        repeat(100_000) { cycle(ledger, ids, token) }
        assertEquals(0L, bean.getThreadAllocatedBytes(thread) - before)
    }
    @Test public fun staleCompletionCannotClearAReusedSlot() {
        val ledger = ledger()
        val previous = ContactToken()
        ledger.register(0)
        ledger.token(0, previous)
        ledger.clear(0, previous.generation)
        ledger.register(0)
        assertTrue(ledger.clear(0, previous.generation) is Result.Err)
        assertEquals(1, ledger.openCount)
    }
    @Test public fun recursiveReleaseIsRefusedWithoutDeadlocking() {
        val ledger = ledger()
        ledger.register(0)
        assertTrue(ledger.release(ContactReleaser {
            assertTrue(ledger.release(ContactReleaser { success }) is Result.Err)
            success
        }) is Result.Ok)
        assertEquals(0, ledger.openCount)
    }
    private fun cycle(ledger: ReleaseLedger, ids: IntArray, token: ContactToken) {
        ledger.register(0); ledger.register(0); ledger.token(0, token); ledger.clear(0, token.generation)
        ledger.register(ids, 2)
        ledger.token(0, token); ledger.clear(0, token.generation)
        ledger.token(1, token); ledger.clear(1, token.generation)
    }
}
