package com.kodraliu.localrock.ui.vacuum

import com.kodraliu.localrock.shared.vacuum.IN_CLEANING_SEGMENT_ZONE
import com.kodraliu.localrock.shared.vacuum.MopRoute
import com.kodraliu.localrock.shared.vacuum.RoomCleanMode
import com.kodraliu.localrock.shared.vacuum.VacuumFanPower
import com.kodraliu.localrock.shared.vacuum.VacuumStateCodes
import com.kodraliu.localrock.shared.vacuum.WaterBoxMode
import com.kodraliu.localrock.shared.vacuum.map.ParsedMapRoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PerRoomCustomizeTest {

    private val kitchen = ParsedMapRoom(id = 16, name = "Kitchen")
    private val living = ParsedMapRoom(id = 17, name = "Living Room")
    private val hallway = ParsedMapRoom(id = 18, name = "Hallway")
    private val bedroom = ParsedMapRoom(id = 19, name = "Bedroom")
    private val allRooms = listOf(kitchen, living, hallway, bedroom)

    @Test
    fun resolve_target_shows_all_rooms_when_nothing_selected_or_running() {
        val target = resolvePerRoomJobTarget(allRooms, emptyList(), emptyList())
        assertEquals(PerRoomScope.ALL_ROOMS, target.scope)
        assertEquals(allRooms, target.visibleRooms)
        assertEquals(0, target.hiddenCount)
    }

    @Test
    fun resolve_target_hides_unselected_rooms_and_preserves_selection_order() {
        val target = resolvePerRoomJobTarget(allRooms, listOf(18, 16, 18, 999), emptyList())
        assertEquals(PerRoomScope.SELECTED_ROOMS, target.scope)
        assertEquals(listOf(hallway, kitchen), target.visibleRooms)
        assertEquals(2, target.hiddenCount)
    }

    @Test
    fun resolve_target_uses_active_job_rooms_when_no_manual_selection_exists() {
        val target = resolvePerRoomJobTarget(allRooms, emptyList(), listOf(17, 19))
        assertEquals(PerRoomScope.ACTIVE_JOB_ROOMS, target.scope)
        assertEquals(listOf(living, bedroom), target.visibleRooms)
        assertEquals(2, target.hiddenCount)
    }

    @Test
    fun resolve_target_prefers_manual_selection_over_active_job_and_falls_back_if_stale() {
        val selectedTarget = resolvePerRoomJobTarget(allRooms, listOf(16), listOf(17, 19))
        assertEquals(PerRoomScope.SELECTED_ROOMS, selectedTarget.scope)
        assertEquals(listOf(kitchen), selectedTarget.visibleRooms)
        assertEquals(3, selectedTarget.hiddenCount)

        val staleSelectionFallback = resolvePerRoomJobTarget(allRooms, listOf(999), listOf(17, 19))
        assertEquals(PerRoomScope.ACTIVE_JOB_ROOMS, staleSelectionFallback.scope)
        assertEquals(listOf(living, bedroom), staleSelectionFallback.visibleRooms)
        assertEquals(2, staleSelectionFallback.hiddenCount)
    }

    @Test
    fun active_job_room_ids_respects_job_state_and_mid_job_breaks() {
        assertEquals(
            emptyList(),
            activeJobRoomIdsFor(
                jobActive = false,
                state = VacuumStateCodes.SEGMENT_CLEANING,
                inCleaning = 3,
                mapActiveRoomIds = listOf(16, 17),
                sessionRoomIds = listOf(18),
            ),
        )
        assertEquals(
            listOf(16, 17),
            activeJobRoomIdsFor(
                jobActive = true,
                state = VacuumStateCodes.SEGMENT_CLEANING,
                inCleaning = 3,
                mapActiveRoomIds = listOf(16, 17),
                sessionRoomIds = listOf(18),
            ),
        )
        assertEquals(
            listOf(18),
            activeJobRoomIdsFor(
                jobActive = true,
                state = VacuumStateCodes.WASHING_MOP,
                inCleaning = 3,
                mapActiveRoomIds = emptyList(),
                sessionRoomIds = listOf(18),
            ),
        )
        assertEquals(
            listOf(18),
            activeJobRoomIdsFor(
                jobActive = true,
                state = VacuumStateCodes.PAUSED,
                inCleaning = IN_CLEANING_SEGMENT_ZONE,
                mapActiveRoomIds = null,
                sessionRoomIds = listOf(18),
            ),
        )
        assertEquals(
            emptyList(),
            activeJobRoomIdsFor(
                jobActive = true,
                state = VacuumStateCodes.CLEANING,
                inCleaning = 1,
                mapActiveRoomIds = emptyList(),
                sessionRoomIds = listOf(18),
            ),
        )
    }

    @Test
    fun prune_selected_room_ids_drops_missing_rooms_only_when_map_has_rooms() {
        assertEquals(listOf(16, 99), pruneSelectedRoomIds(listOf(16, 99), emptyList()))
        assertEquals(listOf(16, 18), pruneSelectedRoomIds(listOf(16, 99, 18), allRooms))
    }

    @Test
    fun merged_room_clean_modes_preserves_hidden_rooms_and_ignores_stale_hidden_edits() {
        val stored = listOf(
            RoomCleanMode(16, VacuumFanPower.TURBO, WaterBoxMode.HIGH, MopRoute.FAST),
            RoomCleanMode(17, VacuumFanPower.OFF, WaterBoxMode.MEDIUM, MopRoute.DEEP_PLUS, repeat = 2),
        )
        val editedKitchen = RoomCleanMode(16, VacuumFanPower.MAX, WaterBoxMode.SLIDE_MEDIUM, MopRoute.STANDARD)
        val staleLivingEdit = RoomCleanMode(17, VacuumFanPower.QUIET, WaterBoxMode.OFF, MopRoute.STANDARD)

        val merged = mergedRoomCleanModesForSave(
            allRooms = allRooms,
            stored = stored,
            visibleRoomIds = setOf(16),
            edits = mapOf(16 to editedKitchen, 17 to staleLivingEdit),
            supportsWaterSlide = true,
        )

        assertEquals(4, merged.size)
        assertEquals(editedKitchen, merged[0])
        assertEquals(stored[1], merged[1])
        assertEquals(RoomCleanMode(18, VacuumFanPower.BALANCED, WaterBoxMode.SLIDE_MEDIUM, MopRoute.STANDARD), merged[2])
        assertEquals(RoomCleanMode(19, VacuumFanPower.BALANCED, WaterBoxMode.SLIDE_MEDIUM, MopRoute.STANDARD), merged[3])

        val mergedClassic = mergedRoomCleanModesForSave(
            allRooms = listOf(kitchen, hallway),
            stored = listOf(stored[0]),
            visibleRoomIds = setOf(16),
            edits = emptyMap(),
            supportsWaterSlide = false,
        )
        assertEquals(RoomCleanMode(18, VacuumFanPower.BALANCED, WaterBoxMode.LOW, MopRoute.STANDARD), mergedClassic[1])
    }

    @Test
    fun has_unsaved_room_modes_checks_only_visible_rooms() {
        val stored = listOf(
            RoomCleanMode(16, VacuumFanPower.BALANCED, WaterBoxMode.LOW, MopRoute.STANDARD),
            RoomCleanMode(17, VacuumFanPower.TURBO, WaterBoxMode.HIGH, MopRoute.FAST),
        )
        // Rooms 18 and 19 are unstored, but only 16 & 17 are visible.
        assertFalse(hasUnsavedRoomModes(listOf(kitchen, living), stored, emptyMap()))

        // Modifying visible room 16 marks unsaved; reverting back to stored clears it.
        assertTrue(
            hasUnsavedRoomModes(
                listOf(kitchen, living),
                stored,
                mapOf(16 to stored[0].copy(fanPower = VacuumFanPower.MAX)),
            ),
        )
        assertFalse(
            hasUnsavedRoomModes(
                listOf(kitchen, living),
                stored,
                mapOf(16 to stored[0]),
            ),
        )

        // Visible room missing from stored counts as unsaved.
        assertTrue(hasUnsavedRoomModes(listOf(kitchen, hallway), stored, emptyMap()))
        assertFalse(hasUnsavedRoomModes(emptyList(), stored, emptyMap()))
    }

    @Test
    fun room_clean_tabs_and_transitions_match_roborock_rules() {
        val base = RoomCleanMode(16, VacuumFanPower.MAX_PLUS, WaterBoxMode.OFF, MopRoute.STANDARD)
        assertEquals(RoomCleanTab.VACUUM, roomCleanTabFor(base))

        val toVacAndMop = applyRoomCleanTab(base, RoomCleanTab.VAC_AND_MOP, supportsWaterSlide = true, supportsCleanEfficiency = false)
        assertEquals(RoomCleanTab.VAC_AND_MOP, roomCleanTabFor(toVacAndMop))
        assertEquals(VacuumFanPower.MAX, toVacAndMop.fanPower)
        assertEquals(WaterBoxMode.SLIDE_MEDIUM, toVacAndMop.waterBoxMode)
        assertEquals(0, toVacAndMop.seqType)

        val toMop = applyRoomCleanTab(
            toVacAndMop.copy(mopMode = MopRoute.DEEP_PLUS),
            RoomCleanTab.MOP,
            supportsWaterSlide = true,
            supportsCleanEfficiency = false,
        )
        assertEquals(RoomCleanTab.MOP, roomCleanTabFor(toMop))
        assertEquals(VacuumFanPower.OFF, toMop.fanPower)
        assertEquals(MopRoute.DEEP_PLUS, toMop.mopMode)

        val backToVac = applyRoomCleanTab(toMop, RoomCleanTab.VACUUM, supportsWaterSlide = false, supportsCleanEfficiency = true)
        assertEquals(RoomCleanTab.VACUUM, roomCleanTabFor(backToVac))
        assertEquals(VacuumFanPower.BALANCED, backToVac.fanPower)
        assertEquals(WaterBoxMode.OFF, backToVac.waterBoxMode)
        assertEquals(MopRoute.STANDARD, backToVac.mopMode)

        val classicVacThenMop = applyRoomCleanTab(
            RoomCleanMode(16, VacuumFanPower.OFF, WaterBoxMode.HIGH, MopRoute.DEEP),
            RoomCleanTab.VAC_THEN_MOP,
            supportsWaterSlide = false,
            supportsCleanEfficiency = false,
        )
        assertEquals(RoomCleanTab.VAC_THEN_MOP, roomCleanTabFor(classicVacThenMop))
        assertEquals(VacuumFanPower.BALANCED, classicVacThenMop.fanPower)
        assertEquals(WaterBoxMode.HIGH, classicVacThenMop.waterBoxMode)
        assertEquals(1, classicVacThenMop.seqType)
        assertEquals(MopRoute.STANDARD, classicVacThenMop.mopMode)

        val keptDeep = applyRoomCleanTab(
            RoomCleanMode(16, VacuumFanPower.OFF, WaterBoxMode.HIGH, MopRoute.DEEP),
            RoomCleanTab.VAC_THEN_MOP,
            supportsWaterSlide = false,
            supportsCleanEfficiency = true,
        )
        assertEquals(MopRoute.DEEP, keptDeep.mopMode)

        assertEquals(
            listOf(RoomCleanTab.VAC_AND_MOP, RoomCleanTab.MOP, RoomCleanTab.VACUUM),
            roomCleanTabs(supportsVacuumThenMop = false, currentTab = RoomCleanTab.VAC_AND_MOP),
        )
        assertEquals(
            listOf(RoomCleanTab.VAC_AND_MOP, RoomCleanTab.MOP, RoomCleanTab.VACUUM, RoomCleanTab.VAC_THEN_MOP),
            roomCleanTabs(supportsVacuumThenMop = false, currentTab = RoomCleanTab.VAC_THEN_MOP),
        )
    }

    @Test
    fun room_route_options_hide_deep_unless_allowed_or_already_set() {
        val guardedVacAndMop = RoomCleanMode(16, VacuumFanPower.BALANCED, WaterBoxMode.LOW, MopRoute.STANDARD)
        assertEquals(
            listOf(MopRoute.STANDARD to "Standard", MopRoute.FAST to "Fast"),
            roomRouteOptions(guardedVacAndMop, supportsCleanEfficiency = false),
        )

        val alreadyDeep = guardedVacAndMop.copy(mopMode = MopRoute.DEEP)
        assertEquals(
            listOf(MopRoute.STANDARD to "Standard", MopRoute.DEEP to "Deep", MopRoute.FAST to "Fast"),
            roomRouteOptions(alreadyDeep, supportsCleanEfficiency = false),
        )

        val mopOnly = RoomCleanMode(16, VacuumFanPower.OFF, WaterBoxMode.LOW, MopRoute.STANDARD)
        assertEquals(4, roomRouteOptions(mopOnly, supportsCleanEfficiency = false).size)
        assertEquals(4, roomRouteOptions(guardedVacAndMop, supportsCleanEfficiency = true).size)
    }

    @Test
    fun room_mode_summary_supports_water_slide_and_routes() {
        assertEquals(
            "Vacuum Standard, mop Lvl 15",
            roomModeSummary(
                RoomCleanMode(16, VacuumFanPower.BALANCED, WaterBoxMode.SLIDE_MEDIUM, MopRoute.STANDARD),
                supportsWaterSlide = true,
            ),
        )
        assertEquals(
            "Mop Lvl 15 · Deep+ · 2×",
            roomModeSummary(
                RoomCleanMode(16, VacuumFanPower.OFF, WaterBoxMode.SLIDE_MEDIUM, MopRoute.DEEP_PLUS, repeat = 2),
                supportsWaterSlide = true,
            ),
        )
        assertEquals(
            "Vacuum MAX, mop Low · Fast",
            roomModeSummary(
                RoomCleanMode(16, VacuumFanPower.MAX, WaterBoxMode.LOW, MopRoute.FAST),
            ),
        )
    }

    @Test
    fun stored_three_passes_and_vac_then_mop_remain_selectable_after_switching_away() {
        assertEquals(listOf(1, 2), roomPassOptions(currentRepeat = 1, baselineRepeat = 2))
        assertEquals(listOf(1, 2, 3), roomPassOptions(currentRepeat = 1, baselineRepeat = 3))
        assertEquals(listOf(1, 2, 3), roomPassOptions(currentRepeat = 3, baselineRepeat = 1))

        assertEquals(
            listOf(RoomCleanTab.VAC_AND_MOP, RoomCleanTab.MOP, RoomCleanTab.VACUUM, RoomCleanTab.VAC_THEN_MOP),
            roomCleanTabs(
                supportsVacuumThenMop = false,
                currentTab = RoomCleanTab.VAC_AND_MOP,
                baselineTab = RoomCleanTab.VAC_THEN_MOP,
            ),
        )
    }

    @Test
    fun equivalent_water_slide_codes_clear_unsaved_state_against_legacy_stored_codes() {
        val storedLegacy = listOf(
            RoomCleanMode(16, VacuumFanPower.BALANCED, WaterBoxMode.LOW, MopRoute.STANDARD),
        )
        val slideEquivalent = storedLegacy[0].copy(waterBoxMode = WaterBoxMode.fromSlideLevel(5))
        val slideDifferent = storedLegacy[0].copy(waterBoxMode = WaterBoxMode.fromSlideLevel(6))

        assertTrue(roomCleanModesEquivalent(slideEquivalent, storedLegacy[0]))
        assertFalse(roomCleanModesEquivalent(slideDifferent, storedLegacy[0]))
        assertFalse(hasUnsavedRoomModes(listOf(kitchen), storedLegacy, mapOf(16 to slideEquivalent)))
        assertTrue(hasUnsavedRoomModes(listOf(kitchen), storedLegacy, mapOf(16 to slideDifferent)))
    }
}
