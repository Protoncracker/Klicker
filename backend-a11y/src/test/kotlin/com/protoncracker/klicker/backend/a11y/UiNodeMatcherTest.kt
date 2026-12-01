package com.protoncracker.klicker.backend.a11y

import com.protoncracker.klicker.engine.StepTargetResolver
import com.protoncracker.klicker.model.UiTargetSignature
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class UiNodeMatcherTest {
    @Test
    public fun selectsExactViewIdOverCloserBoundsAndRejectsWrongPackage() {
        val signature = UiTargetSignature(
            packageName = "com.example.app",
            viewIdResourceName = "com.example.app:id/confirm_btn",
            className = "android.widget.Button",
            boundsLeft = 100,
            boundsTop = 200,
            boundsRight = 300,
            boundsBottom = 280,
        )
        val wrongPkg = UiNodeCandidate("com.other.app", "com.example.app:id/confirm_btn", "android.widget.Button", 100, 200, 300, 280)
        val closerOtherId = UiNodeCandidate("com.example.app", "com.example.app:id/cancel_btn", "android.widget.Button", 100, 200, 300, 280)
        val exactIdMoved = UiNodeCandidate("com.example.app", "com.example.app:id/confirm_btn", "android.widget.Button", 400, 500, 600, 580)

        assertEquals(-1, UiNodeMatcher.matchScore(signature, wrongPkg))
        assertNull(UiNodeMatcher.selectBestNode(signature, listOf(wrongPkg)))
        assertEquals(StepTargetResolver.NO_MATCH, UiNodeMatcher.selectBestCenterPacked(signature, listOf(wrongPkg)))

        val best = UiNodeMatcher.selectBestNode(signature, listOf(wrongPkg, closerOtherId, exactIdMoved))
        assertNotNull(best)
        assertEquals(exactIdMoved, best)

        val packed = UiNodeMatcher.selectBestCenterPacked(signature, listOf(closerOtherId, exactIdMoved))
        assertEquals(500, StepTargetResolver.unpackX(packed))
        assertEquals(540, StepTargetResolver.unpackY(packed))
    }

    @Test
    public fun breaksTiesByClosestBoundsCenter() {
        val signature = UiTargetSignature(
            packageName = "com.example.app",
            viewIdResourceName = "",
            className = "android.widget.Button",
            boundsLeft = 100,
            boundsTop = 100,
            boundsRight = 200,
            boundsBottom = 200,
        )
        val far = UiNodeCandidate("com.example.app", "", "android.widget.Button", 500, 500, 600, 600)
        val near = UiNodeCandidate("com.example.app", "", "android.widget.Button", 110, 110, 210, 210)
        val best = UiNodeMatcher.selectBestNode(signature, listOf(far, near))
        assertEquals(near, best)
    }

    @Test
    public fun klickerServiceAndUiNodeMatcherNeverInvokeTextOrDescriptionApis() {
        val mainDir = listOf(
            File("src/main/kotlin"),
            File("backend-a11y/src/main/kotlin"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate backend-a11y/src/main/kotlin")

        val files = listOf("KlickerService.kt", "UiNodeMatcher.kt")
        val forbidden = listOf("getText", "getContentDescription", ".text", ".contentDescription")
        for (name in files) {
            val file = mainDir.walkTopDown().firstOrNull { it.isFile && it.name == name }
                ?: error("Missing $name")
            val content = file.readText()
            for (token in forbidden) {
                assertFalse(
                    "Forbidden content-inspection token '$token' found in $name",
                    content.contains(token),
                )
            }
        }
        assertTrue(true)
    }
}
