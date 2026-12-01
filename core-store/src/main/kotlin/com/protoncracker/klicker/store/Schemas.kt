package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.StepItem
import com.protoncracker.klicker.model.TargetSpec
import com.protoncracker.klicker.model.UiTargetSignature
import java.math.BigDecimal
import java.util.Collections
import java.util.LinkedHashMap
import java.util.LinkedHashSet

/** User preferences and boot-restoration flags persisted in settings.klck. */
public data class StoreSettings(
    public val localeOverride: String? = null,
    public val preferredBackend: BackendPreference = BackendPreference.Automatic,
    public val humanizerDefaults: HumanizerConfig = HumanizerConfig(),
    public val overlayX: Int = 0,
    public val overlayY: Int = 0,
    public val firstRunComplete: Boolean = false,
    public val restoreOverlayAtBoot: Boolean = false,
    public val rearmProfileAtBoot: Boolean = false,
    public val lastBoundProfileId: String? = null,
)

/** Unlocked and active decorative cosmetic selections persisted in cosmetics.klck. */
public data class CosmeticsState(
    public val unlockedIds: Set<String> = emptySet(),
    public val grantSources: Map<String, String> = emptyMap(),
    public val selectedSkinId: String? = null,
    public val selectedPaletteId: String? = null,
    public val selectedIconPackId: String? = null,
    public val selectedHudStyleId: String? = null,
)

/** Portable SAF export/import bundle payload carrying profiles and macros. */
public data class ExportBundle(
    public val formatVersion: Int = 1,
    public val exportedAtEpochMillis: Long,
    public val profiles: List<Profile>,
    public val macros: List<Macro>,
)

/** Total bidirectional JSON schema boundary. No exceptions or unvalidated entities cross out. */
public object Schemas {
    private val identityPattern = Regex("[A-Za-z0-9_-]{1,64}")
    private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

    private val clickModesByName: Map<String, ClickMode> =
        ClickMode.entries.associateBy { it.name }
    private val backendsByName: Map<String, BackendPreference> =
        BackendPreference.entries.associateBy { it.name }
    private val distributionsByName: Map<String, HumanizerDistribution> =
        HumanizerDistribution.entries.associateBy { it.name }

    /** Serializes a pixel point to an immutable JsonValue object.
     * Pure O(1); returns AllocationFailed on OOM, caller owns output. */
    public fun pointToJson(point: Point, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodePoint(point) }

    /** Decodes and validates a pixel point from JsonValue.
     * Pure O(1); returns BadJson on shape/type mismatch or AllocationFailed on OOM. */
    public fun pointFromJson(value: JsonValue, fileName: String = "<memory>"): Result<Point, McError> =
        guardedDecode(fileName) { decodePoint(value, fileName) }

    /** Serializes screen dimensions to an immutable JsonValue object.
     * Pure O(1); returns AllocationFailed on OOM, caller owns output. */
    public fun screenToJson(screen: Screen, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeScreen(screen) }

    /** Decodes and validates positive screen dimensions via Screen.create.
     * Pure O(1); returns BadJson or AllocationFailed, caller owns immutable Screen. */
    public fun screenFromJson(value: JsonValue, fileName: String = "<memory>"): Result<Screen, McError> =
        guardedDecode(fileName) { decodeScreen(value, fileName) }

    /** Serializes a normalized region to an immutable JsonValue object.
     * Pure O(1); returns AllocationFailed on OOM, caller owns output. */
    public fun regionToJson(region: Region, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeRegion(region) }

    /** Decodes and validates a region via Screen.create and Region.create.
     * Pure O(1); rejects inverted/zero-area/negative bounds with BadJson. */
    public fun regionFromJson(value: JsonValue, fileName: String = "<memory>"): Result<Region, McError> =
        guardedDecode(fileName) { decodeRegion(value, fileName) }

    /** Serializes a path's point sequence to an immutable JsonValue object.
     * Pure O(N), N<=4096; returns AllocationFailed on OOM, caller owns output. */
    public fun pathToJson(path: Path, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodePath(path) }

    /** Decodes and validates a path via Screen.create and Path.create.
     * Pure O(N), N<=4096; rejects <2 or >4096 points or negative/overflow coordinates with BadJson. */
    public fun pathFromJson(value: JsonValue, fileName: String = "<memory>"): Result<Path, McError> =
        guardedDecode(fileName) { decodePath(value, fileName) }

    /** Serializes a HumanizerConfig after checking validity.
     * Pure O(1); returns Serialize on invalid config or AllocationFailed on OOM. */
    public fun humanizerToJson(config: HumanizerConfig, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeHumanizer(config, fileName) }

    /** Decodes and validates a HumanizerConfig via HumanizerConfig.validate.
     * Pure O(1); returns BadJson on invalid fields/enums/bounds or AllocationFailed. */
    public fun humanizerFromJson(value: JsonValue, fileName: String = "<memory>"): Result<HumanizerConfig, McError> =
        guardedDecode(fileName) { decodeHumanizer(value, fileName) }

