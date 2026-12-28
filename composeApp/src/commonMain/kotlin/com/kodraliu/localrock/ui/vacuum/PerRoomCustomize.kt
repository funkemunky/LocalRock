package com.kodraliu.localrock.ui.vacuum

import com.kodraliu.localrock.shared.vacuum.IN_CLEANING_SEGMENT_ZONE
import com.kodraliu.localrock.shared.vacuum.MopRoute
import com.kodraliu.localrock.shared.vacuum.RoomCleanMode
import com.kodraliu.localrock.shared.vacuum.VacuumFanPower
import com.kodraliu.localrock.shared.vacuum.VacuumStateCodes
import com.kodraliu.localrock.shared.vacuum.WaterBoxMode
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapRoom
import com.kodraliu.localrock.shared.vacuum.roomCleanModesFor

internal enum class PerRoomScope {
    SELECTED_ROOMS,
    ACTIVE_JOB_ROOMS,
    ALL_ROOMS,
}

internal data class PerRoomJobTarget(
    val scope: PerRoomScope,
    val visibleRooms: List<ParsedMapRoom>,
    val hiddenCount: Int,
)

/**
 * Resolves which rooms are part of the current job for the Customize / Per room menu.
 * Selected rooms on the map take precedence, followed by rooms in an active room-cleaning job,
 * falling back to all rooms on the map.
 */
internal fun resolvePerRoomJobTarget(
    allRooms: List<ParsedMapRoom>,
    selectedRoomIds: List<Int>,
    activeJobRoomIds: List<Int>,
): PerRoomJobTarget {
    val byId = allRooms.associateBy { it.id }
    val selected = selectedRoomIds.distinct().mapNotNull { byId[it] }
    if (selected.isNotEmpty()) {
        return PerRoomJobTarget(
            scope = PerRoomScope.SELECTED_ROOMS,
            visibleRooms = selected,
            hiddenCount = (allRooms.size - selected.size).coerceAtLeast(0),
        )
    }
    val active = activeJobRoomIds.distinct().mapNotNull { byId[it] }
    if (active.isNotEmpty()) {
        return PerRoomJobTarget(
            scope = PerRoomScope.ACTIVE_JOB_ROOMS,
            visibleRooms = active,
            hiddenCount = (allRooms.size - active.size).coerceAtLeast(0),
        )
    }
    return PerRoomJobTarget(
        scope = PerRoomScope.ALL_ROOMS,
        visibleRooms = allRooms,
        hiddenCount = 0,
    )
}

/**
 * Returns the room IDs for the currently running room-cleaning job, or empty if no room job is active.
 */
internal fun activeJobRoomIdsFor(
    jobActive: Boolean,
    state: Int?,
    inCleaning: Int?,
    mapActiveRoomIds: List<Int>?,
    sessionRoomIds: List<Int>,
): List<Int> {
    if (!jobActive) return emptyList()
    return mapActiveRoomIds?.takeIf { it.isNotEmpty() }
        ?: sessionRoomIds.takeIf {
            state == VacuumStateCodes.SEGMENT_CLEANING ||
                inCleaning == 3 ||
                inCleaning == IN_CLEANING_SEGMENT_ZONE
        }.orEmpty()
}

/** Drops selected room IDs that no longer exist on the loaded map, while preserving selection if map rooms are empty. */
internal fun pruneSelectedRoomIds(
    selectedRoomIds: List<Int>,
    allRooms: List<ParsedMapRoom>,
): List<Int> {
    if (allRooms.isEmpty()) return selectedRoomIds
    val valid = allRooms.mapTo(mutableSetOf()) { it.id }
    return selectedRoomIds.filter { it in valid }
}

internal enum class RoomCleanTab(val label: String) {
    VAC_AND_MOP("Vac & Mop"),
    MOP("Mop"),
    VACUUM("Vacuum"),
    VAC_THEN_MOP("Vac → Mop"),
}

internal fun roomCleanTabFor(mode: RoomCleanMode): RoomCleanTab = when {
    mode.waterBoxMode == WaterBoxMode.OFF -> RoomCleanTab.VACUUM
    mode.fanPower == VacuumFanPower.OFF -> RoomCleanTab.MOP
    mode.seqType == 1 -> RoomCleanTab.VAC_THEN_MOP
    else -> RoomCleanTab.VAC_AND_MOP
}

internal fun roomCleanTabs(
    supportsVacuumThenMop: Boolean,
    currentTab: RoomCleanTab,
    baselineTab: RoomCleanTab = currentTab,
): List<RoomCleanTab> = buildList {
    add(RoomCleanTab.VAC_AND_MOP)
    add(RoomCleanTab.MOP)
    add(RoomCleanTab.VACUUM)
    if (supportsVacuumThenMop || currentTab == RoomCleanTab.VAC_THEN_MOP || baselineTab == RoomCleanTab.VAC_THEN_MOP) {
        add(RoomCleanTab.VAC_THEN_MOP)
    }
}

internal fun defaultActiveWaterBoxMode(supportsWaterSlide: Boolean): Int =
    if (supportsWaterSlide) WaterBoxMode.SLIDE_MEDIUM else WaterBoxMode.LOW

private val DEEP_MOP_ROUTES = setOf(MopRoute.DEEP, MopRoute.DEEP_PLUS)

