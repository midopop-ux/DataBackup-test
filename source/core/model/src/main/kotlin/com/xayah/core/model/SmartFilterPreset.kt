package com.xayah.core.model

enum class SmartFilterMode {
    OR,
    AND,
}

data class SmartFilterPreset(
    val enabled: Boolean = false,
    val mode: SmartFilterMode = SmartFilterMode.OR,
    val includeUser: Boolean = true,
    val includeSystem: Boolean = false,
    val includeHasBackups: Boolean = false,
    val includeNoBackups: Boolean = false,
    val includeInstalled: Boolean = false,
    val includeNotInstalled: Boolean = false,
    val labels: Set<String> = emptySet(),
) {
    /** True when evaluating this preset can expose system apps (directly, via labels, or unrestricted type). */
    val needsSystemApps: Boolean
        get() = enabled && (includeSystem || labels.isNotEmpty() || (!includeUser && !includeSystem))

    fun toStorageString(): String = buildString {
        append("enabled=").append(enabled).append('\n')
        append("mode=").append(mode.name).append('\n')
        append("includeUser=").append(includeUser).append('\n')
        append("includeSystem=").append(includeSystem).append('\n')
        append("includeHasBackups=").append(includeHasBackups).append('\n')
        append("includeNoBackups=").append(includeNoBackups).append('\n')
        append("includeInstalled=").append(includeInstalled).append('\n')
        append("includeNotInstalled=").append(includeNotInstalled).append('\n')
        append("labels=").append(labels.joinToString(LABEL_SEPARATOR))
    }

    companion object {
        private const val LABEL_SEPARATOR = "\u001F"

        fun fromStorageString(raw: String): SmartFilterPreset {
            if (raw.isBlank()) return SmartFilterPreset()
            val map = raw.lineSequence()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
                }
                .toMap()
            val mode = runCatching { SmartFilterMode.valueOf(map["mode"].orEmpty()) }
                .getOrDefault(SmartFilterMode.OR)
            val labels = map["labels"]
                ?.takeIf { it.isNotEmpty() }
                ?.split(LABEL_SEPARATOR)
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()
            return SmartFilterPreset(
                enabled = map["enabled"]?.toBooleanStrictOrNull() ?: false,
                mode = mode,
                includeUser = map["includeUser"]?.toBooleanStrictOrNull() ?: true,
                includeSystem = map["includeSystem"]?.toBooleanStrictOrNull() ?: false,
                includeHasBackups = map["includeHasBackups"]?.toBooleanStrictOrNull() ?: false,
                includeNoBackups = map["includeNoBackups"]?.toBooleanStrictOrNull() ?: false,
                includeInstalled = map["includeInstalled"]?.toBooleanStrictOrNull() ?: false,
                includeNotInstalled = map["includeNotInstalled"]?.toBooleanStrictOrNull() ?: false,
                labels = labels,
            )
        }
    }
}

/**
 * Evaluates whether an app matches [SmartFilterPreset]:
 * - App type (User/System) and selected labels combine with [SmartFilterPreset.mode] (OR / AND).
 * - Multi-label selection matches if the app carries ANY selected label.
 * - Backup state (for BACKUP) or Installed state (for RESTORE) filters the combined result when narrowed
 *   to one side (both checked or neither checked = unrestricted).
 */
fun SmartFilterPreset.matchesApp(
    opType: OpType,
    isSystemApp: Boolean,
    inPkgUserSet: Boolean,
    appLabels: Set<String>,
): Boolean {
    val hasTypeSelection = includeUser || includeSystem
    val matchesType = (includeUser && !isSystemApp) || (includeSystem && isSystemApp)
    val hasLabelSelection = labels.isNotEmpty()
    val matchesLabel = hasLabelSelection && appLabels.any { it in labels }

    val matchesPrimary = when {
        hasTypeSelection && hasLabelSelection -> when (mode) {
            SmartFilterMode.OR -> matchesType || matchesLabel
            SmartFilterMode.AND -> matchesType && matchesLabel
        }
        hasTypeSelection -> matchesType
        hasLabelSelection -> matchesLabel
        else -> true
    }
    if (!matchesPrimary) return false

    return when (opType) {
        OpType.BACKUP -> when {
            includeHasBackups && !includeNoBackups -> inPkgUserSet
            !includeHasBackups && includeNoBackups -> !inPkgUserSet
            else -> true
        }
        OpType.RESTORE -> when {
            includeInstalled && !includeNotInstalled -> inPkgUserSet
            !includeInstalled && includeNotInstalled -> !inPkgUserSet
            else -> true
        }
    }
}