    /** Serializes a TargetSpec after checking validity.
     * Pure O(N), N<=255; returns Serialize on invalid package or AllocationFailed. */
    public fun targetSpecToJson(spec: TargetSpec, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeTargetSpec(spec, fileName) }

    /** Decodes and validates a TargetSpec via TargetSpec.validate.
     * Pure O(N), N<=255; returns BadJson on unknown kind or invalid package name. */
    public fun targetSpecFromJson(value: JsonValue, fileName: String = "<memory>"): Result<TargetSpec, McError> =
        guardedDecode(fileName) { decodeTargetSpec(value, fileName) }

    /** Serializes a RecordedContact to an immutable JsonValue object.
     * Pure O(1); returns AllocationFailed on OOM. */
    public fun recordedContactToJson(contact: RecordedContact, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeRecordedContact(contact) }

    /** Decodes a RecordedContact from JsonValue.
     * Pure O(1); returns BadJson on missing/wrong fields or AllocationFailed. */
    public fun recordedContactFromJson(value: JsonValue, fileName: String = "<memory>"): Result<RecordedContact, McError> =
        guardedDecode(fileName) { decodeRecordedContact(value, fileName) }

    /** Serializes a RunConfig to an immutable JsonValue object.
     * Pure O(N) bounded by points/path/macro size; returns Serialize or AllocationFailed. */
    public fun runConfigToJson(config: RunConfig, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeRunConfig(config, fileName) }

    /** Decodes a RunConfig via RunConfig.create.
     * Pure bounded O(N); returns BadJson on shape/enum/model error or AllocationFailed. */
    public fun runConfigFromJson(value: JsonValue, fileName: String = "<memory>"): Result<RunConfig, McError> =
        guardedDecode(fileName) { decodeRunConfig(value, fileName) }

    /** Serializes a Profile to an immutable JsonValue object.
     * Pure bounded O(N); returns Serialize on invalid inner fields or AllocationFailed. */
    public fun profileToJson(profile: Profile, fileName: String = "<memory>"): Result<JsonValue, McError> =
        guardedEncode(fileName) { encodeProfile(profile, fileName) }

    /** Decodes and validates a Profile via Profile.create.
     * Pure bounded O(N); returns BadJson on shape/validation error or AllocationFailed. */
    public fun profileFromJson(value: JsonValue, fileName: String = "<memory>"): Result<Profile, McError> =
        guardedDecode(fileName) { decodeProfile(value, fileName) }

    /** Serializes a list of profiles into the profiles.klck root wrapper.
     * Pure bounded O(N); returns Serialize or AllocationFailed, caller owns output. */
    public fun profilesToJson(
        profiles: List<Profile>,
        fileName: String = StoreKind.Profiles.fileName,
    ): Result<JsonValue, McError> = guardedEncode(fileName) {
        val items = ArrayList<JsonValue>(profiles.size)
        for (profile in profiles) items.add(encodeProfile(profile, fileName))
        obj("profiles" to JsonValue.ArrayValue(Collections.unmodifiableList(items)))
    }

    /** Decodes and validates a list of profiles from the profiles.klck root wrapper.
     * Pure bounded O(N); returns BadJson on invalid wrapper/items or AllocationFailed. */
    public fun profilesFromJson(
        value: JsonValue,
        fileName: String = StoreKind.Profiles.fileName,
    ): Result<List<Profile>, McError> = guardedDecode(fileName) {
        val root = requireObject(value, 1, fileName)
        val array = requireArray(root, "profiles", fileName)
        val result = ArrayList<Profile>(array.values.size)
        for (item in array.values) result.add(decodeProfile(item, fileName))
        Collections.unmodifiableList(result)
    }

    /** Serializes a Macro to an immutable JsonValue object.
     * Pure O(N), N<=10,000; returns AllocationFailed on OOM, caller owns output. */
    public fun macroToJson(
        macro: Macro,
        fileName: String = StoreKind.Macros.fileName,
    ): Result<JsonValue, McError> = guardedEncode(fileName) { encodeMacro(macro) }

    /** Decodes and validates a Macro via Macro.create.
     * Pure O(N), N<=10,000; returns BadJson on invalid ID/contacts/version/bounds or AllocationFailed. */
    public fun macroFromJson(
        value: JsonValue,
        fileName: String = StoreKind.Macros.fileName,
    ): Result<Macro, McError> = guardedDecode(fileName) { decodeMacro(value, fileName) }

