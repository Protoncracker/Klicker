package com.protoncracker.klicker.backend.a11y

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.protoncracker.klicker.engine.StepTargetResolver
import com.protoncracker.klicker.model.UiTargetSignature
import java.lang.ref.WeakReference

/** Minimal AccessibilityService with gesture-dispatch and window-state change observation only. */
public class KlickerService : AccessibilityService() {
    @Volatile
    private var releaseHandler: (() -> Unit)? = null

    /** Registers or clears a callback invoked when the service unbinds or is destroyed.
     * Thread-safe; passing null clears any prior callback. */
    public fun setReleaseHandler(handler: (() -> Unit)?) {
        releaseHandler = handler
    }

    /** Records this connected instance in the WeakReference handle.
     * Invoked by Android when the system binds and configures the accessibility service. */
    public override fun onServiceConnected() {
        super.onServiceConnected()
        synchronized(instanceLock) {
            instanceRef = WeakReference(this)
        }
        notifyConnectionListener(connected = true)
    }

    /** Forwards only TYPE_WINDOW_STATE_CHANGED package names to ForegroundWatcher.
     * Ignores null or unrelated events without inspecting node hierarchies or window state. */
    public override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        ForegroundWatcher.onWindowStateChanged(event.packageName?.toString())
    }

    /** Handles system accessibility interruption without throwing.
     * Gesture release on shutdown is driven via unbind/destroy and backend release(). */
    public override fun onInterrupt() {
        // No-op: active gestures remain managed by ReleaseLedger and unbind/destroy hooks.
    }

    /** Clears the active service handle and notifies any registered release handler on unbind.
     * Returns the platform super result without leaking exceptions. */
    public override fun onUnbind(intent: Intent?): Boolean {
        clearIfCurrent()
        invokeReleaseHandler()
        return super.onUnbind(intent)
    }

    /** Clears the active service handle, invokes any registered release handler, and drops it.
     * Safe if onUnbind already ran; prevents retaining backend references past destroy. */
    public override fun onDestroy() {
        clearIfCurrent()
        invokeReleaseHandler()
        releaseHandler = null
        super.onDestroy()
    }

    private fun clearIfCurrent() {
        var cleared = false
        synchronized(instanceLock) {
            if (instanceRef?.get() === this) {
                instanceRef = null
                cleared = true
            }
        }
        if (cleared) {
            notifyConnectionListener(connected = false)
        }
    }

    private fun invokeReleaseHandler() {
        val handler = releaseHandler ?: return
        try {
            handler.invoke()
        } catch (_: Throwable) {
            // Never allow release handler failures to propagate across service lifecycle boundaries.
        }
    }

    /** Captures a structural [UiTargetSignature] for the smallest visible node containing `(x, y)`.
     * Never reads text or content descriptions; recycles all inspected nodes. */
    public fun captureNodeSignatureAt(x: Int, y: Int): UiTargetSignature? {
        val root = try {
            rootInActiveWindow
        } catch (_: SecurityException) {
            return null
        } catch (_: RuntimeException) {
            return null
        } ?: return null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        val rect = Rect()
        var bestSignature: UiTargetSignature? = null
        var bestArea = Long.MAX_VALUE
        var visited = 0

        try {
            while (queue.isNotEmpty() && visited < MAX_VISITED_NODES) {
                val node = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser) {
                        node.getBoundsInScreen(rect)
                        if (rect.contains(x, y)) {
                            val area = rect.width().toLong() * rect.height().toLong()
                            if (area in 1L..bestArea) {
                                bestArea = area
                                bestSignature = UiTargetSignature(
                                    packageName = node.packageName?.toString() ?: "",
                                    viewIdResourceName = node.viewIdResourceName ?: "",
                                    className = node.className?.toString() ?: "",
                                    boundsLeft = rect.left,
                                    boundsTop = rect.top,
                                    boundsRight = rect.right,
                                    boundsBottom = rect.bottom,
                                )
                            }
                            enqueueChildren(node, queue, visited)
                        }
                    }
                } catch (_: SecurityException) {
                    // Ignore transient node access errors.
                } catch (_: RuntimeException) {
                    // Ignore recycled or detached node errors.
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                try {
                    @Suppress("DEPRECATION")
                    queue.removeFirst().recycle()
                } catch (_: RuntimeException) {
                    // Ignore already-recycled nodes.
                }
            }
        }
        return bestSignature
    }

    /** Resolves [signature] against the active window's structural node tree and returns packed `(x, y)` or [StepTargetResolver.NO_MATCH]. */
    public fun resolveNodeCenterPacked(signature: UiTargetSignature): Long {
        val root = try {
            rootInActiveWindow
        } catch (_: SecurityException) {
            return StepTargetResolver.NO_MATCH
        } catch (_: RuntimeException) {
            return StepTargetResolver.NO_MATCH
        } ?: return StepTargetResolver.NO_MATCH

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        val rect = Rect()
        var bestScore = -1
        var bestPacked = StepTargetResolver.NO_MATCH
        var visited = 0

        try {
            while (queue.isNotEmpty() && visited < MAX_VISITED_NODES) {
                val node = queue.removeFirst()
                visited++
                try {
                    if (node.isVisibleToUser) {
                        node.getBoundsInScreen(rect)
                        val score = UiNodeMatcher.matchScore(
                            signature = signature,
                            candidatePackageName = node.packageName?.toString() ?: "",
                            candidateViewId = node.viewIdResourceName ?: "",
                            candidateClassName = node.className?.toString() ?: "",
                            candidateLeft = rect.left,
                            candidateTop = rect.top,
                            candidateRight = rect.right,
                            candidateBottom = rect.bottom,
                        )
                        if (score > bestScore && rect.width() > 0 && rect.height() > 0) {
                            bestScore = score
                            val cx = ((rect.left.toLong() + rect.right.toLong()) / 2L).toInt()
                            val cy = ((rect.top.toLong() + rect.bottom.toLong()) / 2L).toInt()
                            bestPacked = StepTargetResolver.pack(cx, cy)
                        }
                    }
                    enqueueChildren(node, queue, visited)
                } catch (_: SecurityException) {
                    // Ignore transient node access errors.
                } catch (_: RuntimeException) {
                    // Ignore recycled or detached node errors.
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                try {
                    @Suppress("DEPRECATION")
                    queue.removeFirst().recycle()
                } catch (_: RuntimeException) {
                    // Ignore already-recycled nodes.
                }
            }
        }
        return bestPacked
    }

    private fun enqueueChildren(
        node: AccessibilityNodeInfo,
        queue: ArrayDeque<AccessibilityNodeInfo>,
        visited: Int,
    ) {
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (visited + queue.size >= MAX_VISITED_NODES) break
            val child = node.getChild(i) ?: continue
            queue.addLast(child)
        }
    }

    public companion object {
        private const val MAX_VISITED_NODES: Int = 512
        private val instanceLock = Any()

        @Volatile
        private var instanceRef: WeakReference<KlickerService>? = null

        @Volatile
        private var connectionListener: ((Boolean) -> Unit)? = null

        /** Registers or clears a process-wide callback invoked when [KlickerService] connects or unbinds.
         * Thread-safe; passing null clears any prior listener. */
        public fun setConnectionListener(listener: ((Boolean) -> Unit)?) {
            connectionListener = listener
        }

        private fun notifyConnectionListener(connected: Boolean) {
            val listener = connectionListener ?: return
            try {
                listener.invoke(connected)
            } catch (_: Throwable) {
                // Never allow listener failures to propagate across service lifecycle boundaries.
            }
        }

        /** Returns the currently connected KlickerService instance, or null if disabled/unbound.
         * Thread-safe; caller must treat the returned reference as ephemeral. */
        public fun current(): KlickerService? = instanceRef?.get()
    }
}
