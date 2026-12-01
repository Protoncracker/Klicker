package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.FreeRunPlanner
import com.protoncracker.klicker.engine.planner.LongClickPlanner
import com.protoncracker.klicker.engine.planner.MultipointPlanner
import com.protoncracker.klicker.engine.planner.PerimeterClickPlanner
import com.protoncracker.klicker.engine.planner.RegionClickPlanner
import com.protoncracker.klicker.engine.planner.ReplayPlanner
import com.protoncracker.klicker.engine.planner.SlidingClickPlanner
import com.protoncracker.klicker.engine.planner.StepsPlanner
import com.protoncracker.klicker.engine.planner.SynchronousPlanner
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** Strategy producing a lazy capability-bounded Plan from validated configuration. */
public interface ModePlanner {
    /** Builds a lazy Plan for the given validated config, capabilities, screen, and PRNG.
     * Inputs: validated RunConfig matching this planner's mode, probed Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or typed McError (ModeMismatch, ScreenChanged, OutOfBounds, AllocationFailed).
     * Errors: ModeMismatch if config.value.mode disagrees; ScreenChanged if replay rescale leaves screen.
     * Side effects: none outside the returned Plan's state.
     * Invariants: identical inputs including PRNG seed yield identical plans.
     * Ownership/lifetime: returned Plan is caller-owned and holds no OS resource. */
    public fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError>
}

/** O(1) ClickMode-to-ModePlanner resolution via ordinal-indexed array; never a when chain. */
public object ModePlanners {
    private val dispatchTable: Array<ModePlanner> = arrayOf(
        FreeRunPlanner,
        MultipointPlanner,
        SynchronousPlanner,
        LongClickPlanner,
        ReplayPlanner,
        SlidingClickPlanner,
        PerimeterClickPlanner,
        RegionClickPlanner,
        StepsPlanner,
    )

    /** Returns the ModePlanner registered for the given ClickMode in O(1) time.
     * Inputs: ClickMode. Returns: ModePlanner. Errors: none. Side effects: none.
     * Invariants: total over ClickMode.entries; table index matches mode.ordinal.
     * Ownership/lifetime: returns shared stateless singleton planner. */
    public fun forMode(mode: ClickMode): ModePlanner = dispatchTable[mode.ordinal]

    /** Resolves the planner for config.value.mode in O(1) and builds its Plan.
     * Inputs: validated RunConfig, probed Capabilities, target Screen, RandomSource.
     * Returns: Result.Ok(Plan) or typed McError. Errors: propagated from selected ModePlanner.
     * Side effects: none. Invariants: O(1) dispatch without branching over ClickMode.
     * Ownership/lifetime: returned Plan is caller-owned. */
    public fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = plan(config, capabilities, screen, random, stepResolver = null)

    /** Resolves the planner for config.value.mode in O(1) and builds its Plan with optional Smart Steps resolver. */
    public fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
        stepResolver: StepTargetResolver?,
    ): Result<Plan, McError> =
        if (config.value.mode == ClickMode.Steps) {
            StepsPlanner.plan(config, capabilities, screen, random, stepResolver)
        } else {
            dispatchTable[config.value.mode.ordinal].plan(config, capabilities, screen, random)
        }

    internal fun registeredCount(): Int = dispatchTable.size
}