    /** Serializes StoreSettings after validating bounded strings and humanizer defaults.
     * Pure O(1); returns Serialize on invalid fields or AllocationFailed. */
    public fun settingsToJson(
        settings: StoreSettings,
        fileName: String = StoreKind.Settings.fileName,
    ): Result<JsonValue, McError> = guardedEncode(fileName) {
        if (settings.localeOverride != null && !validText(settings.localeOverride, 32)) {
            throw SchemaFailure(ErrStore.Serialize(fileName))
        }
        if (settings.lastBoundProfileId != null && !identityPattern.matches(settings.lastBoundProfileId)) {
            throw SchemaFailure(ErrStore.Serialize(fileName))
        }
        obj(
            "localeOverride" to nullableString(settings.localeOverride),
            "preferredBackend" to JsonValue.StringValue(settings.preferredBackend.name),
            "humanizerDefaults" to encodeHumanizer(settings.humanizerDefaults, fileName),
            "overlayX" to intJson(settings.overlayX),
            "overlayY" to intJson(settings.overlayY),
            "firstRunComplete" to JsonValue.BooleanValue(settings.firstRunComplete),
            "restoreOverlayAtBoot" to JsonValue.BooleanValue(settings.restoreOverlayAtBoot),
            "rearmProfileAtBoot" to JsonValue.BooleanValue(settings.rearmProfileAtBoot),
            "lastBoundProfileId" to nullableString(settings.lastBoundProfileId),
        )
    }

    /** Decodes and validates StoreSettings from JsonValue.
     * Pure O(1); returns BadJson on missing/extra/invalid fields or AllocationFailed. */
    public fun settingsFromJson(
        value: JsonValue,
        fileName: String = StoreKind.Settings.fileName,
    ): Result<StoreSettings, McError> = guardedDecode(fileName) {
        val root = requireObject(value, 9, fileName)
        val locale = requireNullableString(root, "localeOverride", fileName)
        if (locale != null && !validText(locale, 32)) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val backendName = requireString(root, "preferredBackend", fileName)
        val backend = backendsByName[backendName] ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val humanizer = decodeHumanizer(requireField(root, "humanizerDefaults", fileName), fileName)
        val overlayX = requireInt(root, "overlayX", fileName)
        val overlayY = requireInt(root, "overlayY", fileName)
        val firstRun = requireBoolean(root, "firstRunComplete", fileName)
        val restoreOverlay = requireBoolean(root, "restoreOverlayAtBoot", fileName)
        val rearmProfile = requireBoolean(root, "rearmProfileAtBoot", fileName)
        val lastProfileId = requireNullableString(root, "lastBoundProfileId", fileName)
        if (lastProfileId != null && !identityPattern.matches(lastProfileId)) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        StoreSettings(
            localeOverride = locale,
            preferredBackend = backend,
            humanizerDefaults = humanizer,
            overlayX = overlayX,
            overlayY = overlayY,
            firstRunComplete = firstRun,
            restoreOverlayAtBoot = restoreOverlay,
            rearmProfileAtBoot = rearmProfile,
            lastBoundProfileId = lastProfileId,
        )
    }

    /** Serializes CosmeticsState with deterministic ordering.
     * Pure O(K log K) for unlocked IDs; returns Serialize on invalid strings or AllocationFailed. */
    public fun cosmeticsToJson(
        state: CosmeticsState,
        fileName: String = StoreKind.Cosmetics.fileName,
    ): Result<JsonValue, McError> = guardedEncode(fileName) {
        val sortedIds = state.unlockedIds.sorted()
        val idJson = ArrayList<JsonValue>(sortedIds.size)
        for (id in sortedIds) {
            if (!validText(id, 64)) throw SchemaFailure(ErrStore.Serialize(fileName))
            idJson.add(JsonValue.StringValue(id))
        }
        val sources = LinkedHashMap<String, JsonValue>(state.grantSources.size)
        for ((key, source) in state.grantSources) {
            if (!validText(key, 64) || !validText(source, 120)) {
                throw SchemaFailure(ErrStore.Serialize(fileName))
            }
            sources[key] = JsonValue.StringValue(source)
        }
        for (selected in arrayOf(
            state.selectedSkinId,
            state.selectedPaletteId,
            state.selectedIconPackId,
            state.selectedHudStyleId,
        )) {
            if (selected != null && !validText(selected, 64)) {
                throw SchemaFailure(ErrStore.Serialize(fileName))
            }
        }
        obj(
            "unlockedIds" to JsonValue.ArrayValue(Collections.unmodifiableList(idJson)),
            "grantSources" to JsonValue.ObjectValue(Collections.unmodifiableMap(sources)),
            "selectedSkinId" to nullableString(state.selectedSkinId),
            "selectedPaletteId" to nullableString(state.selectedPaletteId),
            "selectedIconPackId" to nullableString(state.selectedIconPackId),
            "selectedHudStyleId" to nullableString(state.selectedHudStyleId),
        )
    }

