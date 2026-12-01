package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen

private fun <T> requireOk(result: Result<T, McError>, context: String): T =
    when (result) {
        is Result.Ok -> result.value
        is Result.Err -> throw IllegalStateException("$context failed: ${result.error}")
    }

/** Prints a verified first batch for all eight ClickMode entries.
 * Inputs: args (unused). Returns: Unit.
 * Errors: throws IllegalStateException if any mode fails validation, planning, or first-batch emission.
 * Side effects: writes eight labelled plan sections to stdout.
 * Invariants: iterates ClickMode.entries using ordinal-indexed config builders (no when chain).
 * Ownership/lifetime: process-scoped verification entrypoint. */
public fun main(args: Array<String>) {
    val screen = requireOk(Screen.create(1080L, 1920L), "Screen.create")
    val capabilities = requireOk(
        Capabilities.create(10, 60_000_000_000L, 120.0, 1_000_000L, 1.0, 1_000L),
        "Capabilities.create",
    )
    val random = requireOk(RandomSource.create(42L), "RandomSource.create")
    val batchBuffer = requireOk(BatchBuffer.create(capabilities.maxConcurrentContacts), "BatchBuffer.create")
    val region = requireOk(Region.create(Point(100, 200), Point(500, 800), screen), "Region.create")
    val path = requireOk(
        Path.create(listOf(Point(100, 200), Point(300, 400), Point(500, 800)), screen),
        "Path.create",
    )
    val macro = requireOk(
        Macro.create(
            id = "harness_macro",
            name = "Harness Macro",
            captureWidth = 1080L,
            captureHeight = 1920L,
            contacts = listOf(
                RecordedContact(0L, Point(200, 300), 10_000_000L),
                RecordedContact(50_000_000L, Point(400, 600), 10_000_000L),
            ),
        ),
        "Macro.create",
    )
    val humanizer = HumanizerConfig(enabled = true)

    val configBuilders: Array<() -> Result<RunConfig, McError>> = arrayOf(
        {
            RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(Point(540, 960)),
                periodNanos = 20_000_000L,
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.Multipoint,
                points = listOf(Point(200, 300), Point(400, 500), Point(600, 700)),
                pointPeriodsNanos = listOf(20_000_000L, 30_000_000L, 50_000_000L),
                pointPhasesNanos = listOf(0L, 5_000_000L, 10_000_000L),
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.Synchronous,
                points = listOf(Point(200, 300), Point(400, 500), Point(600, 700)),
                periodNanos = 40_000_000L,
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.LongClick,
                points = listOf(Point(540, 960)),
                periodNanos = 20_000_000L,
                contactDurationNanos = 150_000_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.Replay,
                macro = macro,
                periodNanos = 20_000_000L,
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.SlidingClick,
                path = path,
                periodNanos = 20_000_000L,
                contactDurationNanos = 500_000_000L,
                humanizer = humanizer,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.PerimeterClick,
                region = region,
                periodNanos = 20_000_000L,
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
                perimeterStepPx = 50L,
            )
        },
        {
            RunConfig.create(
                mode = ClickMode.RegionClick,
                region = region,
                periodNanos = 20_000_000L,
                contactDurationNanos = 5_000_000L,
                humanizer = humanizer,
            )
        },
    )

    val scratch = PlannedContact()
    for (mode in ClickMode.entries) {
        val rawConfig = requireOk(configBuilders[mode.ordinal](), "RunConfig.create($mode)")
        val validated = requireOk(rawConfig.validate(capabilities, screen), "RunConfig.validate($mode)")
        val plan = requireOk(ModePlanners.plan(validated, capabilities, screen, random), "ModePlanners.plan($mode)")
        val step = requireOk(plan.nextBatch(batchBuffer), "Plan.nextBatch($mode)")
        if (step.contactCount <= 0) {
            throw IllegalStateException("Mode $mode emitted 0 contacts in first batch")
        }
        println("=== ${mode.name} | rescale=${plan.rescaleApplied} | hasMore=${step.hasMore} | count=${step.contactCount} ===")
        for (i in 0 until step.batch.size) {
            requireOk(step.batch.read(i, scratch), "BatchBuffer.read($mode, $i)")
            println(
                "  [$i] id=${scratch.contactId} (${scratch.x},${scratch.y})->(${scratch.endX},${scratch.endY}) " +
                    "offset=${scratch.startOffsetNanos}ns dur=${scratch.durationNanos}ns continues=${scratch.continues}",
            )
        }
    }
}
