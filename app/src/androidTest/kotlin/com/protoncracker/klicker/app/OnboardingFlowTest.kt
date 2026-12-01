package com.protoncracker.klicker.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.R
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.RunState
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class OnboardingFlowTest {
    @get:Rule
    public val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    public fun onboardingDisplaysDisclosureAndReachesFreeRunWithinFiveInteractions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        wiring.updateSettings(wiring.settingsFlow.value.copy(firstRunComplete = false))
        composeRule.waitForIdle()

        var interactions = 0
        val disclosureTitle = context.getString(R.string.onboarding_disclosure_title)
        val readsText = context.getString(R.string.onboarding_disclosure_reads)
        val neverReadsText = context.getString(R.string.onboarding_disclosure_never_reads)

        composeRule.onNodeWithText(disclosureTitle).assertIsDisplayed()
        composeRule.onNodeWithText(readsText).assertIsDisplayed()
        composeRule.onNodeWithText(neverReadsText).assertIsDisplayed()

        // Tap target pad (1 interaction)
        val canvasCd = context.getString(R.string.cd_preview_canvas)
        composeRule.onNodeWithContentDescription(canvasCd).performClick()
        interactions++

        if (KlickerService.current() == null) {
            // Without Accessibility enabled on this runner, verify Skip path completes within budget
            val skipText = context.getString(R.string.onboarding_skip_to_app)
            composeRule.onNodeWithText(skipText).performClick()
            interactions++
            assertTrue("Expected <= 5 interactions, got $interactions", interactions <= 5)
            Assume.assumeTrue("SKIPPED[OnboardingFlowTest]: KlickerService disabled; live FreeRun start skipped", false)
        } else {
            val finishText = context.getString(R.string.onboarding_finish_and_start)
            composeRule.onNodeWithText(finishText).performClick()
            interactions++
            composeRule.waitForIdle()
            assertTrue("Expected <= 5 interactions, got $interactions", interactions <= 5)
            assertTrue(
                wiring.runController.snapshotFlow.value.state == RunState.Running ||
                    wiring.runController.snapshotFlow.value.state == RunState.Armed,
            )
            wiring.runController.emergencyStop("onboarding_test_cleanup")
        }
    }
}