    /** Decodes and validates CosmeticsState with immutable snapshot collections.
     * Pure bounded O(N); returns BadJson on invalid fields/bounds or AllocationFailed. */
    public fun cosmeticsFromJson(
        value: JsonValue,
        fileName: String = StoreKind.Cosmetics.fileName,
    ): Result<CosmeticsState, McError> = guardedDecode(fileName) {
        val root = requireObject(value, 6, fileName)
        val unlockedArray = requireArray(root, "unlockedIds", fileName)
        val unlocked = LinkedHashSet<String>(unlockedArray.values.size)
        for (item in unlockedArray.values) {
            val id = requireStringValue(item, fileName)
            if (!validText(id, 64)) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            unlocked.add(id)
        }
        val sourcesObj = requireObject(requireField(root, "grantSources", fileName), -1, fileName)
        val sources = LinkedHashMap<String, String>(sourcesObj.values.size)
        for ((key, rawSource) in sourcesObj.values) {
            val source = requireStringValue(rawSource, fileName)
            if (!validText(key, 64) || !validText(source, 120)) {
                throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            }
            sources[key] = source
        }
        val skin = requireNullableText(root, "selectedSkinId", 64, fileName)
        val palette = requireNullableText(root, "selectedPaletteId", 64, fileName)
        val iconPack = requireNullableText(root, "selectedIconPackId", 64, fileName)
        val hudStyle = requireNullableText(root, "selectedHudStyleId", 64, fileName)
        CosmeticsState(
            unlockedIds = Collections.unmodifiableSet(unlocked),
            grantSources = Collections.unmodifiableMap(sources),
            selectedSkinId = skin,
            selectedPaletteId = palette,
            selectedIconPackId = iconPack,
            selectedHudStyleId = hudStyle,
        )
    }

    /** Serializes an ExportBundle payload to an immutable JsonValue tree.
     * Pure bounded O(N); returns Serialize on invalid version/timestamp or AllocationFailed. */
    public fun bundleToJson(
        bundle: ExportBundle,
        fileName: String = "bundle.klck",
    ): Result<JsonValue, McError> = guardedEncode(fileName) {
        if (bundle.formatVersion != 1 || bundle.exportedAtEpochMillis < 0L) {
            throw SchemaFailure(ErrStore.Serialize(fileName))
        }
        val profileValues = ArrayList<JsonValue>(bundle.profiles.size)
        for (profile in bundle.profiles) profileValues.add(encodeProfile(profile, fileName))
        val macroValues = ArrayList<JsonValue>(bundle.macros.size)
        for (macro in bundle.macros) macroValues.add(encodeMacro(macro))
        obj(
            "formatVersion" to intJson(bundle.formatVersion),
            "exportedAtEpochMillis" to longJson(bundle.exportedAtEpochMillis),
            "profiles" to JsonValue.ArrayValue(Collections.unmodifiableList(profileValues)),
            "macros" to JsonValue.ArrayValue(Collections.unmodifiableList(macroValues)),
        )
    }

    /** Decodes and validates an ExportBundle payload using strict model factories.
     * Pure bounded O(N); returns BadJson on invalid envelope/items or AllocationFailed. */
    public fun bundleFromJson(
        value: JsonValue,
        fileName: String = "bundle.klck",
    ): Result<ExportBundle, McError> = guardedDecode(fileName) {
        val root = requireObject(value, 4, fileName)
        val formatVersion = requireInt(root, "formatVersion", fileName)
        if (formatVersion != 1) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val exportedAt = requireLong(root, "exportedAtEpochMillis", fileName)
        if (exportedAt < 0L) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val profilesArray = requireArray(root, "profiles", fileName)
        val profiles = ArrayList<Profile>(profilesArray.values.size)
        for (item in profilesArray.values) profiles.add(decodeProfile(item, fileName))
        val macrosArray = requireArray(root, "macros", fileName)
        val macros = ArrayList<Macro>(macrosArray.values.size)
        for (item in macrosArray.values) macros.add(decodeMacro(item, fileName))
        ExportBundle(
            formatVersion = formatVersion,
            exportedAtEpochMillis = exportedAt,
            profiles = Collections.unmodifiableList(profiles),
            macros = Collections.unmodifiableList(macros),
        )
    }

    private fun encodePoint(point: Point): JsonValue =
        obj("x" to intJson(point.x), "y" to intJson(point.y))

    private fun decodePoint(value: JsonValue, fileName: String): Point {
        val obj = requireObject(value, 2, fileName)
        return Point(requireInt(obj, "x", fileName), requireInt(obj, "y", fileName))
    }

    private fun encodeScreen(screen: Screen): JsonValue =
        obj("width" to intJson(screen.width), "height" to intJson(screen.height))

    private fun decodeScreen(value: JsonValue, fileName: String): Screen {
        val obj = requireObject(value, 2, fileName)
        val width = requireLong(obj, "width", fileName)
        val height = requireLong(obj, "height", fileName)
        return unwrapModelDecode(Screen.create(width, height), fileName)
    }

    private fun encodeRegion(region: Region): JsonValue = obj(
        "left" to intJson(region.left),
        "top" to intJson(region.top),
        "right" to intJson(region.right),
        "bottom" to intJson(region.bottom),
    )

    private fun decodeRegion(value: JsonValue, fileName: String): Region {
        val obj = requireObject(value, 4, fileName)
        val left = requireInt(obj, "left", fileName)
        val top = requireInt(obj, "top", fileName)
        val right = requireInt(obj, "right", fileName)
        val bottom = requireInt(obj, "bottom", fileName)
        if (left < 0 || top < 0 || left >= right || top >= bottom) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val screen = unwrapModelDecode(Screen.create(right.toLong() + 1L, bottom.toLong() + 1L), fileName)
        return unwrapModelDecode(Region.create(Point(left, top), Point(right, bottom), screen), fileName)
    }

