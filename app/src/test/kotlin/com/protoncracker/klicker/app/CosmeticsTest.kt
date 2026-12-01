package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.cosmetics.ActiveCosmeticTheme
import com.protoncracker.klicker.app.cosmetics.CosmeticCatalogue
import com.protoncracker.klicker.app.cosmetics.CosmeticCategory
import com.protoncracker.klicker.app.cosmetics.CosmeticItem
import com.protoncracker.klicker.app.cosmetics.Cosmetics
import com.protoncracker.klicker.app.cosmetics.HudFrameStyle
import com.protoncracker.klicker.app.cosmetics.IconPackStyle
import com.protoncracker.klicker.app.cosmetics.OverlaySkinShape
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.store.JvmStoreFileSystem
import com.protoncracker.klicker.store.Store
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification for cosmetic catalogue isolation and free unlocks. */
public class CosmeticsTest {
    private fun createTempStore(): Store {
        val dir = Files.createTempDirectory("klicker-cosmetics-test-")
        return when (val created = Store.create(JvmStoreFileSystem(dir))) {
            is Result.Ok -> created.value
            is Result.Err -> throw AssertionError("Store.create failed: ${created.error}")
        }
    }

    @Test
    public fun catalogueContainsAllFourVisualAxes() {
        val skins = CosmeticCatalogue.itemsForCategory(CosmeticCategory.OverlaySkin)
        val palettes = CosmeticCatalogue.itemsForCategory(CosmeticCategory.AccentPalette)
        val icons = CosmeticCatalogue.itemsForCategory(CosmeticCategory.IconPack)
        val huds = CosmeticCatalogue.itemsForCategory(CosmeticCategory.HudStyle)

        assertEquals(6, skins.size)
        assertEquals(OverlaySkinShape.entries.toSet(), skins.mapNotNull { it.shape }.toSet())

        assertEquals(8, palettes.size)
        val paletteSignatures = palettes.map { it.primaryColorArgb to it.accentColorArgb }.toSet()
        assertEquals(8, paletteSignatures.size)

        assertEquals(4, icons.size)
        assertEquals(IconPackStyle.entries.toSet(), icons.mapNotNull { it.iconPack }.toSet())

        assertEquals(4, huds.size)
        assertEquals(HudFrameStyle.entries.toSet(), huds.mapNotNull { it.hudStyle }.toSet())
    }

    @Test
    public fun cosmeticTypesNeverReferenceFunctionalModelOrBackendTypes() {
        val forbiddenTypes: Set<Class<*>> = setOf(
            RunConfig::class.java,
            Capabilities::class.java,
            ClickMode::class.java,
            BackendId::class.java,
            HumanizerConfig::class.java,
            Point::class.java,
            Region::class.java,
            Path::class.java,
            Macro::class.java,
        )
        val inspectedClasses = listOf(
            CosmeticItem::class.java,
            CosmeticCatalogue::class.java,
            ActiveCosmeticTheme::class.java,
            Cosmetics::class.java,
        )

        for (clazz in inspectedClasses) {
            for (field in clazz.declaredFields) {
                assertNoForbiddenType(clazz.simpleName, "field:${field.name}", field.genericType, forbiddenTypes)
            }
            for (ctor in clazz.declaredConstructors) {
                for (param in ctor.genericParameterTypes) {
                    assertNoForbiddenType(clazz.simpleName, "ctor", param, forbiddenTypes)
                }
            }
            for (method in clazz.declaredMethods) {
                assertNoForbiddenType(clazz.simpleName, "return:${method.name}", method.genericReturnType, forbiddenTypes)
                for (param in method.genericParameterTypes) {
                    assertNoForbiddenType(clazz.simpleName, "param:${method.name}", param, forbiddenTypes)
                }
            }
        }
    }

    @Test
    public fun everyCatalogueItemIsFreeToUnlockAndSelect() {
        val store = createTempStore()
        val cosmetics = Cosmetics(store = store)

        for (item in CosmeticCatalogue.items) {
            assertTrue("Expected ${item.id} unlocked", cosmetics.isUnlocked(item.id))
            var unlockOutcome: Result<Unit, McError>? = null
            cosmetics.unlock(item.id) { unlockOutcome = it }
            assertTrue("Expected Result.Ok for ${item.id}", unlockOutcome is Result.Ok)
            assertTrue("Expected select(${item.id}) to succeed", cosmetics.select(item.id) is Result.Ok)
        }
    }

    @Test
    public fun selectionPersistsAcrossReloadAndUnknownIdsAreRejected() {
        val store = createTempStore()
        val cosmetics = Cosmetics(store = store)

        val targetId = "palette_emerald"
        var unlockRes: Result<Unit, McError>? = null
        cosmetics.unlock(targetId) { unlockRes = it }
        assertTrue(unlockRes is Result.Ok)
        assertTrue(cosmetics.select(targetId) is Result.Ok)
        assertEquals(targetId, cosmetics.activeThemeFlow.value.palette.id)

        val persisted = store.readCosmetics()
        assertTrue(persisted is Result.Ok)
        val savedState = (persisted as Result.Ok).value
        assertTrue(targetId in savedState.unlockedIds)
        assertEquals(targetId, savedState.selectedPaletteId)

        val reloaded = Cosmetics(store = store)
        assertEquals(targetId, reloaded.activeThemeFlow.value.palette.id)
        assertTrue(reloaded.reload() is Result.Ok)
        assertEquals(targetId, reloaded.activeThemeFlow.value.palette.id)

        assertFalse(reloaded.isUnlocked("unknown_cosmetic"))
        assertTrue(reloaded.select("unknown_cosmetic") is Result.Err)
        var unknownUnlock: Result<Unit, McError>? = null
        reloaded.unlock("unknown_cosmetic") { unknownUnlock = it }
        assertTrue(unknownUnlock is Result.Err)
    }

    private fun assertNoForbiddenType(
        ownerName: String,
        memberName: String,
        type: Type,
        forbidden: Set<Class<*>>,
    ) {
        when (type) {
            is Class<*> -> {
                assertFalse(
                    "$ownerName.$memberName must not reference ${type.name}",
                    type in forbidden,
                )
            }
            is ParameterizedType -> {
                assertNoForbiddenType(ownerName, memberName, type.rawType, forbidden)
                for (arg in type.actualTypeArguments) {
                    assertNoForbiddenType(ownerName, memberName, arg, forbidden)
                }
            }
        }
    }
}
