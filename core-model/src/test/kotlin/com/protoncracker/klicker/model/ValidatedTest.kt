package com.protoncracker.klicker.model

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class ValidatedTest {
    @Test public fun theValidationProofHasNoPublicConstructorOrCopy() {
        assertTrue(Validated::class.java.declaredConstructors.all { !Modifier.isPublic(it.modifiers) || it.isSynthetic })
        assertFalse(Validated::class.java.methods.any { it.name == "copy" })
    }

    @Test public fun owningValidationIssuesProofOnlyForValidPoints() {
        val screen = Screen.create(10, 10).requireValue()
        assertEquals(Point(2, 3), Point(2, 3).validate(screen).requireValue().value)
        assertTrue(Point(10, 3).validate(screen).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun clickModesExactlyMatchTheCommission() {
        assertEquals(listOf("FreeRun", "Multipoint", "Synchronous", "LongClick", "Replay", "SlidingClick", "PerimeterClick", "RegionClick", "Steps"), ClickMode.entries.map { it.name })
    }
}