    private fun encodePath(path: Path): JsonValue {
        val points = ArrayList<JsonValue>(path.points.size)
        for (point in path.points) points.add(encodePoint(point))
        return obj("points" to JsonValue.ArrayValue(Collections.unmodifiableList(points)))
    }

    private fun decodePath(value: JsonValue, fileName: String): Path {
        val obj = requireObject(value, 1, fileName)
        val array = requireArray(obj, "points", fileName)
        if (array.values.size > Path.MAX_POINTS) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val points = ArrayList<Point>(array.values.size)
        var maxX = 0L
        var maxY = 0L
        for (item in array.values) {
            val pt = decodePoint(item, fileName)
            if (pt.x < 0 || pt.y < 0) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            if (pt.x.toLong() > maxX) maxX = pt.x.toLong()
            if (pt.y.toLong() > maxY) maxY = pt.y.toLong()
            points.add(pt)
        }
        val screen = unwrapModelDecode(Screen.create(maxX + 1L, maxY + 1L), fileName)
        return unwrapModelDecode(Path.create(points, screen), fileName)
    }

    private fun encodeHumanizer(config: HumanizerConfig, fileName: String): JsonValue {
        unwrapModelEncode(config.validate(), fileName)
        return obj(
            "enabled" to JsonValue.BooleanValue(config.enabled),
            "radiusPx" to intJson(config.radiusPx),
            "intervalDeviationFraction" to doubleJson(config.intervalDeviationFraction, fileName),
            "distribution" to JsonValue.StringValue(config.distribution.name),
        )
    }

    private fun decodeHumanizer(value: JsonValue, fileName: String): HumanizerConfig {
        val obj = requireObject(value, 4, fileName)
        val enabled = requireBoolean(obj, "enabled", fileName)
        val radiusPx = requireInt(obj, "radiusPx", fileName)
        val deviation = requireDouble(obj, "intervalDeviationFraction", fileName)
        val distName = requireString(obj, "distribution", fileName)
        val distribution = distributionsByName[distName]
            ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val config = HumanizerConfig(
            enabled = enabled,
            radiusPx = radiusPx,
            intervalDeviationFraction = deviation,
            distribution = distribution,
        )
        unwrapModelDecode(config.validate(), fileName)
        return config
    }

    private fun encodeTargetSpec(spec: TargetSpec, fileName: String): JsonValue {
        unwrapModelEncode(spec.validate(), fileName)
        val fg = spec as TargetSpec.ForegroundPackage
        return obj(
            "kind" to JsonValue.StringValue("ForegroundPackage"),
            "packageName" to JsonValue.StringValue(fg.packageName),
        )
    }

    private fun decodeTargetSpec(value: JsonValue, fileName: String): TargetSpec {
        val obj = requireObject(value, 2, fileName)
        val kind = requireString(obj, "kind", fileName)
        if (kind != "ForegroundPackage") throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val packageName = requireString(obj, "packageName", fileName)
        val spec = TargetSpec.ForegroundPackage(packageName)
        unwrapModelDecode(spec.validate(), fileName)
        return spec
    }

    private fun encodeRecordedContact(contact: RecordedContact): JsonValue = obj(
        "offsetNanos" to longJson(contact.offsetNanos),
        "point" to encodePoint(contact.point),
        "durationNanos" to longJson(contact.durationNanos),
    )

    private fun decodeRecordedContact(value: JsonValue, fileName: String): RecordedContact {
        val obj = requireObject(value, 3, fileName)
        return RecordedContact(
            offsetNanos = requireLong(obj, "offsetNanos", fileName),
            point = decodePoint(requireField(obj, "point", fileName), fileName),
            durationNanos = requireLong(obj, "durationNanos", fileName),
        )
    }

    private fun encodeMacro(macro: Macro): JsonValue {
        val contacts = ArrayList<JsonValue>(macro.contacts.size)
        for (contact in macro.contacts) contacts.add(encodeRecordedContact(contact))
        return obj(
            "id" to JsonValue.StringValue(macro.id),
            "name" to JsonValue.StringValue(macro.name),
            "captureScreen" to encodeScreen(macro.captureScreen),
            "contacts" to JsonValue.ArrayValue(Collections.unmodifiableList(contacts)),
            "formatVersion" to intJson(macro.formatVersion),
        )
    }

