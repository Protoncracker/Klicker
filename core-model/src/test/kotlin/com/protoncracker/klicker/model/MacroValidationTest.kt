package com.protoncracker.klicker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class MacroValidationTest {
    private val contact = RecordedContact(0, Point(1, 1), 1_000_000)

    @Test public fun captureScreenMustBePositiveAndEveryContactMustFit() {
        assertTrue(Macro.create("one", "One", 0, 10, listOf(contact)).requireError() is ErrConfig.OutOfBounds)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact.copy(point = Point(10, 1)))).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun emptyOversizedNullAndOutOfOrderCapturesAreRefused() {
        assertTrue(Macro.create("one", "One", 10, 10, emptyList()).requireError() is ErrConfig.EmptyPointSet)
        assertTrue(Macro.create("one", "One", 10, 10, java.util.Collections.nCopies(10_001, contact)).requireError() is ErrConfig.TooManyPoints)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact, null)).requireError() is ErrConfig.OutOfBounds)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact.copy(offsetNanos = 2), contact)).requireError() is ErrConfig.OutOfBounds)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact.copy(offsetNanos = -1))).requireError() is ErrConfig.OutOfBounds)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact.copy(durationNanos = 0))).requireError() is ErrConfig.OutOfBounds)
        assertTrue(Macro.create("one", "One", 10, 10, listOf(contact.copy(offsetNanos = Long.MAX_VALUE))).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun captureSnapshotsOwnershipAndAcceptsEqualOffsetsForMultitouch() {
        val source = mutableListOf(contact, contact.copy(point = Point(2, 2)))
        val macro = Macro.create("one", "One", 10, 10, source).requireValue()
        source.clear()
        assertEquals(2, macro.contacts.size)
        assertEquals(10, macro.captureScreen.width)
        assertEquals(1, macro.formatVersion)
    }

    @Test public fun idsAndNamesCannotBecomeFilesystemTraversalOrControlInput() {
        for (id in listOf("", "../one", "a/b", "a\\b", "a".repeat(65))) {
            assertTrue(Macro.create(id, "One", 10, 10, listOf(contact)).requireError() is ErrConfig.OutOfBounds)
        }
        for (name in listOf("", "  ", "a\u0000b", "a".repeat(121))) {
            assertTrue(Macro.create("one", name, 10, 10, listOf(contact)).requireError() is ErrConfig.OutOfBounds)
        }
    }

    @Test public fun profileAndForegroundTargetFactoriesValidateTheirOwnBoundary() {
        val config = RunConfig.create(ClickMode.FreeRun, points = listOf(Point(1, 1))).requireValue()
        val target = TargetSpec.ForegroundPackage("com.example.app").validate().requireValue().value
        val profile = Profile.create("one", "One", config, target).requireValue()
        assertEquals(config, profile.validate(testCapabilities(), testScreen).requireValue().value.config)
        for (name in listOf("", "../bad", "com..bad", "com.bad/name", "com.bad\u0000")) {
            assertTrue(TargetSpec.ForegroundPackage(name).validate().requireError() is ErrConfig.OutOfBounds)
        }
        assertTrue(Profile.create("../one", "One", config).requireError() is ErrConfig.OutOfBounds)
    }
}