private val ALL_ROOM_ROUTE_OPTIONS = listOf(
    MopRoute.STANDARD to "Standard",
    MopRoute.DEEP to "Deep",
    MopRoute.DEEP_PLUS to "Deep+",
    MopRoute.FAST to "Fast",
)

/**
 * Resets Deep/Deep+ to Standard when water is off or when CleanEfficiency is unsupported and vacuuming/vac-then-mop.
 */
internal fun sanitizeRoomRoute(
    mopMode: Int,
    fanPower: Int,
    waterBoxMode: Int,
    seqType: Int,
    supportsCleanEfficiency: Boolean,
): Int {
    val deepBlocked = waterBoxMode == WaterBoxMode.OFF ||
        (!supportsCleanEfficiency && (fanPower != VacuumFanPower.OFF || seqType == 1))
    return if (deepBlocked && mopMode in DEEP_MOP_ROUTES) MopRoute.STANDARD else mopMode
}

/**
 * Updates a room's cleaning mode when switching to [tab], preserving active suction/water where valid.
 */
internal fun applyRoomCleanTab(
    current: RoomCleanMode,
    tab: RoomCleanTab,
    supportsWaterSlide: Boolean,
    supportsCleanEfficiency: Boolean,
): RoomCleanMode {
    val activeWater = current.waterBoxMode.takeUnless { it == WaterBoxMode.OFF }
        ?: defaultActiveWaterBoxMode(supportsWaterSlide)
    val (fan, water, seq) = when (tab) {
        RoomCleanTab.VAC_AND_MOP -> Triple(fanPowerForManualMode(0, current.fanPower), activeWater, 0)
        RoomCleanTab.MOP -> Triple(VacuumFanPower.OFF, activeWater, 0)
        RoomCleanTab.VACUUM -> Triple(fanPowerForManualMode(2, current.fanPower), WaterBoxMode.OFF, 0)
        RoomCleanTab.VAC_THEN_MOP -> Triple(fanPowerForManualMode(3, current.fanPower), activeWater, 1)
    }
    val route = sanitizeRoomRoute(current.mopMode, fan, water, seq, supportsCleanEfficiency)
    return current.copy(fanPower = fan, waterBoxMode = water, seqType = seq, mopMode = route)
}

internal val ROOM_ACTIVE_WATER_OPTIONS = listOf(
    WaterBoxMode.LOW to "Low",
    WaterBoxMode.MEDIUM to "Med",
    WaterBoxMode.HIGH to "High",
)

internal fun roomRouteOptions(
    mode: RoomCleanMode,
    supportsCleanEfficiency: Boolean,
): List<Pair<Int, String>> {
    val allowDeep = supportsCleanEfficiency || (mode.fanPower == VacuumFanPower.OFF && mode.seqType == 0)
    return if (allowDeep) {
        ALL_ROOM_ROUTE_OPTIONS
    } else {
        ALL_ROOM_ROUTE_OPTIONS.filter { it.first !in DEEP_MOP_ROUTES || it.first == mode.mopMode }
    }
}

internal fun roomPassOptions(currentRepeat: Int, baselineRepeat: Int = currentRepeat): List<Int> =
    if (currentRepeat >= 3 || baselineRepeat >= 3) listOf(1, 2, 3) else listOf(1, 2)

/**
 * True when [a] and [b] represent the same room cleaning mode, treating discrete water codes
 * (201/202/203) and their equivalent water-slide codes (225/235/245) as equal.
 */
internal fun roomCleanModesEquivalent(a: RoomCleanMode, b: RoomCleanMode): Boolean {
    val waterA = WaterBoxMode.normalize(a.waterBoxMode) ?: a.waterBoxMode
    val waterB = WaterBoxMode.normalize(b.waterBoxMode) ?: b.waterBoxMode
    return a.segment == b.segment &&
        a.fanPower == b.fanPower &&
        waterA == waterB &&
        a.mopMode == b.mopMode &&
        a.repeat == b.repeat &&
        a.seqType == b.seqType
}

/**
 * Merges edits for visible rooms into the full map's room list so hidden rooms retain their stored
 * robot settings instead of being wiped when `set_customize_clean_mode` is sent.
 */
internal fun mergedRoomCleanModesForSave(
    allRooms: List<ParsedMapRoom>,
    stored: List<RoomCleanMode>,
    visibleRoomIds: Set<Int>,
    edits: Map<Int, RoomCleanMode>,
    supportsWaterSlide: Boolean,
): List<RoomCleanMode> {
    val baseline = roomCleanModesFor(
        segments = allRooms.map { it.id },
        stored = stored,
        defaultWaterBoxMode = defaultActiveWaterBoxMode(supportsWaterSlide),
    )
    return baseline.map { base ->
        if (base.segment in visibleRoomIds) edits[base.segment] ?: base else base
    }
}

/**
 * True when any visible room lacks stored robot settings or has local edits differing from what is stored.
 */
internal fun hasUnsavedRoomModes(
    visibleRooms: List<ParsedMapRoom>,
    stored: List<RoomCleanMode>,
    edits: Map<Int, RoomCleanMode>,
): Boolean {
    if (visibleRooms.isEmpty()) return false
    val storedBySegment = stored.associateBy { it.segment }
    return visibleRooms.any { room ->
        val existing = storedBySegment[room.id] ?: return@any true
        edits[room.id]?.let { !roomCleanModesEquivalent(it, existing) } == true
    }
}