    private fun decodeMacro(value: JsonValue, fileName: String): Macro {
        val obj = requireObject(value, 5, fileName)
        val id = requireString(obj, "id", fileName)
        val name = requireString(obj, "name", fileName)
        val screen = decodeScreen(requireField(obj, "captureScreen", fileName), fileName)
        val contactsArray = requireArray(obj, "contacts", fileName)
        if (contactsArray.values.size > Macro.MAX_CONTACTS) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val contacts = ArrayList<RecordedContact>(contactsArray.values.size)
        for (item in contactsArray.values) contacts.add(decodeRecordedContact(item, fileName))
        val formatVersion = requireInt(obj, "formatVersion", fileName)
        return unwrapModelDecode(
            Macro.create(
                id = id,
                name = name,
                captureWidth = screen.width.toLong(),
                captureHeight = screen.height.toLong(),
                contacts = contacts,
                formatVersion = formatVersion,
            ),
            fileName,
        )
    }

    private val runConfigAllowedKeys: Set<String> = setOf(
        "mode", "points", "region", "path", "macro", "periodNanos", "contactDurationNanos",
        "humanizer", "backendPreference", "pointPeriodsNanos", "pointPhasesNanos",
        "perimeterStepPx", "repeatCount", "steps", "smartStepsEnabled",
    )

    private fun encodeUiTargetSignature(sig: UiTargetSignature): JsonValue = obj(
        "packageName" to JsonValue.StringValue(sig.packageName),
        "viewIdResourceName" to JsonValue.StringValue(sig.viewIdResourceName),
        "className" to JsonValue.StringValue(sig.className),
        "boundsLeft" to intJson(sig.boundsLeft),
        "boundsTop" to intJson(sig.boundsTop),
        "boundsRight" to intJson(sig.boundsRight),
        "boundsBottom" to intJson(sig.boundsBottom),
    )

    private fun decodeUiTargetSignature(value: JsonValue, fileName: String): UiTargetSignature {
        val obj = requireObject(value, 7, fileName)
        return UiTargetSignature(
            packageName = requireString(obj, "packageName", fileName),
            viewIdResourceName = requireString(obj, "viewIdResourceName", fileName),
            className = requireString(obj, "className", fileName),
            boundsLeft = requireInt(obj, "boundsLeft", fileName),
            boundsTop = requireInt(obj, "boundsTop", fileName),
            boundsRight = requireInt(obj, "boundsRight", fileName),
            boundsBottom = requireInt(obj, "boundsBottom", fileName),
        )
    }

    private fun encodeStepItem(step: StepItem): JsonValue = obj(
        "x" to intJson(step.x),
        "y" to intJson(step.y),
        "waitBeforeNanos" to longJson(step.waitBeforeNanos),
        "holdDurationNanos" to longJson(step.holdDurationNanos),
        "smartTarget" to (step.smartTarget?.let { encodeUiTargetSignature(it) } ?: JsonValue.NullValue),
    )

    private fun decodeStepItem(value: JsonValue, fileName: String): StepItem {
        val obj = requireObject(value, 5, fileName)
        val smartTarget = when (val raw = requireField(obj, "smartTarget", fileName)) {
            JsonValue.NullValue -> null
            else -> decodeUiTargetSignature(raw, fileName)
        }
        return StepItem(
            x = requireInt(obj, "x", fileName),
            y = requireInt(obj, "y", fileName),
            waitBeforeNanos = requireLong(obj, "waitBeforeNanos", fileName),
            holdDurationNanos = requireLong(obj, "holdDurationNanos", fileName),
            smartTarget = smartTarget,
        )
    }

    private fun encodeRunConfig(config: RunConfig, fileName: String): JsonValue {
        val points = ArrayList<JsonValue>(config.points.size)
        for (pt in config.points) points.add(encodePoint(pt))
        val periods = ArrayList<JsonValue>(config.pointPeriodsNanos.size)
        for (p in config.pointPeriodsNanos) periods.add(longJson(p))
        val phases = ArrayList<JsonValue>(config.pointPhasesNanos.size)
        for (p in config.pointPhasesNanos) phases.add(longJson(p))
        val steps = ArrayList<JsonValue>(config.steps.size)
        for (s in config.steps) steps.add(encodeStepItem(s))
        return obj(
            "mode" to JsonValue.StringValue(config.mode.name),
            "points" to JsonValue.ArrayValue(Collections.unmodifiableList(points)),
            "region" to (config.region?.let { encodeRegion(it) } ?: JsonValue.NullValue),
            "path" to (config.path?.let { encodePath(it) } ?: JsonValue.NullValue),
            "macro" to (config.macro?.let { encodeMacro(it) } ?: JsonValue.NullValue),
            "periodNanos" to longJson(config.periodNanos),
            "contactDurationNanos" to longJson(config.contactDurationNanos),
            "humanizer" to encodeHumanizer(config.humanizer, fileName),
            "backendPreference" to JsonValue.StringValue(config.backendPreference.name),
            "pointPeriodsNanos" to JsonValue.ArrayValue(Collections.unmodifiableList(periods)),
            "pointPhasesNanos" to JsonValue.ArrayValue(Collections.unmodifiableList(phases)),
            "perimeterStepPx" to longJson(config.perimeterStepPx),
            "repeatCount" to intJson(config.repeatCount),
            "steps" to JsonValue.ArrayValue(Collections.unmodifiableList(steps)),
            "smartStepsEnabled" to JsonValue.BooleanValue(config.smartStepsEnabled),
        )
    }

