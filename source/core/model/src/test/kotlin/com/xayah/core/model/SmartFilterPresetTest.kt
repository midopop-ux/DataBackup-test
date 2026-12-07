package com.xayah.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartFilterPresetTest {
    @Test
    fun `OR mode with User and Favorite sys keeps all user apps and Favorite sys system apps`() {
        val preset = SmartFilterPreset(
            enabled = true,
            mode = SmartFilterMode.OR,
            includeUser = true,
            includeSystem = false,
            labels = setOf("Favorite sys"),
        )
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = false, appLabels = setOf("Favorite sys")))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = false, appLabels = emptySet()))
    }

    @Test
    fun `OR mode combines secondary No backup filter as AND`() {
        val preset = SmartFilterPreset(
            enabled = true,
            mode = SmartFilterMode.OR,
            includeUser = true,
            includeSystem = false,
            includeNoBackups = true,
            labels = setOf("Favorite sys"),
        )
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = true, appLabels = emptySet()))
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = false, appLabels = setOf("Favorite sys")))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = true, appLabels = setOf("Favorite sys")))
    }

    @Test
    fun `AND mode requires both matching type and selected label`() {
        val preset = SmartFilterPreset(
            enabled = true,
            mode = SmartFilterMode.AND,
            includeUser = true,
            includeSystem = false,
            labels = setOf("favorite"),
        )
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = setOf("favorite")))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = false, appLabels = setOf("favorite")))
    }

    @Test
    fun `multiple selected labels match an app having any selected label`() {
        val preset = SmartFilterPreset(
            enabled = true,
            mode = SmartFilterMode.AND,
            includeUser = false,
            includeSystem = false,
            labels = setOf("favorite", "Favorite sys"),
        )
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = setOf("favorite")))
        assertTrue(preset.matchesApp(OpType.BACKUP, isSystemApp = true, inPkgUserSet = false, appLabels = setOf("Favorite sys")))
        assertFalse(preset.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))
    }

    @Test
    fun `both or neither backup chips leave backup state unrestricted`() {
        val both = SmartFilterPreset(enabled = true, includeHasBackups = true, includeNoBackups = true)
        assertTrue(both.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = true, appLabels = emptySet()))
        assertTrue(both.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))

        val neither = SmartFilterPreset(enabled = true, includeHasBackups = false, includeNoBackups = false)
        assertTrue(neither.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = true, appLabels = emptySet()))
        assertTrue(neither.matchesApp(OpType.BACKUP, isSystemApp = false, inPkgUserSet = false, appLabels = emptySet()))
    }

    @Test
    fun `storage serialization round-trips cleanly and falls back on blank or invalid input`() {
        val preset = SmartFilterPreset(
            enabled = true,
            mode = SmartFilterMode.AND,
            includeUser = false,
            includeSystem = true,
            includeHasBackups = true,
            includeNoBackups = false,
            includeInstalled = false,
            includeNotInstalled = true,
            labels = setOf("favorite", "Favorite sys"),
        )
        assertEquals(preset, SmartFilterPreset.fromStorageString(preset.toStorageString()))
        assertEquals(SmartFilterPreset(), SmartFilterPreset.fromStorageString(""))
        assertEquals(SmartFilterPreset(), SmartFilterPreset.fromStorageString("invalid_line\nmode=UNKNOWN"))
    }
}
