package com.xayah.feature.main.list

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xayah.core.data.repository.Filters
import com.xayah.core.datastore.saveLoadSystemApps
import com.xayah.core.hiddenapi.castTo
import com.xayah.core.datastore.readListShowPackage
import com.xayah.core.datastore.readListShowVersion
import com.xayah.core.datastore.readListShowLabels
import com.xayah.core.datastore.saveListShowPackage
import com.xayah.core.datastore.saveListShowVersion
import com.xayah.core.datastore.saveListShowLabels
import com.xayah.core.model.OpType
import com.xayah.core.model.SmartFilterMode
import com.xayah.core.model.SmartFilterPreset
import com.xayah.core.model.SortType
import com.xayah.core.model.database.CloudEntity
import com.xayah.core.model.database.LabelEntity
import com.xayah.core.model.database.PackageDataStates
import com.xayah.core.model.database.PackageDataStates.Companion.setSelected
import com.xayah.core.ui.component.BodyLargeText
import com.xayah.core.ui.component.BottomButton
import com.xayah.core.ui.component.CheckBox
import com.xayah.core.ui.component.DataChips
import com.xayah.core.ui.component.ModalBottomSheet
import com.xayah.core.ui.component.RadioButtons
import com.xayah.core.ui.component.SortDirectionRow
import com.xayah.core.ui.component.Title
import com.xayah.core.ui.component.TitleLargeText
import com.xayah.core.ui.component.paddingHorizontal
import com.xayah.core.ui.component.paddingStart
import com.xayah.core.ui.component.paddingVertical
import com.xayah.core.ui.theme.ThemedColorSchemeKeyTokens
import com.xayah.core.ui.theme.value
import com.xayah.core.ui.token.SizeTokens
import com.xayah.core.util.localBackupSaveDir
import com.xayah.core.work.WorkManagerInitializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun ListBottomSheet(
    viewModel: ListBottomSheetViewModel = hiltViewModel(),
) {
    val uiState: ListBottomSheetUiState by viewModel.uiState.collectAsStateWithLifecycle()

    if (uiState is ListBottomSheetUiState.Success) {
        ListBottomSheet(
            uiState = uiState.castTo(),
            viewModel = viewModel,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListBottomSheet(
    coroutineScope: CoroutineScope = rememberCoroutineScope(),
    uiState: ListBottomSheetUiState.Success,
    viewModel: ListBottomSheetViewModel,
) {
    // 应用页标签可能很多，内容超过半屏：跳过半展开态直接全高，否则内层滚动会抢走上滑手势、面板展不开。
    // 文件页只有两个排序项，用默认的半展开态，别把短面板拉成整屏。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filesSheetState = rememberModalBottomSheetState()
    // 关闭时必须无条件复位 showFilterSheet：原来这里带 `if (!sheetState.isVisible)` 判断，
    // 而 invokeOnCompletion 在「动画被取消」时同样会回调，此时 isVisible 仍是 true，
    // 复位被跳过 → 状态卡在 true。之后点筛选按钮 emit(true) 被 StateFlow 去重，
    // 面板再也不弹出（表现为「点了完全没反应」），只能重进页面才恢复。
    val onDismissRequest: () -> Unit = {
        coroutineScope.launch { sheetState.hide() }.invokeOnCompletion {
            viewModel.setShowFilterSheet(false)
        }
    }

    when (uiState) {
        is ListBottomSheetUiState.Success.Apps -> {
            AppsFilterSheet(
                isShow = uiState.showFilterSheet,
                sheetState = sheetState,
                opType = uiState.opType,
                clouds = uiState.clouds,
                filters = uiState.filters,
                sortIndex = uiState.sortIndex,
                sortType = uiState.sortType,
                labelEntities = uiState.labelEntities,
                labels = uiState.labels,
                defaultBackupAll = uiState.defaultBackupAll,
                onClickLabel = viewModel::addOrRemoveLabel,
                setFilters = viewModel::setFilters,
                onSortByType = viewModel::setSortByType,
                onSortByIndex = viewModel::setSortByIndex,
                onDefaultBackupAllChange = viewModel::setDefaultBackupAll,
                onDismissRequest = onDismissRequest,
            )

            val dataItemsSheetState = rememberModalBottomSheetState()
            AppsDataItemsSheet(
                isShow = uiState.showDataItemsSheet,
                sheetState = dataItemsSheetState,
                onDismissRequest = {
                    coroutineScope.launch { dataItemsSheetState.hide() }.invokeOnCompletion {
                        if (!dataItemsSheetState.isVisible) {
                            viewModel.setShowDataItemsSheet(false)
                        }
                    }
                },
                onSetDataItems = {
                    viewModel.setDataItems(it)
                }
            )
        }

        is ListBottomSheetUiState.Success.Files -> {
            FilesFilterSheet(
                isShow = uiState.showFilterSheet,
                sheetState = filesSheetState,
                sortIndex = uiState.sortIndex,
                sortType = uiState.sortType,
                labelEntities = uiState.labelEntities,
                labels = uiState.labels,
                defaultBackupAll = uiState.defaultBackupAll,
                onClickLabel = viewModel::addOrRemoveLabel,
                onSortByType = viewModel::setSortByType,
                onSortByIndex = viewModel::setSortByIndex,
                onDefaultBackupAllChange = viewModel::setDefaultBackupAll,
                onDismissRequest = onDismissRequest,
            )
        }
    }
}

@Composable
private fun SourceChips(clouds: List<CloudEntity>, onChanged: (cloud: String, backupDir: String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .paddingHorizontal(SizeTokens.Level24)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
    ) {
        val context = LocalContext.current
        var index by remember { mutableIntStateOf(0) }
        FilterChip(
            onClick = {
                index = 0
                onChanged("", context.localBackupSaveDir())
            },
            label = { Text(stringResource(R.string.local)) },
            selected = index == 0,
            leadingIcon = if (index == 0) {
                {
                    Icon(
                        imageVector = Icons.Filled.Done,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                    )
                }
            } else {
                null
            },
        )

        clouds.forEachIndexed { i, cloudEntity ->
            FilterChip(
                onClick = {
                    index = i + 1
                    onChanged(cloudEntity.name, cloudEntity.remote)
                },
                label = { Text(cloudEntity.name) },
                selected = index - 1 == i,
                leadingIcon = if (index - 1 == i) {
                    {
                        Icon(
                            imageVector = Icons.Filled.Done,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                        )
                    }
                } else {
                    null
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Cloud,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize)
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabelsFlow(
    labelEntities: List<LabelEntity>,
    labels: Set<String>,
    enabled: Boolean = true,
    onClick: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.38f)
            .paddingHorizontal(SizeTokens.Level24),
        horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
        verticalArrangement = Arrangement.spacedBy(-SizeTokens.Level8)
    ) {
        labelEntities.forEach { item ->
            val selected by remember(item.label, labels) { mutableStateOf(item.label in labels) }
            FilterChip(
                enabled = enabled,
                onClick = {
                    onClick(item.label)
                },
                label = { Text(item.label) },
                selected = selected,
                leadingIcon = if (selected) {
                    {
                        Icon(
                            imageVector = Icons.Filled.Done,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun FilterCheckBox(
    checked: Boolean,
    text: String,
    enabled: Boolean = true,
    onValueChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.38f)
            .toggleable(
                value = checked,
                enabled = enabled,
                onValueChange = onValueChange,
                role = Role.Checkbox,
            )
            .paddingHorizontal(SizeTokens.Level24)
            .paddingVertical(SizeTokens.Level12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        BodyLargeText(modifier = Modifier.paddingStart(SizeTokens.Level16), text = text)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartPresetPanel(
    opType: OpType,
    preset: SmartFilterPreset,
    labelEntities: List<LabelEntity>,
    onPresetChange: (SmartFilterPreset) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .paddingHorizontal(SizeTokens.Level24)
            .background(
                color = ThemedColorSchemeKeyTokens.SurfaceContainerHigh.value,
                shape = RoundedCornerShape(SizeTokens.Level16),
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
            verticalArrangement = Arrangement.spacedBy(-SizeTokens.Level8),
        ) {
            listOf(
                SmartFilterMode.OR to stringResource(id = R.string.smart_preset_mode_or),
                SmartFilterMode.AND to stringResource(id = R.string.smart_preset_mode_and),
            ).forEach { (mode, text) ->
                val selected = preset.mode == mode
                FilterChip(
                    onClick = { onPresetChange(preset.copy(mode = mode)) },
                    label = { Text(text) },
                    selected = selected,
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Done,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize)
                            )
                        }
                    } else null,
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
            verticalArrangement = Arrangement.spacedBy(-SizeTokens.Level8),
        ) {
            listOf(
                Triple(preset.includeUser, R.string.smart_preset_user_apps) { checked: Boolean ->
                    preset.copy(includeUser = checked)
                },
                Triple(preset.includeSystem, R.string.smart_preset_system_apps) { checked: Boolean ->
                    preset.copy(includeSystem = checked)
                },
            ).forEach { (selected, labelRes, update) ->
                FilterChip(
                    onClick = { onPresetChange(update(!selected)) },
                    label = { Text(stringResource(id = labelRes)) },
                    selected = selected,
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Done,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize)
                            )
                        }
                    } else null,
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
            verticalArrangement = Arrangement.spacedBy(-SizeTokens.Level8),
        ) {
            val secondaryChips = when (opType) {
                OpType.BACKUP -> listOf(
                    Triple(preset.includeHasBackups, R.string.smart_preset_has_backup) { checked: Boolean ->
                        preset.copy(includeHasBackups = checked)
                    },
                    Triple(preset.includeNoBackups, R.string.smart_preset_no_backup) { checked: Boolean ->
                        preset.copy(includeNoBackups = checked)
                    },
                )

                OpType.RESTORE -> listOf(
                    Triple(preset.includeInstalled, R.string.installed) { checked: Boolean ->
                        preset.copy(includeInstalled = checked)
                    },
                    Triple(preset.includeNotInstalled, R.string.not_installed) { checked: Boolean ->
                        preset.copy(includeNotInstalled = checked)
                    },
                )
            }
            secondaryChips.forEach { (selected, labelRes, update) ->
                FilterChip(
                    onClick = { onPresetChange(update(!selected)) },
                    label = { Text(stringResource(id = labelRes)) },
                    selected = selected,
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Done,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize)
                            )
                        }
                    } else null,
                )
            }
        }

        if (labelEntities.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(SizeTokens.Level8),
                verticalArrangement = Arrangement.spacedBy(-SizeTokens.Level8),
            ) {
                labelEntities.forEach { item ->
                    val selected = item.label in preset.labels
                    FilterChip(
                        onClick = {
                            val nextLabels = preset.labels.toMutableSet().apply {
                                if (selected) remove(item.label) else add(item.label)
                            }
                            onPresetChange(preset.copy(labels = nextLabels))
                        },
                        label = { Text(item.label) },
                        selected = selected,
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Done,
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                                )
                            }
                        } else null,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppsFilterSheet(
    isShow: Boolean,
    sheetState: SheetState,
    opType: OpType,
    clouds: List<CloudEntity>,
    filters: Filters,
    sortIndex: Int,
    sortType: SortType,
    labelEntities: List<LabelEntity>,
    labels: Set<String>,
    defaultBackupAll: Boolean,
    onClickLabel: (String) -> Unit,
    setFilters: (Filters) -> Unit,
    onSortByType: () -> Unit,
    onSortByIndex: (Int) -> Unit,
    onDefaultBackupAllChange: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    if (isShow) {
        ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState) {
            // 标签多时内容会超过一屏：整块可滚动，否则排序与单选项会掉出屏幕且无法触达
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                Title(text = stringResource(id = R.string.filters))
                if (opType == OpType.BACKUP) {
                    SourceChips(clouds) { cloud, backupDir ->
                        setFilters(filters.copy(cloud = cloud, backupDir = backupDir))
                    }
                }
                val smartEnabled = filters.smartPreset.enabled
                FilterCheckBox(
                    checked = smartEnabled,
                    text = stringResource(id = R.string.smart_preset),
                    onValueChange = { enabled ->
                        setFilters(filters.copy(smartPreset = filters.smartPreset.copy(enabled = enabled)))
                    },
                )
                AnimatedVisibility(visible = smartEnabled) {
                    SmartPresetPanel(
                        opType = opType,
                        preset = filters.smartPreset,
                        labelEntities = labelEntities,
                        onPresetChange = { updated -> setFilters(filters.copy(smartPreset = updated)) },
                    )
                }
                FilterCheckBox(
                    checked = filters.showSystemApps,
                    text = stringResource(id = R.string.load_system_apps),
                    enabled = !smartEnabled,
                    onValueChange = {
                        if (smartEnabled) return@FilterCheckBox
                        scope.launch {
                            if (filters.showSystemApps.not()) {
                                WorkManagerInitializer.fastInitializeAndUpdateApps(context)
                            }
                            context.saveLoadSystemApps(filters.showSystemApps.not())
                            setFilters(filters.copy(showSystemApps = filters.showSystemApps.not()))
                        }
                    },
                )
                when (opType) {
                    OpType.BACKUP -> {
                        FilterCheckBox(checked = filters.hasBackups, text = stringResource(R.string.apps_which_have_backups), enabled = !smartEnabled, onValueChange = { setFilters(filters.copy(hasBackups = filters.hasBackups.not())) })
                        FilterCheckBox(checked = filters.hasNoBackups, text = stringResource(R.string.apps_which_have_no_backups), enabled = !smartEnabled, onValueChange = { setFilters(filters.copy(hasNoBackups = filters.hasNoBackups.not())) })
                    }

                    OpType.RESTORE -> {
                        FilterCheckBox(checked = filters.installedApps, text = stringResource(R.string.installed), enabled = !smartEnabled, onValueChange = { setFilters(filters.copy(installedApps = filters.installedApps.not())) })
                        FilterCheckBox(checked = filters.notInstalledApps, text = stringResource(R.string.not_installed), enabled = !smartEnabled, onValueChange = { setFilters(filters.copy(notInstalledApps = filters.notInstalledApps.not())) })
                    }
                }

                if (labelEntities.isNotEmpty()) {
                    Column(modifier = Modifier.alpha(if (smartEnabled) 0.38f else 1f)) {
                        Title(text = stringResource(id = R.string.labels))
                    }
                    LabelsFlow(
                        labelEntities = labelEntities,
                        labels = labels,
                        enabled = !smartEnabled,
                        onClick = onClickLabel,
                    )
                }

                // 显示偏好：只影响列表副标题，不参与筛选，所以不放进 filters
                val showPackage by context.readListShowPackage().collectAsStateWithLifecycle(initialValue = true)
                val showVersion by context.readListShowVersion().collectAsStateWithLifecycle(initialValue = false)
                val showLabels by context.readListShowLabels().collectAsStateWithLifecycle(initialValue = false)
                CheckBox(
                    checked = showPackage,
                    text = stringResource(id = R.string.show_package_in_list),
                    onValueChange = { checked -> scope.launch { context.saveListShowPackage(checked) } },
                )
                CheckBox(
                    checked = showVersion,
                    text = stringResource(id = R.string.show_version_in_list),
                    onValueChange = { checked -> scope.launch { context.saveListShowVersion(checked) } },
                )
                CheckBox(
                    checked = showLabels,
                    text = stringResource(id = R.string.show_labels_in_list),
                    onValueChange = { checked -> scope.launch { context.saveListShowLabels(checked) } },
                )

                SortDirectionRow(text = stringResource(id = R.string.sort), sortType = sortType, onClick = onSortByType)
                RadioButtons(selected = sortIndex, items = stringArrayResource(id = R.array.backup_sort_type_items_apps).toList(), onSelect = onSortByIndex)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilesFilterSheet(
    isShow: Boolean,
    sheetState: SheetState,
    sortIndex: Int,
    sortType: SortType,
    labelEntities: List<LabelEntity>,
    labels: Set<String>,
    defaultBackupAll: Boolean,
    onClickLabel: (String) -> Unit,
    onSortByType: () -> Unit,
    onSortByIndex: (Int) -> Unit,
    onDefaultBackupAllChange: (Boolean) -> Unit,
    onDismissRequest: () -> Unit,
) {
    if (isShow) {
        ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState) {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                if (labelEntities.isNotEmpty()) {
                    Title(text = stringResource(id = R.string.labels))
                    LabelsFlow(labelEntities = labelEntities, labels = labels, onClick = onClickLabel)
                }

                SortDirectionRow(text = stringResource(id = R.string.sort), sortType = sortType, onClick = onSortByType)
                RadioButtons(
                    selected = sortIndex,
                    items = stringArrayResource(id = R.array.backup_sort_type_items_files).toList(),
                    onSelect = onSortByIndex
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppsDataItemsSheet(
    isShow: Boolean,
    sheetState: SheetState,
    onDismissRequest: () -> Unit,
    onSetDataItems: (PackageDataStates) -> Unit,
) {
    if (isShow) {
        ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState) {
            Title(text = stringResource(id = R.string.data_items))

            var selections by remember { mutableStateOf(PackageDataStates()) }
            DataChips(selections) { type, selected ->
                selections = type.setSelected(selections, selected.not())
            }

            BottomButton(text = stringResource(id = R.string.confirm)) {
                onDismissRequest()
                onSetDataItems(selections)
            }
        }
    }
}