    private fun decodeRunConfig(value: JsonValue, fileName: String): RunConfig {
        val obj = requireObject(value, -1, fileName)
        for (key in obj.values.keys) {
            if (!runConfigAllowedKeys.contains(key)) {
                throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            }
        }
        val modeName = requireString(obj, "mode", fileName)
        val mode = clickModesByName[modeName] ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

        val pointsArray = requireArray(obj, "points", fileName)
        if (pointsArray.values.size > Path.MAX_POINTS) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val points = ArrayList<Point>(pointsArray.values.size)
        for (item in pointsArray.values) points.add(decodePoint(item, fileName))

        val region = when (val raw = requireField(obj, "region", fileName)) {
            JsonValue.NullValue -> null
            else -> decodeRegion(raw, fileName)
        }
        val path = when (val raw = requireField(obj, "path", fileName)) {
            JsonValue.NullValue -> null
            else -> decodePath(raw, fileName)
        }
        val macro = when (val raw = requireField(obj, "macro", fileName)) {
            JsonValue.NullValue -> null
            else -> decodeMacro(raw, fileName)
        }
        val periodNanos = requireLong(obj, "periodNanos", fileName)
        val contactDurationNanos = requireLong(obj, "contactDurationNanos", fileName)
        val humanizer = decodeHumanizer(requireField(obj, "humanizer", fileName), fileName)
        val backendName = requireString(obj, "backendPreference", fileName)
        val backend = backendsByName[backendName] ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

        val periodsArray = requireArray(obj, "pointPeriodsNanos", fileName)
        if (periodsArray.values.size > Path.MAX_POINTS) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val periods = ArrayList<Long>(periodsArray.values.size)
        for (item in periodsArray.values) periods.add(requireLongValue(item, fileName))

        val phasesArray = requireArray(obj, "pointPhasesNanos", fileName)
        if (phasesArray.values.size > Path.MAX_POINTS) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        val phases = ArrayList<Long>(phasesArray.values.size)
        for (item in phasesArray.values) phases.add(requireLongValue(item, fileName))

        val perimeterStepPx = requireLong(obj, "perimeterStepPx", fileName)

        val repeatCount = if (obj.values.containsKey("repeatCount")) {
            requireInt(obj, "repeatCount", fileName)
        } else {
            0
        }
        val steps = if (obj.values.containsKey("steps")) {
            val stepsArray = requireArray(obj, "steps", fileName)
            if (stepsArray.values.size > Path.MAX_POINTS) {
                throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            }
            val list = ArrayList<StepItem>(stepsArray.values.size)
            for (item in stepsArray.values) list.add(decodeStepItem(item, fileName))
            list
        } else {
            emptyList()
        }
        val smartStepsEnabled = if (obj.values.containsKey("smartStepsEnabled")) {
            requireBoolean(obj, "smartStepsEnabled", fileName)
        } else {
            false
        }

        return unwrapModelDecode(
            RunConfig.create(
                mode = mode,
                points = points,
                region = region,
                path = path,
                macro = macro,
                periodNanos = periodNanos,
                contactDurationNanos = contactDurationNanos,
                humanizer = humanizer,
                backendPreference = backend,
                pointPeriodsNanos = periods,
                pointPhasesNanos = phases,
                perimeterStepPx = perimeterStepPx,
                repeatCount = repeatCount,
                steps = steps,
                smartStepsEnabled = smartStepsEnabled,
            ),
            fileName,
        )
    }

    private fun encodeProfile(profile: Profile, fileName: String): JsonValue = obj(
        "id" to JsonValue.StringValue(profile.id),
        "name" to JsonValue.StringValue(profile.name),
        "config" to encodeRunConfig(profile.config, fileName),
        "targetSpec" to (profile.targetSpec?.let { encodeTargetSpec(it, fileName) } ?: JsonValue.NullValue),
    )

    private fun decodeProfile(value: JsonValue, fileName: String): Profile {
        val obj = requireObject(value, 4, fileName)
        val id = requireString(obj, "id", fileName)
        val name = requireString(obj, "name", fileName)
        val config = decodeRunConfig(requireField(obj, "config", fileName), fileName)
        val targetSpec = when (val raw = requireField(obj, "targetSpec", fileName)) {
            JsonValue.NullValue -> null
            else -> decodeTargetSpec(raw, fileName)
        }
        return unwrapModelDecode(Profile.create(id, name, config, targetSpec), fileName)
    }

    private fun obj(vararg entries: Pair<String, JsonValue>): JsonValue.ObjectValue {
        val map = LinkedHashMap<String, JsonValue>(entries.size)
        for ((k, v) in entries) map[k] = v
        return JsonValue.ObjectValue(Collections.unmodifiableMap(map))
    }

    private fun intJson(value: Int): JsonValue.NumberValue = longJson(value.toLong())

    private fun longJson(value: Long): JsonValue.NumberValue =
        if (value == 0L) JsonValue.NumberValue("0")
        else JsonValue.NumberValue(BigDecimal.valueOf(value).stripTrailingZeros().toString())

