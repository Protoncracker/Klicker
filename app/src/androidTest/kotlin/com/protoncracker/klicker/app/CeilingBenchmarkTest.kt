package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuState
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class CeilingBenchmarkTest {
    @Test
    public fun reportMeasuredCeilingPerAvailableBackend() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        wiring.reprobeBackends()

        var anyProbed = false
        for (id in BackendId.entries) {
            when (val res = wiring.registry.probeResult(id)) {
                is Result.Ok -> {
                    anyProbed = true
                    val caps = res.value
                    assertTrue(caps.measuredCeilingCps > 0.0)
                    assertTrue(caps.probedAtEpochMillis > 0L)
                    println(
                        "CEILING_BENCHMARK|backend=${id.name}|cps=${caps.measuredCeilingCps}|" +
                            "probedAt=${caps.probedAtEpochMillis}|maxContacts=${caps.maxConcurrentContacts}",
                    )
                }
                is Result.Err -> {
                    println("CEILING_BENCHMARK|backend=${id.name}|SKIPPED|reason=${res.error}")
                }
            }
        }

        val shizuku = ShizukuAvailability.currentState()
        val root = RootAvailability.isRootAvailable()
        val a11y = KlickerService.current() != null
        Assume.assumeTrue(
            "SKIPPED[CeilingBenchmarkTest]: no live backend enabled (a11y=$a11y, shizuku=$shizuku, root=$root)",
            anyProbed,
        )
    }
}
