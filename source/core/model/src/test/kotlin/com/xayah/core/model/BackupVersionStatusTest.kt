package com.xayah.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class BackupVersionStatusTest {
    @Test
    fun `returns NONE when no backup exists`() {
        assertEquals(
            BackupVersionStatus.NONE,
            resolveBackupVersionStatus(
                installedVersionCode = 100L,
                installedVersionName = "1.0.0",
                backupVersionCode = null,
                backupVersionName = null,
            ),
        )
    }

    @Test
    fun `returns SAME when backup versionCode matches installed versionCode`() {
        assertEquals(
            BackupVersionStatus.SAME,
            resolveBackupVersionStatus(
                installedVersionCode = 100L,
                installedVersionName = "1.0.0",
                backupVersionCode = 100L,
                backupVersionName = "1.0.0-old",
            ),
        )
    }

    @Test
    fun `returns OLDER when backup versionCode is less than installed versionCode`() {
        assertEquals(
            BackupVersionStatus.OLDER,
            resolveBackupVersionStatus(
                installedVersionCode = 200L,
                installedVersionName = "2.0.0",
                backupVersionCode = 150L,
                backupVersionName = "1.5.0",
            ),
        )
    }

    @Test
    fun `returns NEWER when backup versionCode is greater than installed versionCode`() {
        assertEquals(
            BackupVersionStatus.NEWER,
            resolveBackupVersionStatus(
                installedVersionCode = 150L,
                installedVersionName = "1.5.0",
                backupVersionCode = 200L,
                backupVersionName = "2.0.0",
            ),
        )
    }

    @Test
    fun `falls back to versionName equality when backup versionCode is zero`() {
        assertEquals(
            BackupVersionStatus.SAME,
            resolveBackupVersionStatus(
                installedVersionCode = 100L,
                installedVersionName = "1.0.0",
                backupVersionCode = 0L,
                backupVersionName = "1.0.0",
            ),
        )
    }
}