    private fun doubleJson(value: Double, fileName: String): JsonValue.NumberValue {
        if (!value.isFinite()) throw SchemaFailure(ErrStore.Serialize(fileName))
        if (value == 0.0) return JsonValue.NumberValue("0")
        val canonical = BigDecimal.valueOf(value).stripTrailingZeros().toString()
        return JsonValue.NumberValue(if (canonical == "-0") "0" else canonical)
    }

    private fun nullableString(value: String?): JsonValue =
        if (value == null) JsonValue.NullValue else JsonValue.StringValue(value)

    private fun validText(value: String, maxLength: Int): Boolean =
        value.length in 1..maxLength && value.isNotBlank() && value.none { it.isISOControl() }

    private fun requireObject(value: JsonValue, expectedSize: Int, fileName: String): JsonValue.ObjectValue {
        val obj = value as? JsonValue.ObjectValue ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        if (expectedSize >= 0 && obj.values.size != expectedSize) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        return obj
    }

    private fun requireField(obj: JsonValue.ObjectValue, key: String, fileName: String): JsonValue =
        obj.values[key] ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

    private fun requireArray(obj: JsonValue.ObjectValue, key: String, fileName: String): JsonValue.ArrayValue =
        requireField(obj, key, fileName) as? JsonValue.ArrayValue
            ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

    private fun requireStringValue(value: JsonValue, fileName: String): String =
        (value as? JsonValue.StringValue)?.value ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

    private fun requireString(obj: JsonValue.ObjectValue, key: String, fileName: String): String =
        requireStringValue(requireField(obj, key, fileName), fileName)

    private fun requireNullableString(obj: JsonValue.ObjectValue, key: String, fileName: String): String? =
        when (val raw = requireField(obj, key, fileName)) {
            JsonValue.NullValue -> null
            is JsonValue.StringValue -> raw.value
            else -> throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }

    private fun requireNullableText(obj: JsonValue.ObjectValue, key: String, maxLength: Int, fileName: String): String? {
        val str = requireNullableString(obj, key, fileName) ?: return null
        if (!validText(str, maxLength)) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        return str
    }

    private fun requireBoolean(obj: JsonValue.ObjectValue, key: String, fileName: String): Boolean =
        (requireField(obj, key, fileName) as? JsonValue.BooleanValue)?.value
            ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))

    private fun requireLongValue(value: JsonValue, fileName: String): Long {
        val num = value as? JsonValue.NumberValue ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        return try {
            BigDecimal(num.canonical).longValueExact()
        } catch (_: RuntimeException) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
    }

    private fun requireLong(obj: JsonValue.ObjectValue, key: String, fileName: String): Long =
        requireLongValue(requireField(obj, key, fileName), fileName)

    private fun requireInt(obj: JsonValue.ObjectValue, key: String, fileName: String): Int {
        val longVal = requireLong(obj, key, fileName)
        if (longVal !in Int.MIN_VALUE..Int.MAX_VALUE) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        return longVal.toInt()
    }

    private fun requireDouble(obj: JsonValue.ObjectValue, key: String, fileName: String): Double {
        val num = requireField(obj, key, fileName) as? JsonValue.NumberValue
            ?: throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        val parsed = try {
            BigDecimal(num.canonical).toDouble()
        } catch (_: RuntimeException) {
            throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        }
        if (!parsed.isFinite()) throw SchemaFailure(ErrStore.BadJson(fileName, 0))
        return parsed
    }

    private fun <T> unwrapModelDecode(result: Result<T, McError>, fileName: String): T =
        when (result) {
            is Result.Ok -> result.value
            is Result.Err -> {
                if (result.error === McError.AllocationFailed) throw SchemaFailure(McError.AllocationFailed)
                throw SchemaFailure(ErrStore.BadJson(fileName, 0))
            }
        }

    private fun <T> unwrapModelEncode(result: Result<T, McError>, fileName: String): T =
        when (result) {
            is Result.Ok -> result.value
            is Result.Err -> {
                if (result.error === McError.AllocationFailed) throw SchemaFailure(McError.AllocationFailed)
                throw SchemaFailure(ErrStore.Serialize(fileName))
            }
        }

    private inline fun <T> guardedDecode(fileName: String, block: () -> T): Result<T, McError> =
        try {
            try {
                Result.Ok(block())
            } catch (failure: SchemaFailure) {
                Result.Err(failure.error)
            } catch (_: RuntimeException) {
                Result.Err(ErrStore.BadJson(fileName, 0))
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }

    private inline fun <T> guardedEncode(fileName: String, block: () -> T): Result<T, McError> =
        try {
            try {
                Result.Ok(block())
            } catch (failure: SchemaFailure) {
                Result.Err(failure.error)
            } catch (_: RuntimeException) {
                Result.Err(ErrStore.Serialize(fileName))
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }

    private class SchemaFailure(val error: McError) : RuntimeException(null, null, false, false)
}
