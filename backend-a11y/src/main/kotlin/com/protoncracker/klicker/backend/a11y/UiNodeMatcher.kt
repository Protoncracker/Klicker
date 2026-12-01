package com.protoncracker.klicker.backend.a11y

import com.protoncracker.klicker.engine.StepTargetResolver
import com.protoncracker.klicker.model.UiTargetSignature
import kotlin.math.abs

/** Pure-JVM structural candidate describing an accessibility node without text or content description. */
public data class UiNodeCandidate(
    public val packageName: String,
    public val viewIdResourceName: String,
    public val className: String,
    public val boundsLeft: Int,
    public val boundsTop: Int,
    public val boundsRight: Int,
    public val boundsBottom: Int,
)

/** Structural UI node matcher scoring only package, resource ID, class name, and bounds geometry. */
public object UiNodeMatcher {
    private const val WEIGHT_VIEW_ID: Int = 1_000_000
    private const val WEIGHT_CLASS_NAME: Int = 100_000
    private const val MAX_DISTANCE_PENALTY: Int = 50_000

    /** Computes a structural match score, or -1 if the candidate is incompatible with [signature]. */
    public fun matchScore(
        signature: UiTargetSignature,
        candidatePackageName: String,
        candidateViewId: String,
        candidateClassName: String,
        candidateLeft: Int,
        candidateTop: Int,
        candidateRight: Int,
        candidateBottom: Int,
    ): Int {
        if (signature.packageName.isNotEmpty() && candidatePackageName != signature.packageName) {
            return -1
        }
        var score = MAX_DISTANCE_PENALTY
        if (signature.viewIdResourceName.isNotEmpty() && candidateViewId == signature.viewIdResourceName) {
            score += WEIGHT_VIEW_ID
        }
        if (signature.className.isNotEmpty() && candidateClassName == signature.className) {
            score += WEIGHT_CLASS_NAME
        }
        val sigCx = (signature.boundsLeft.toLong() + signature.boundsRight.toLong()) / 2L
        val sigCy = (signature.boundsTop.toLong() + signature.boundsBottom.toLong()) / 2L
        val candCx = (candidateLeft.toLong() + candidateRight.toLong()) / 2L
        val candCy = (candidateTop.toLong() + candidateBottom.toLong()) / 2L
        val dist = abs(sigCx - candCx) + abs(sigCy - candCy)
        val penalty = minOf(dist, MAX_DISTANCE_PENALTY.toLong()).toInt()
        return score - penalty
    }

    /** Convenience overload scoring a [UiNodeCandidate]. */
    public fun matchScore(signature: UiTargetSignature, candidate: UiNodeCandidate): Int =
        matchScore(
            signature = signature,
            candidatePackageName = candidate.packageName,
            candidateViewId = candidate.viewIdResourceName,
            candidateClassName = candidate.className,
            candidateLeft = candidate.boundsLeft,
            candidateTop = candidate.boundsTop,
            candidateRight = candidate.boundsRight,
            candidateBottom = candidate.boundsBottom,
        )

    /** Selects the highest-scoring [UiNodeCandidate] for [signature], or null if none match. */
    public fun selectBestNode(
        signature: UiTargetSignature,
        candidates: List<UiNodeCandidate>,
    ): UiNodeCandidate? {
        var best: UiNodeCandidate? = null
        var bestScore = -1
        for (i in candidates.indices) {
            val cand = candidates[i]
            val score = matchScore(signature, cand)
            if (score > bestScore) {
                bestScore = score
                best = cand
            }
        }
        return best
    }

    /** Selects the best candidate and returns its packed center `(x, y)`, or [StepTargetResolver.NO_MATCH]. */
    public fun selectBestCenterPacked(
        signature: UiTargetSignature,
        candidates: List<UiNodeCandidate>,
    ): Long {
        val best = selectBestNode(signature, candidates) ?: return StepTargetResolver.NO_MATCH
        val cx = ((best.boundsLeft.toLong() + best.boundsRight.toLong()) / 2L).toInt()
        val cy = ((best.boundsTop.toLong() + best.boundsBottom.toLong()) / 2L).toInt()
        return StepTargetResolver.pack(cx, cy)
    }
}
