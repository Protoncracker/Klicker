package com.protoncracker.klicker.backend.a11y

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
public class NoContentCallbackTest {
    @Test
    public fun serviceDeclaresNoKeyEventOrMultiWindowCallbacks() {
        val forbiddenMethods = setOf(
            "findFocus",
            "getWindows",
            "getWindowsOnAllDisplays",
            "onKeyEvent",
            "onGesture",
        )
        val declaredNames = KlickerService::class.java.declaredMethods.map { it.name }.toSet()
        for (forbidden in forbiddenMethods) {
            assertFalse(
                "KlickerService must not declare or override $forbidden",
                declaredNames.contains(forbidden),
            )
        }
    }

    @Test
    public fun xmlConfigRequestsOnlyGesturesWindowStateAndNodeBoxRetrieval() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val parser = context.resources.getXml(R.xml.accessibility_service_config)
        val forbiddenTokens = listOf(
            "canRequestFilterKeyEvents",
            "flagRetrieveInteractiveWindows",
        )
        var sawRootTag = false
        var canPerformGestures = false
        var canRetrieveWindowContent = false
        var eventTypes = 0
        var feedbackType = 0

        try {
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "accessibility-service") {
                    sawRootTag = true
                    for (index in 0 until parser.attributeCount) {
                        val attrName = parser.getAttributeName(index)
                        val attrValue = parser.getAttributeValue(index) ?: ""
                        for (forbidden in forbiddenTokens) {
                            assertFalse(
                                "Forbidden attribute $forbidden found in accessibility_service_config.xml",
                                attrName.contains(forbidden, ignoreCase = true) ||
                                    attrValue.contains(forbidden, ignoreCase = true),
                            )
                        }
                        when (attrName) {
                            "canPerformGestures" -> canPerformGestures = parser.getAttributeBooleanValue(index, false)
                            "canRetrieveWindowContent" -> canRetrieveWindowContent = parser.getAttributeBooleanValue(index, false)
                            "accessibilityEventTypes" -> eventTypes = parser.getAttributeIntValue(index, 0)
                            "accessibilityFeedbackType" -> feedbackType = parser.getAttributeIntValue(index, 0)
                        }
                    }
                }
                eventType = parser.next()
            }
        } finally {
            parser.close()
        }

        assertTrue("Missing <accessibility-service> root tag", sawRootTag)
        assertTrue("canPerformGestures must be true", canPerformGestures)
        assertTrue("canRetrieveWindowContent must be true", canRetrieveWindowContent)
        assertEquals(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, eventTypes)
        assertEquals(AccessibilityServiceInfo.FEEDBACK_GENERIC, feedbackType)
    }
}
