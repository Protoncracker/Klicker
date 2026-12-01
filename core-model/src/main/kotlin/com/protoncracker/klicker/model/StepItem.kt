package com.protoncracker.klicker.model

/** Structural UI node signature used by Smart Steps without capturing any text or content description. */
public data class UiTargetSignature(
    public val packageName: String,
    public val viewIdResourceName: String,
    public val className: String,
    public val boundsLeft: Int,
    public val boundsTop: Int,
    public val boundsRight: Int,
    public val boundsBottom: Int,
)

/** Single sequential step for ClickMode.Steps with optional structural smart-targeting signature. */
public data class StepItem(
    public val x: Int,
    public val y: Int,
    public val waitBeforeNanos: Long,
    public val holdDurationNanos: Long,
    public val smartTarget: UiTargetSignature? = null,
)
