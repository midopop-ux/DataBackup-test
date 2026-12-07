package com.xayah.core.model

enum class BackupVersionStatus {
    NONE,
    SAME,
    OLDER,
    NEWER,
}

fun resolveBackupVersionStatus(
    installedVersionCode: Long,
    installedVersionName: String,
    backupVersionCode: Long?,
    backupVersionName: String?,
): BackupVersionStatus {
    if (backupVersionCode == null) return BackupVersionStatus.NONE
    return if (backupVersionCode > 0L && installedVersionCode > 0L) {
        when {
            backupVersionCode == installedVersionCode -> BackupVersionStatus.SAME
            backupVersionCode < installedVersionCode -> BackupVersionStatus.OLDER
            else -> BackupVersionStatus.NEWER
        }
    } else if (!backupVersionName.isNullOrEmpty() && backupVersionName == installedVersionName) {
        BackupVersionStatus.SAME
    } else {
        when {
            backupVersionCode == installedVersionCode -> BackupVersionStatus.SAME
            backupVersionCode < installedVersionCode -> BackupVersionStatus.OLDER
            else -> BackupVersionStatus.NEWER
        }
    }
}

data class App(
    val id: Long,
    val packageName: String,
    val label: String,
    // 打标签要按用户维度落库（多开应用同名不同用户），列表里必须带出来
    val userId: Int,
    val preserveId: Long,
    val preserveIndex: Int,
    val lastBackupTime: Long,
    val isSystemApp: Boolean,
    val selectionFlag: Int,
    val selected: Boolean,
    // 应用级备注（列表里用于分辨应用，详见 AppNoteEntity）
    val note: String = "",
    // 版本信息：列表可选择性展示，用于区分同名不同版本的应用
    val versionName: String = "",
    val versionCode: Long = 0L,
    val backupVersionStatus: BackupVersionStatus = BackupVersionStatus.NONE,
)
