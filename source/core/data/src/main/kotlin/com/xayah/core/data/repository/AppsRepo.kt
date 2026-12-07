package com.xayah.core.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.UserHandle
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import com.xayah.core.data.R
import com.xayah.core.data.util.srcDir
import com.xayah.core.database.dao.AppNoteDao
import com.xayah.core.database.dao.PackageDao
import com.xayah.core.datastore.di.DbDispatchers.Default
import com.xayah.core.datastore.di.Dispatcher
import com.xayah.core.datastore.readCloudPkgOnlyDir
import com.xayah.core.datastore.readCustomSUFile
import com.xayah.core.datastore.readLoadSystemApps
import com.xayah.core.datastore.readLoadedIconMD5
import com.xayah.core.datastore.readSmartFilterPreset
import com.xayah.core.datastore.saveLoadedIconMD5
import com.xayah.core.hiddenapi.castTo
import com.xayah.core.model.App
import com.xayah.core.model.BackupVersionStatus
import com.xayah.core.model.CompressionType
import com.xayah.core.model.util.resolveArchive
import com.xayah.core.model.DataState
import com.xayah.core.model.DataType
import com.xayah.core.model.DefaultPreserveId
import com.xayah.core.model.OpType
import com.xayah.core.model.SettingsData
import com.xayah.core.model.UserInfo
import com.xayah.core.model.matchesApp
import com.xayah.core.model.resolveBackupVersionStatus
import com.xayah.core.model.database.LabelAppCrossRefEntity
import com.xayah.core.model.database.preserveArchiveRelativeDir
import com.xayah.core.model.util.AppKey
import com.xayah.core.model.database.PackageDataStates
import com.xayah.core.model.database.PackageDataStatesEntity
import com.xayah.core.model.database.PackageDataStats
import com.xayah.core.model.database.PackageEntity
import com.xayah.core.model.database.noteKey
import com.xayah.core.model.database.PackageExtraInfo
import com.xayah.core.model.database.PackageIndexInfo
import com.xayah.core.model.database.PackageInfo
import com.xayah.core.model.database.PackageStorageStats
import com.xayah.core.model.database.PackageUpdateEntity
import com.xayah.core.model.database.asExternalModel
import com.xayah.core.rootservice.parcelables.PathParcelable
import com.xayah.core.network.client.CloudClient
import com.xayah.core.rootservice.service.RemoteRootService
import com.xayah.core.util.ConfigsPackageRestoreName
import com.xayah.core.util.DateUtil
import com.xayah.core.util.IconRelativeDir
import com.xayah.core.util.LogUtil
import com.xayah.core.util.PathUtil
import com.xayah.core.util.command.BaseUtil
import com.xayah.core.util.command.PackageUtil
import com.xayah.core.util.command.Tar
import com.xayah.core.util.filesDir
import com.xayah.core.util.iconDir
import com.xayah.core.util.localBackupSaveDir
import com.xayah.core.util.withLog
import com.xayah.core.util.withMainContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

data class BackupVersionInfo(
    val versionCode: Long,
    val versionName: String,
)

data class BackupLookup(
    val pkgUserSet: Set<String> = emptySet(),
    val backupVersions: Map<String, BackupVersionInfo> = emptyMap(),
)

class AppsRepo @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(Default) private val defaultDispatcher: CoroutineDispatcher,
    private val appsDao: PackageDao,
    private val appNoteDao: AppNoteDao,
    private val packageRepo: PackageRepository,
    private val rootService: RemoteRootService,
    private val settingsDataRepo: SettingsDataRepo,
    private val pathUtil: PathUtil,
    private val cloudRepo: CloudRepository
) {
    private fun selectRepresentativeBackup(entities: List<PackageEntity>): PackageEntity? {
        if (entities.isEmpty()) return null
        val candidates = entities.filter { it.preserveId == 0L }.ifEmpty { entities }
        return candidates.maxWithOrNull(
            compareBy<PackageEntity> {
                it.extraInfo.lastBackupTime.takeIf { t -> t != 0L }
                    ?: DateUtil.parsePreserveTimestampToMillis(it.preserveId)
            }.thenBy {
                DateUtil.parsePreserveTimestampToMillis(it.preserveId)
            }.thenBy {
                it.packageInfo.versionCode
            }
        )
    }

    fun getBackupLookup(filters: Flow<Filters>): Flow<BackupLookup> = combine(
        filters,
        appsDao.queryPackagesFlow(opType = OpType.RESTORE).flowOn(defaultDispatcher),
    ) { f, p ->
        val versionMap = p
            .asSequence()
            .filter { it.indexInfo.cloud == f.cloud && it.indexInfo.backupDir == f.backupDir }
            .groupBy { it.pkgUserKey }
            .mapNotNull { (key, group) ->
                selectRepresentativeBackup(group)?.let { rep ->
                    key to BackupVersionInfo(
                        versionCode = rep.packageInfo.versionCode,
                        versionName = rep.packageInfo.versionName,
                    )
                }
            }
            .toMap()
        BackupLookup(pkgUserSet = versionMap.keys, backupVersions = versionMap)
    }.flowOn(defaultDispatcher)

    fun getBackups(filters: Flow<Filters>): Flow<Set<String>> =
        getBackupLookup(filters).map { it.pkgUserSet }

    /** 全库已选（与顶部计数同口径），供批量操作使用，不随列表筛选变化。 */
    fun getActivatedAppsFlow(opType: OpType): Flow<List<PackageEntity>> =
        appsDao.queryActivatedFlow(opType).flowOn(defaultDispatcher)

    /** 恢复页专用：已选限定在当前备份源内。 */
    fun getActivatedAppsFlow(opType: OpType, cloud: String, backupDir: String): Flow<List<PackageEntity>> =
        appsDao.queryActivatedFlow(opType, cloud, backupDir).flowOn(defaultDispatcher)

    /** 一键恢复用：当前备份源是否已有恢复记录（没有说明云端/本地清单还没扫进数据库）。 */
    suspend fun hasRestoreRecords(cloud: String, backupDir: String): Boolean =
        appsDao.queryPackagesFlow(OpType.RESTORE, cloud, backupDir).first().isNotEmpty()

    fun getInstalledApps(users: Flow<List<UserInfo>>): Flow<Set<String>> = users.map { u ->
        val set = mutableSetOf<String>()
        u.forEach {
            set.addAll(rootService.getInstalledPackagesAsUser(0, it.id).map { p -> "${p.packageName}-${it.id}" }.toSet())
        }
        set
    }

    fun getApp(id: Long) = appsDao.queryPackageFlow(id).flowOn(defaultDispatcher)

    fun getApps(
        opType: OpType,
        listData: Flow<ListData>,
        backupLookup: Flow<BackupLookup>,
        refs: Flow<List<LabelAppCrossRefEntity>>,
        labels: Flow<Set<String>>,
        cloudName: String,
        backupDir: String
    ): Flow<List<App>> = combine(
        listData,
        backupLookup,
        refs,
        labels,
        when (opType) {
            OpType.BACKUP -> appsDao.queryPackagesFlow(opType = opType, blocked = false)
            OpType.RESTORE -> appsDao.queryPackagesFlow(opType = opType, cloud = cloudName, backupDir = backupDir)
            // 备注并入应用流：Kotlin 的 combine 最多接受 5 个流，这里不能直接再加一个参数
        }.combine(appNoteDao.queryAllFlow()) { apps, notes -> apps to notes },
    ) { lData, lookup, lRefs, lLabels, appsWithNotes ->
        val pSet = lookup.pkgUserSet
        val data = lData.castTo<ListData.Apps>()
        val apps = appsWithNotes.first
        // 备注按「记录」匹配（含 preserveId 与存储位置）：每个备份版本各写各的
        val noteMap = appsWithNotes.second.associateBy({ it.noteKey }, { it.note })
        val needsLabelMap = (data.filters.smartPreset.enabled && data.filters.smartPreset.labels.isNotEmpty()) || lLabels.isNotEmpty()
        val appLabelsByKey: Map<AppKey, Set<String>> = if (needsLabelMap) {
            lRefs.groupBy(
                keySelector = { AppKey(it.packageName, it.userId, it.preserveId) },
                valueTransform = { it.label },
            ).mapValues { (_, list) -> list.toSet() }
        } else {
            emptyMap()
        }
        apps.asSequence()
            // 搜索同时匹配备注：用户「分不清应用」时，记得的往往是自己写过的那句说明
            .filter { p ->
                packageRepo.getKeyPredicateNew(key = data.searchQuery)(p) ||
                    (data.searchQuery.isNotBlank() && noteMap[p.noteKey]?.contains(data.searchQuery, ignoreCase = true) == true)
            }
            .filter { entity ->
                val preset = data.filters.smartPreset
                if (preset.enabled) {
                    val appLabels = appLabelsByKey[AppKey(entity.packageName, entity.userId, entity.preserveId)].orEmpty()
                    preset.matchesApp(
                        opType = opType,
                        isSystemApp = entity.isSystemApp,
                        inPkgUserSet = entity.pkgUserKey in pSet,
                        appLabels = appLabels,
                    )
                } else {
                    packageRepo.getShowSystemAppsPredicate(value = data.filters.showSystemApps)(entity) &&
                        packageRepo.getHasBackupsPredicate(value = data.filters.hasBackups, pkgUserSet = pSet)(entity) &&
                        packageRepo.getHasNoBackupsPredicate(value = data.filters.hasNoBackups, pkgUserSet = pSet)(entity) &&
                        packageRepo.getInstalledPredicate(value = data.filters.installedApps, pkgUserSet = pSet)(entity) &&
                        packageRepo.getNotInstalledPredicate(value = data.filters.notInstalledApps, pkgUserSet = pSet)(entity) &&
                        (lLabels.isEmpty() || appLabelsByKey[AppKey(entity.packageName, entity.userId, entity.preserveId)].orEmpty().any { it in lLabels })
                }
            }
            .filter(packageRepo.getUserIdPredicateNew(userId = data.userList.getOrNull(data.userIndex)?.id))
            .sortedBy { it.extraInfo.lastBackupTime }
            .sortedWith(packageRepo.getSortComparatorNew(sortIndex = data.sortIndex, sortType = data.sortType))
            .sortedByDescending { p -> p.extraInfo.activated }.toList()
            .let { list ->
                // 计算每个应用的保护版本序号（按 lastBackupTime 降序，最新被覆盖的 = 护盾 1）
                val indexMap = list.groupBy { it.packageName to it.userId }
                    .flatMap { (_, entities) ->
                        entities.filter { it.preserveId != 0L }
                            .sortedWith(
                                compareByDescending<PackageEntity> {
                                    it.extraInfo.lastBackupTime.takeIf { t -> t != 0L }
                                        ?: DateUtil.parsePreserveTimestampToMillis(it.preserveId)
                                }.thenByDescending {
                                    DateUtil.parsePreserveTimestampToMillis(it.preserveId)
                                }
                            )
                            .mapIndexed { index, entity -> entity.id to (index + 1) }
                    }
                    .toMap()
                list.map { entity ->
                    val status = if (opType == OpType.BACKUP) {
                        val backupInfo = lookup.backupVersions[entity.pkgUserKey]
                        resolveBackupVersionStatus(
                            installedVersionCode = entity.packageInfo.versionCode,
                            installedVersionName = entity.packageInfo.versionName,
                            backupVersionCode = backupInfo?.versionCode,
                            backupVersionName = backupInfo?.versionName,
                        )
                    } else {
                        BackupVersionStatus.NONE
                    }
                    entity.asExternalModel(
                        preserveIndex = indexMap[entity.id] ?: 0,
                        note = noteMap[entity.noteKey].orEmpty(),
                        backupVersionStatus = status,
                    )
                }
            }
    }.flowOn(defaultDispatcher)

    /**
     * 顶部计数与列表同口径，跟随「加载系统应用」开关实时切换：
     * 开 = 系统应用 + 第三方全量；关 = 只计第三方（数据库可能残留开关开启期间入库的系统应用记录）。
     * 必须用 combine 持续订阅 datastore 开关 —— 若用 first() 只读一次，在过滤面板里翻转开关后
     * 计数分支不会重选，表现为「开了加载系统应用总数不变、勾选系统应用计数不动」。
     */
    /**
     * 恢复页额外按当前备份源限定（cloud/backupDir 非空时）：列表内容走
     * `queryPackagesFlow(opType, cloud, backupDir)` 按源过滤，计数若仍按 opType 全库数，
     * 会出现「云端源 (3/3) 却只列 2 条」。备份页列表不按源，传 null 保持全库口径。
     */
    fun countApps(opType: OpType, cloud: String? = null, backupDir: String? = null): Flow<Long> = combine(
        combine(context.readLoadSystemApps(), context.readSmartFilterPreset()) { loadSystem, preset ->
            loadSystem || preset.needsSystemApps
        },
        if (cloud != null && backupDir != null) appsDao.countPackagesBySourceFlow(opType, cloud, backupDir)
        else appsDao.countPackagesFlow(opType = opType, blocked = false),
        if (cloud != null && backupDir != null) appsDao.countNonSystemPackagesBySourceFlow(opType, ApplicationInfo.FLAG_SYSTEM, cloud, backupDir)
        else appsDao.countNonSystemPackagesFlow(opType = opType, blocked = false, systemFlag = ApplicationInfo.FLAG_SYSTEM),
    ) { includeSystemApps, all, nonSystem ->
        if (includeSystemApps) all else nonSystem
    }.flowOn(defaultDispatcher)

    fun countSelectedApps(opType: OpType, cloud: String? = null, backupDir: String? = null): Flow<Long> = combine(
        combine(context.readLoadSystemApps(), context.readSmartFilterPreset()) { loadSystem, preset ->
            loadSystem || preset.needsSystemApps
        },
        if (cloud != null && backupDir != null) appsDao.countActivatedPackagesBySourceFlow(opType, cloud, backupDir)
        else appsDao.countActivatedPackagesFlow(opType = opType, blocked = false),
        if (cloud != null && backupDir != null) appsDao.countActivatedNonSystemPackagesBySourceFlow(opType, ApplicationInfo.FLAG_SYSTEM, cloud, backupDir)
        else appsDao.countActivatedNonSystemPackagesFlow(opType = opType, blocked = false, systemFlag = ApplicationInfo.FLAG_SYSTEM),
    ) { includeSystemApps, all, nonSystem ->
        if (includeSystemApps) all else nonSystem
    }.flowOn(defaultDispatcher)

    suspend fun getLoadSystemApps() = context.readLoadSystemApps().first()

    suspend fun selectApp(id: Long, selected: Boolean) {
        appsDao.activateById(id, selected)
    }

    suspend fun selectDataItems(id: Long, apk: DataState, user: DataState, userDe: DataState, data: DataState, obb: DataState, media: DataState) {
        appsDao.selectDataItemsById(id, apk.name, user.name, userDe.name, data.name, obb.name, media.name)
    }

    suspend fun selectAll(ids: List<Long>) {
        appsDao.activateByIds(ids, true)
    }

    /**
     * 定时备份/一键备份用：全选备份列表（与备份页 UI 全选同集合语义）。
     *
     * 只选第三方应用：系统应用不属于用户数据，批量备份它们没有意义，而且设备上动辄
     * 近 400 个系统应用 —— 一旦被全选，引导页会显示几百个图标和数 GB 体积，
     * 备份规模和处理耗时都暴增（表现为扫描后长时间「加载」、界面响应迟钝）。
     * 「加载系统应用」开关只控制系统应用是否在列表中可见，不代表要备份它们。
     */
    suspend fun activateAllForBackup() {
        val apps = appsDao.queryPackages(OpType.BACKUP, blocked = false).filter {
            (it.packageInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0
        }
        appsDao.activateByIds(apps.map { it.id }, true)
    }

    /**
     * 一键恢复用：全选当前备份源内的应用。
     *
     * 与备份侧不同，这里**不排除系统应用** —— 恢复记录本来就来自用户备份过的归档，
     * 备份过什么就该能恢复什么。调用方须先按所选源重载恢复列表，否则会全选到上一个源的记录。
     */
    suspend fun activateAllForRestore(cloudName: String, backupDir: String) {
        val apps = appsDao.queryPackages(OpType.RESTORE, cloud = cloudName, backupDir = backupDir)
            .filter { it.extraInfo.blocked.not() }
        appsDao.activateByIds(apps.map { it.id }, true)
    }

    /** 一键恢复按勾选重建选择前先清空，避免上一次流程的残留勾选混进来。 */
    suspend fun clearAllForRestore(cloudName: String, backupDir: String) {
        val apps = appsDao.queryPackages(OpType.RESTORE, cloud = cloudName, backupDir = backupDir)
        appsDao.activateByIds(apps.map { it.id }, false)
    }

    /**
     * 「全部不选」：清空该 [opType] 下**整张表**的勾选，不受列表页筛选/搜索影响。
     *
     * 列表页的 `appList` 是过滤后的可见集合，按它清空会留下「看不见但仍处于勾选」的记录。
     * 恢复页尤其危险：一键恢复按云端源全选后，本机未安装的应用会被筛选隐藏；用户点了
     * 「全部不选」以为清空了，引导页却仍显示体积，点「继续」会把这些应用恢复覆盖本机。
     *
     * 这里刻意不按 cloud/backupDir 限定：列表页路由并未传备份源参数，且恢复服务取数时
     * 本来就按 `cloud + backupDir` 再过滤一次；`extraInfo_activated` 只是 UI 勾选状态，
     * 整表清既不会丢数据，也不会误恢复别的源，反而能顺带清掉跨源残留的幽灵勾选。
     */
    suspend fun clearAllActivated(opType: OpType) {
        appsDao.clearActivated(opType)
    }

    /** 按指定 id 局部取消勾选（单个条目 / 局部微调用）。批量「全部不选」请走 [clearAllActivated]。 */
    suspend fun unselectAll(ids: List<Long>) {
        appsDao.activateByIds(ids, false)
    }

    suspend fun reverseAll(ids: List<Long>) {
        appsDao.reverseActivatedByIds(ids)
    }

    suspend fun blockSelected(ids: List<Long>) {
        appsDao.blockByIds(ids)
    }

    suspend fun blockByIds(ids: List<Long>) {
        appsDao.blockByIds(ids)
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) {
        appsDao.setEnabled(id, enabled)
    }

    suspend fun deleteSelected(ids: List<Long>) {
        val appsDir = pathUtil.getLocalBackupAppsDir()
        // 云端路径必须按「云端仅用包名」开关解析（与详情页路径、备份/恢复服务同一规则），
        // 否则开关开启时硬编码 archivesRelativeDir 会指向一个不存在的目录，远端删不到、但本地记录被误删。
        val pkgOnly = context.readCloudPkgOnlyDir().first()
        val deletedIds = mutableListOf<Long>()
        ids.forEach {
            val app = appsDao.queryById(it)
            if (app != null) {
                val isSuccess = if (app.indexInfo.cloud.isEmpty()) {
                    val src = "${appsDir}/${app.archivesRelativeDir}"
                    val ok = rootService.deleteRecursively(src)
                    clearEmptyLocalAppDir(appsDir, app.archivesRelativeDir)
                    ok
                } else {
                    // 先探测真实存在的目录再删：开关可能在备份之后翻转过，按当前开关（或硬编码
                    // archivesRelativeDir）都会指向不存在的路径。探测放在开客户端之前，避免嵌套云端连接。
                    val srcRel = resolveExistingArchiveRelativeDir(app) ?: app.resolveArchivesRelativeDir(pkgOnly)
                    runCatching {
                        cloudRepo.withClient(app.indexInfo.cloud) { client, entity ->
                            val remoteArchivesPackagesDir = pathUtil.getCloudRemoteAppsDir(entity.remote)
                            val src = "${remoteArchivesPackagesDir}/$srcRel"
                            // 路径不存在则视为失败并保留本地记录，避免出现「远端还在但本地记没了」的幽灵；
                            // 走 withLog() 之后会留日志，调用方可看到原因。
                            if (client.exists(src).not()) error("cloud backup not found at $src")
                            client.deleteRecursively(src)
                            clearEmptyAppDir(client, remoteArchivesPackagesDir, srcRel)
                        }
                    }.withLog().isSuccess
                }
                if (isSuccess) deletedIds.add(app.id)
            }
        }
        appsDao.deleteByIds(deletedIds)
    }

    /**
     * 探测该实体在服务器/本地上**真实存在**的归档相对目录。
     *
     * 「云端目录仅用包名」开关可能在两次备份之间翻转（旧的走 legacy 纯包名目录、新的走带应用名的目录），
     * 因此只看"当前开关"会指向错误路径——比如备份时开关是开的（纯包名），后来关掉，
     * 按当前开关算出的却是带应用名的路径，与服务器上的实际目录对不上。
     *
     * 与恢复列表扫描（loadLocalApps）的双探测保持一致：先试 archivesRelativeDir（带应用名），
     * 再试 legacyArchivesRelativeDir（纯包名），返回真实存在的那个；都不存在则返回 null。
     */
    suspend fun resolveExistingArchiveRelativeDir(app: PackageEntity): String? {
        val candidates = listOf(app.archivesRelativeDir, app.legacyArchivesRelativeDir).distinct()
        if (app.indexInfo.cloud.isEmpty()) {
            val appsDir = pathUtil.getLocalBackupAppsDir()
            return candidates.firstOrNull { rootService.exists("$appsDir/$it") }
        }
        var found: String? = null
        runCatching {
            cloudRepo.withClient(app.indexInfo.cloud) { client, entity ->
                val remoteAppsDir = pathUtil.getCloudRemoteAppsDir(entity.remote)
                found = candidates.firstOrNull { client.exists("$remoteAppsDir/$it") }
            }
        }.withLog()
        return found
    }

    suspend fun setDataItems(ids: List<Long>, selections: PackageDataStates) {
        appsDao.updatePackageDataStates(ids.map { PackageDataStatesEntity(it, selections) })
    }

    /**
     * Synchronize installed apps across all Android users using a single batched Root IPC per user
     * plus in-memory diffing and bounded multi-threaded label/icon extraction.
     */
    suspend fun fullInitialize(onInit: suspend (cur: Int, max: Int, content: String) -> Unit) =
        syncInstalledApps(forceRefreshAll = false, onProgress = onInit)

    /**
     * Clean up selections belonging to removed Android user profiles.
     */
    private suspend fun clearActivatedOfRemovedUsers(userIds: List<Int>) {
        if (userIds.isEmpty()) return
        appsDao.clearActivatedNotInUsers(opType = OpType.BACKUP, userIds = userIds)
    }

    /**
     * Clear selections on system apps across all user profiles when system apps are hidden.
     */
    suspend fun clearActivatedSystemApps() = appsDao.clearActivatedSystemApps(
        opType = OpType.BACKUP,
        systemFlag = ApplicationInfo.FLAG_SYSTEM,
    )

    /**
     * Synchronize newly installed, removed, and updated apps in-place.
     */
    suspend fun fastInitialize(onInit: suspend (cur: Int, max: Int, content: String) -> Unit) =
        syncInstalledApps(forceRefreshAll = false, onProgress = onInit)

    @Suppress("DEPRECATION")
    private fun android.content.pm.PackageInfo.extractVersionCode(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            longVersionCode
        } else {
            versionCode.toLong()
        }

    private fun hasIconOnDisk(packageName: String): Boolean =
        File(pathUtil.getPackageIconPath(packageName, true)).isFile ||
            File(pathUtil.getPackageIconPath(packageName, false)).isFile

    private fun syncAppIcon(packageName: String, forceWrite: Boolean) {
        if (!forceWrite && hasIconOnDisk(packageName)) return
        runCatching {
            val iconPath: String
            val icon: Drawable?
            val iconDrawable = runCatching { context.packageManager.getApplicationIcon(packageName) }
                .getOrElse { AppCompatResources.getDrawable(context, android.R.drawable.sym_def_app_icon) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && iconDrawable is AdaptiveIconDrawable) {
                iconPath = pathUtil.getPackageIconPath(packageName, true)
                icon = LayerDrawable(arrayOf(iconDrawable.background, iconDrawable.foreground))
            } else {
                iconPath = pathUtil.getPackageIconPath(packageName, false)
                icon = iconDrawable
            }
            if (icon != null) {
                BaseUtil.writeIcon(icon = icon, dst = iconPath)
            }
        }.withLog()
    }

    private fun hasPackageMetadataChanged(existing: PackageEntity, installed: android.content.pm.PackageInfo): Boolean {
        val appInfo = installed.applicationInfo
        return existing.packageInfo.versionCode != installed.extractVersionCode() ||
            existing.packageInfo.versionName != (installed.versionName ?: "") ||
            existing.packageInfo.lastUpdateTime != installed.lastUpdateTime ||
            existing.packageInfo.firstInstallTime != installed.firstInstallTime ||
            existing.packageInfo.flags != (appInfo?.flags ?: 0) ||
            existing.extraInfo.uid != (appInfo?.uid ?: -1) ||
            existing.extraInfo.enabled != (appInfo?.enabled ?: false)
    }

    private suspend fun syncInstalledApps(
        forceRefreshAll: Boolean,
        onProgress: suspend (cur: Int, max: Int, content: String) -> Unit,
    ) = appSyncMutex.withLock {
        val loadSystemApps = context.readLoadSystemApps().first()
        val smartPreset = context.readSmartFilterPreset().first()
        val shouldLoadSystemApps = loadSystemApps || smartPreset.needsSystemApps
        val settings = settingsDataRepo.settingsData.first()
        val pm = context.packageManager
        val userInfoList = rootService.getUsers()
        BaseUtil.mkdirs(context.iconDir())

        data class UserSnapshot(
            val userId: Int,
            val installed: List<android.content.pm.PackageInfo>,
            val existing: List<PackageEntity>,
        )

        val snapshots = coroutineScope {
            userInfoList.map { userInfo ->
                async(Dispatchers.IO) {
                    val userId = userInfo.id
                    val installedDeferred = async { getInstalledPackages(userId) }
                    val existingDeferred = async { appsDao.queryPkgEntitiesByUserId(OpType.BACKUP, userId) }
                    UserSnapshot(userId, installedDeferred.await(), existingDeferred.await())
                }
            }.awaitAll()
        }

        val workerCount = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
        val semaphore = Semaphore(workerCount)

        for (snapshot in snapshots) {
            val userId = snapshot.userId
            val installedMap = snapshot.installed.associateBy { it.packageName }
            val existingMap = snapshot.existing.associateBy { it.packageName }

            val outdatedPackages = existingMap.keys.subtract(installedMap.keys)
            if (outdatedPackages.isNotEmpty()) {
                outdatedPackages.chunked(500).forEach { chunk ->
                    appsDao.deleteByPkgNames(opType = OpType.BACKUP, userId = userId, packageNames = chunk.toSet())
                }
            }

            val toAdd = mutableListOf<android.content.pm.PackageInfo>()
            val toUpdate = mutableListOf<Pair<PackageEntity, android.content.pm.PackageInfo>>()
            val unchangedForIconCheck = mutableListOf<android.content.pm.PackageInfo>()

            installedMap.values.forEach { info ->
                val existing = existingMap[info.packageName]
                if (existing == null) {
                    val isSystemApp = ((info.applicationInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (shouldLoadSystemApps || isSystemApp.not()) {
                        toAdd.add(info)
                    }
                } else {
                    val changed = forceRefreshAll ||
                        existing.extraInfo.firstUpdated.not() ||
                        hasPackageMetadataChanged(existing, info)
                    if (changed) {
                        toUpdate.add(existing to info)
                    } else {
                        unchangedForIconCheck.add(info)
                    }
                }
            }

            val totalWork = toAdd.size + toUpdate.size
            val progressCounter = AtomicInteger(0)

            val (newEntities, updatedEntities) = coroutineScope {
                val addDeferred = toAdd.map { info ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val entity = initializeApp(settings, pm, userId, info).apply {
                                extraInfo.firstUpdated = true
                            }
                            syncAppIcon(info.packageName, forceWrite = true)
                            val done = progressCounter.incrementAndGet()
                            if (totalWork > 0) onProgress(done, totalWork, info.packageName)
                            entity
                        }
                    }
                }

                val updateDeferred = toUpdate.map { (existing, info) ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val metadataChanged = hasPackageMetadataChanged(existing, info)
                            val updated = PackageUpdateEntity(
                                id = existing.id,
                                packageInfo = existing.packageInfo.copy(
                                    label = info.applicationInfo?.loadLabel(pm).toString(),
                                    versionName = info.versionName ?: "",
                                    versionCode = info.extractVersionCode(),
                                    flags = info.applicationInfo?.flags ?: 0,
                                    firstInstallTime = info.firstInstallTime,
                                    lastUpdateTime = info.lastUpdateTime,
                                ),
                                extraInfo = existing.extraInfo.copy(
                                    uid = info.applicationInfo?.uid ?: -1,
                                    firstUpdated = true,
                                    enabled = info.applicationInfo?.enabled ?: false,
                                ),
                                storageStats = existing.storageStats,
                            )
                            syncAppIcon(info.packageName, forceWrite = metadataChanged || existing.extraInfo.firstUpdated.not())
                            val done = progressCounter.incrementAndGet()
                            if (totalWork > 0) onProgress(done, totalWork, info.packageName)
                            updated
                        }
                    }
                }

                // Backfill missing icon files in parallel for unchanged apps without touching DB.
                val iconHealJobs = unchangedForIconCheck
                    .filter { hasIconOnDisk(it.packageName).not() }
                    .map { info ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                syncAppIcon(info.packageName, forceWrite = false)
                            }
                        }
                    }

                val added = addDeferred.awaitAll()
                val updated = updateDeferred.awaitAll()
                iconHealJobs.awaitAll()
                added to updated
            }

            if (newEntities.isNotEmpty()) {
                appsDao.upsert(newEntities)
            }
            if (updatedEntities.isNotEmpty()) {
                appsDao.update(updatedEntities)
            }
        }

        clearActivatedOfRemovedUsers(userInfoList.map { it.id })
        if (shouldLoadSystemApps.not()) clearActivatedSystemApps()
    }

    private fun initializeApp(settings: SettingsData, pm: PackageManager, userId: Int, info: android.content.pm.PackageInfo): PackageEntity {
        return PackageEntity(
            id = 0,
            indexInfo = PackageIndexInfo(
                opType = OpType.BACKUP,
                packageName = info.packageName,
                userId = userId,
                compressionType = settings.compressionType,
                preserveId = DefaultPreserveId,
                cloud = "",
                backupDir = "",
            ),
            packageInfo = PackageInfo(
                info.applicationInfo?.loadLabel(pm).toString(),
                versionName = info.versionName ?: "",
                versionCode = info.extractVersionCode(),
                flags = info.applicationInfo?.flags ?: 0,
                firstInstallTime = info.firstInstallTime,
                lastUpdateTime = info.lastUpdateTime,
            ),
            extraInfo = PackageExtraInfo(
                uid = info.applicationInfo?.uid ?: -1,
                hasKeystore = false,
                permissions = listOf(),
                ssaid = "",
                lastBackupTime = 0L,
                blocked = false,
                activated = false,
                firstUpdated = false,
                enabled = info.applicationInfo?.enabled ?: true,
            ),
            dataStates = PackageDataStates(),
            storageStats = PackageStorageStats(),
            dataStats = PackageDataStats(),
            displayStats = PackageDataStats(),
        )
    }

    suspend fun fullUpdate(onUpdate: suspend (cur: Int, max: Int, content: String) -> Unit) =
        syncInstalledApps(forceRefreshAll = true, onProgress = onUpdate)

    suspend fun fastUpdate(onUpdate: suspend (cur: Int, max: Int, content: String) -> Unit) {
        if (appsDao.queryFirstUpdatedApps(opType = OpType.BACKUP, firstUpdated = false).isEmpty()) return
        syncInstalledApps(forceRefreshAll = false, onProgress = onUpdate)
    }

    companion object {
        // Shared across Hilt-injected ViewModels and WorkManager workers to serialize DB diff commits.
        private val appSyncMutex = Mutex()
    }

    suspend fun updateApp(pkg: PackageEntity, userId: Int, queryStats: Boolean = true) {
        val pm = context.packageManager
        val userHandle = rootService.getUserHandle(userId)
        val updateEntity = updateApp(pm, pkg, userId, userHandle, queryStats = queryStats)
        if (updateEntity != null) {
            appsDao.update(updateEntity)
        }
    }

    private suspend fun updateApp(
        pm: PackageManager,
        pkg: PackageEntity,
        userId: Int,
        userHandle: UserHandle?,
        queryStats: Boolean = true,
        queryKeystore: Boolean = true,
        idsToDelete: MutableList<Long>? = null,
    ): PackageUpdateEntity? {
        val info = rootService.getPackageInfoAsUser(pkg.packageName, PackageManager.GET_PERMISSIONS, userId)
        val updateEntity = PackageUpdateEntity(pkg.id, pkg.packageInfo, pkg.extraInfo, pkg.storageStats)
        if (info != null) {
            runCatching {
                val iconPath: String
                val icon: Drawable?
                val iconDrawable = runCatching { context.packageManager.getApplicationIcon(pkg.packageName) }.getOrElse { AppCompatResources.getDrawable(context, android.R.drawable.sym_def_app_icon) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && iconDrawable is AdaptiveIconDrawable) {
                    iconPath = pathUtil.getPackageIconPath(info.packageName, true)
                    icon = LayerDrawable(arrayOf(iconDrawable.background, iconDrawable.foreground))
                } else {
                    iconPath = pathUtil.getPackageIconPath(info.packageName, false)
                    icon = iconDrawable
                }
                if (icon != null) {
                    BaseUtil.writeIcon(icon = icon, dst = iconPath)
                }
            }.withLog()

            updateEntity.packageInfo.label = info.applicationInfo?.loadLabel(pm).toString()
            updateEntity.packageInfo.versionName = info.versionName ?: ""
            updateEntity.packageInfo.versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            updateEntity.packageInfo.flags = info.applicationInfo?.flags ?: 0
            updateEntity.packageInfo.firstInstallTime = info.firstInstallTime
            updateEntity.packageInfo.lastUpdateTime = info.lastUpdateTime

            updateEntity.extraInfo.firstUpdated = true
            val uid = info.applicationInfo?.uid ?: -1
            updateEntity.extraInfo.uid = uid
            updateEntity.extraInfo.permissions = rootService.getPermissions(packageInfo = info)
            if (queryKeystore) {
                updateEntity.extraInfo.hasKeystore = PackageUtil.hasKeystore(context.readCustomSUFile().first(), uid)
            }
            updateEntity.extraInfo.ssaid = rootService.getPackageSsaidAsUser(packageName = info.packageName, uid = uid, userId = userId)
            updateEntity.extraInfo.enabled = info.applicationInfo?.enabled ?: false

            if (queryStats && userHandle != null) {
                val stats = withTimeoutOrNull(5_000) {
                    rootService.queryStatsForPackage(info, userHandle)
                }
                if (stats != null) {
                    updateEntity.storageStats.appBytes = stats.appBytes
                    updateEntity.storageStats.cacheBytes = stats.cacheBytes
                    updateEntity.storageStats.dataBytes = stats.dataBytes
                    updateEntity.storageStats.externalCacheBytes = stats.externalCacheBytes
                }
            }
            return updateEntity
        } else {
            if (idsToDelete != null) {
                idsToDelete.add(updateEntity.id)
            } else {
                appsDao.delete(updateEntity.id)
            }
            return null
        }
    }

    private suspend fun getInstalledPackages(userId: Int) = rootService.getInstalledPackagesAsUser(0, userId).filter {
        // Filter itself
        it.packageName != context.packageName
    }

    suspend fun load(cloudName: String?, onLoad: suspend (cur: Int, max: Int, content: String) -> Unit) {
        if (cloudName.isNullOrEmpty().not()) {
            cloudName?.apply {
                loadCloudIcons(this)
                loadCloudApps(this, onLoad)
            }
        } else {
            loadLocalIcons()
            loadLocalApps(onLoad)
        }
    }

    private suspend fun loadLocalIcons() {
        val archivePath = "${pathUtil.getLocalBackupConfigsDir()}/$IconRelativeDir.${CompressionType.TAR.suffix}"
        if (rootService.exists(archivePath)) {
            val loadedIconMD5 = context.readLoadedIconMD5().first()
            val iconMD5 = rootService.calculateMD5(archivePath) ?: ""
            if (loadedIconMD5 != iconMD5) {
                Tar.decompress(src = archivePath, dst = context.filesDir(), extra = CompressionType.TAR.decompressPara)
                PathUtil.setFilesDirSELinux(context)
                context.saveLoadedIconMD5(iconMD5)
            }
        }
    }

    private suspend fun loadCloudIcons(cloudName: String) = runCatching {
        cloudRepo.withClient(cloudName) { client, entity ->
            val archivePath = "${pathUtil.getCloudRemoteConfigsDir(entity.remote)}/$IconRelativeDir.${CompressionType.TAR.suffix}"
            if (client.exists(archivePath)) {
                val tmpDir = pathUtil.getCloudTmpDir()
                cloudRepo.download(client = client, src = archivePath, dstDir = tmpDir) { path ->
                    val loadedIconMD5 = context.readLoadedIconMD5().first()
                    val iconMD5 = rootService.calculateMD5(path) ?: ""
                    if (loadedIconMD5 != iconMD5) {
                        Tar.decompress(src = path, dst = context.filesDir(), extra = CompressionType.TAR.decompressPara)
                        PathUtil.setFilesDirSELinux(context)
                        context.saveLoadedIconMD5(iconMD5)
                    }
                }
            }
        }
    }.withLog()

    private fun parsePreserveAndUserId(pathParcelable: PathParcelable): Pair<Long, Int>? {
        runCatching {
            val userPath = pathParcelable.pathList[pathParcelable.pathList.size - 2]
            if (userPath.contains("@")) {
                val userIdWithPreserveId = userPath.split("@")
                val preserveId = userIdWithPreserveId.lastOrNull()?.toLongOrNull() ?: 0L
                val userId = userIdWithPreserveId.first().split("_").lastOrNull()?.toIntOrNull() ?: 0
                return preserveId to userId
            } else {
                // Main backup
                val preserveId = 0L
                val userId = userPath.split("_").lastOrNull()?.toIntOrNull() ?: 0
                return preserveId to userId
            }
        }
        return null
    }

    private fun PackageDataStats.totalBytes(): Long =
        apkBytes + userBytes + userDeBytes + dataBytes + obbBytes + mediaBytes

    private suspend fun resolveScannedApps(
        scanned: Map<String, Pair<PackageEntity, String?>>,
        entitiesToUpsert: MutableList<PackageEntity>,
    ) {
        val pollutedIds = mutableListOf<Long>()
        scanned.values.forEach { (p, dirName) ->
            val existing = appsDao.query(
                p.packageName, p.indexInfo.opType, p.userId, p.preserveId,
                p.indexInfo.compressionType, p.indexInfo.cloud, p.indexInfo.backupDir
            )
            if (existing != null) {
                p.id = existing.id
                p.extraInfo.activated = existing.extraInfo.activated
                p.extraInfo.blocked = existing.extraInfo.blocked
                if (p.displayStats.totalBytes() == 0L && existing.displayStats.totalBytes() > 0L) {
                    p.displayStats = existing.displayStats
                }
            }
            if (dirName != null && dirName != p.packageName) {
                val polluted = appsDao.query(
                    dirName, OpType.RESTORE, p.userId, p.preserveId,
                    p.indexInfo.compressionType, p.indexInfo.cloud, p.indexInfo.backupDir
                )
                if (polluted != null) {
                    if (existing == null) {
                        p.extraInfo.activated = polluted.extraInfo.activated
                        p.extraInfo.blocked = polluted.extraInfo.blocked
                    }
                    pollutedIds.add(polluted.id)
                }
            }
            entitiesToUpsert.add(p)
        }
        // Delete legacy polluted rows before upserting so network existence checks and UI never see duplicates
        pollutedIds.distinct().chunked(500).forEach { chunk ->
            appsDao.deleteByIds(chunk)
        }
        if (entitiesToUpsert.isNotEmpty()) {
            appsDao.upsert(entitiesToUpsert)
        }
    }

    private suspend fun loadLocalApps(onLoad: suspend (cur: Int, max: Int, content: String) -> Unit) {
        val path = pathUtil.getLocalBackupAppsDir()
        val paths = rootService.walkFileTree(path)
        val backupSaveDir = context.localBackupSaveDir()
        val seenKeys = mutableMapOf<String, Pair<PackageEntity, String?>>()
        val entitiesToUpsert = mutableListOf<PackageEntity>()
        val idsToDelete = mutableListOf<Long>()

        paths.forEachIndexed { index, pathParcelable ->
            val fileName = PathUtil.getFileName(pathParcelable.pathString)
            onLoad(index, paths.size, fileName)
            if (fileName == ConfigsPackageRestoreName) {
                runCatching {
                    var recovered = false
                    val dirName = pathParcelable.pathList.getOrNull(pathParcelable.pathList.size - 3)
                    rootService.readJson<PackageEntity>(pathParcelable.pathString)?.let { p ->
                        p.id = 0
                        p.indexInfo.opType = OpType.RESTORE
                        p.extraInfo.activated = false
                        p.indexInfo.cloud = ""
                        p.indexInfo.backupDir = backupSaveDir
                        // 兼容被旧版扫描污染的历史 json：剥离修复（若命中）
                        recovered = dirName != null && p.recoverPackageNameFromDirName(dirName)
                        parsePreserveAndUserId(pathParcelable)?.let { (pId, uId) ->
                            p.indexInfo.preserveId = pId
                            p.indexInfo.userId = uId
                        }
                        // 剥离成功时写回 json 修复被污染的数据
                        if (recovered) {
                            rootService.writeJson(data = p, dst = pathParcelable.pathString)
                        }
                        // 去重口径：同一包名 + userId + preserveId + compressionType + cloud + backupDir
                        val key = "${p.packageName}_${p.userId}_${p.preserveId}_${p.indexInfo.compressionType}_${p.indexInfo.cloud}_${p.indexInfo.backupDir}"
                        val existingInScan = seenKeys[key]?.first
                        if (existingInScan == null || p.extraInfo.lastBackupTime >= existingInScan.extraInfo.lastBackupTime) {
                            seenKeys[key] = p to dirName
                        }
                    }
                }
            }
        }

        resolveScannedApps(seenKeys, entitiesToUpsert)

        rootService.clearEmptyDirectoriesRecursively(path)
        appsDao.queryPackages(OpType.RESTORE, "", backupSaveDir).forEach {
            val src = "${path}/${it.archivesRelativeDir}"
            val legacySrc = "${path}/${it.legacyArchivesRelativeDir}"
            if (rootService.exists(src).not() && rootService.exists(legacySrc).not()) {
                idsToDelete.add(it.id)
            }
        }
        idsToDelete.distinct().chunked(500).forEach { chunk ->
            appsDao.deleteByIds(chunk)
        }
    }

    private suspend fun loadCloudApps(cloudName: String, onLoad: suspend (cur: Int, max: Int, content: String) -> Unit) = runCatching {
        cloudRepo.withClient(cloudName) { client, entity ->
            val remote = entity.remote
            val path = pathUtil.getCloudRemoteAppsDir(remote)
            if (client.exists(path)) {
                val paths = client.walkFileTree(path)
                val tmpDir = pathUtil.getCloudTmpDir()
                val seenKeys = mutableMapOf<String, Pair<PackageEntity, String?>>()
                val entitiesToUpsert = mutableListOf<PackageEntity>()
                val idsToDelete = mutableListOf<Long>()

                paths.forEachIndexed { index, pathParcelable ->
                    val fileName = PathUtil.getFileName(pathParcelable.pathString)
                    onLoad(index, paths.size, fileName)
                    if (fileName == ConfigsPackageRestoreName) {
                        runCatching {
                            val dirName = pathParcelable.pathList.getOrNull(pathParcelable.pathList.size - 3)
                            cloudRepo.download(client = client, src = pathParcelable.pathString, dstDir = tmpDir) { dlPath ->
                                val p = rootService.readJson<PackageEntity>(dlPath)
                                if (p != null) {
                                    p.id = 0
                                    p.indexInfo.opType = OpType.RESTORE
                                    p.extraInfo.activated = false
                                    p.indexInfo.cloud = entity.name
                                    p.indexInfo.backupDir = remote
                                    // 兼容被旧版扫描污染的历史 json：剥离修复（若命中）
                                    if (dirName != null) {
                                        p.recoverPackageNameFromDirName(dirName)
                                    }
                                    parsePreserveAndUserId(pathParcelable)?.let { (pId, uId) ->
                                        p.indexInfo.preserveId = pId
                                        p.indexInfo.userId = uId
                                    }
                                    val key = "${p.packageName}_${p.userId}_${p.preserveId}_${p.indexInfo.compressionType}_${p.indexInfo.cloud}_${p.indexInfo.backupDir}"
                                    val existingInScan = seenKeys[key]?.first
                                    if (existingInScan == null || p.extraInfo.lastBackupTime >= existingInScan.extraInfo.lastBackupTime) {
                                        seenKeys[key] = p to dirName
                                    }
                                }
                            }
                        }
                    }
                }

                resolveScannedApps(seenKeys, entitiesToUpsert)

                // 与本地扫描（loadLocalApps）保持一致：清掉扫描后残留的空目录，
                // 例如删除备份后剩下的空应用文件夹。只清空的，有内容的不动。
                client.clearEmptyDirectoriesRecursively(path)
                appsDao.queryPackages(OpType.RESTORE, entity.name, entity.remote).forEach {
                    val src = "${path}/${it.archivesRelativeDir}"
                    // 「云端目录仅用包名」开关开启后，远端目录是 legacyArchivesRelativeDir（纯包名）；
                    // 清扫必须双探测，否则刚从 config 入库的实体会被误判不存在而立刻删除。
                    val legacySrc = "${path}/${it.legacyArchivesRelativeDir}"
                    if (client.exists(src).not() && client.exists(legacySrc).not()) {
                        idsToDelete.add(it.id)
                    }
                }
                idsToDelete.distinct().chunked(500).forEach { chunk ->
                    appsDao.deleteByIds(chunk)
                }
            }
        }
    }.withLog()

    suspend fun calculateLocalAppSize(app: PackageEntity) {
        val dataTypes = listOf(
            DataType.PACKAGE_APK,
            DataType.PACKAGE_USER,
            DataType.PACKAGE_USER_DE,
            DataType.PACKAGE_DATA,
            DataType.PACKAGE_OBB,
            DataType.PACKAGE_MEDIA,
        )
        val sizes = coroutineScope {
            dataTypes.map { dt -> async { dt to calculateLocalAppDataSize(app, dt) } }.awaitAll()
        }
        sizes.forEach { (dt, size) ->
            when (dt) {
                DataType.PACKAGE_APK -> app.displayStats.apkBytes = size
                DataType.PACKAGE_USER -> app.displayStats.userBytes = size
                DataType.PACKAGE_USER_DE -> app.displayStats.userDeBytes = size
                DataType.PACKAGE_DATA -> app.displayStats.dataBytes = size
                DataType.PACKAGE_OBB -> app.displayStats.obbBytes = size
                DataType.PACKAGE_MEDIA -> app.displayStats.mediaBytes = size
                else -> {}
            }
        }
        appsDao.upsert(app)
    }

    private suspend fun calculateLocalAppDataSize(p: PackageEntity, dataType: DataType): Long {
        val src = getLocalAppDataSrcDir(p, dataType)
        return if (rootService.exists(src)) {
            // 源目录可能含海量小文件（微信 user/data 实测 ftw 遍历需数十秒），5s 超时必被掐断
            // → 详情页显示的大小错误（0/残缺值）。统一放宽到 60s 兜底；计算完立即返回，超时仅为最坏情况上限。
            withTimeoutOrNull(60_000) { rootService.calculateSize(src) } ?: 0
        } else {
            0
        }
    }

    private fun getDataSrcDir(dataType: DataType, userId: Int) = dataType.srcDir(userId)

    private fun getDataSrc(srcDir: String, packageName: String) = "$srcDir/$packageName"

    private suspend fun getPackageSourceDir(packageName: String, userId: Int) = rootService.getPackageSourceDir(packageName, userId).let { list ->
        if (list.isNotEmpty()) PathUtil.getParentPath(list[0]) else ""
    }

    private suspend fun getLocalAppDataSrcDir(p: PackageEntity, dataType: DataType) =
        if (dataType == DataType.PACKAGE_APK) getPackageSourceDir(packageName = p.packageName, userId = p.userId) else getDataSrc(srcDir = getDataSrcDir(dataType = dataType, userId = p.userId), packageName = p.packageName)

    /**
     * @author <a href="https://github.com/MuntashirAkon">@MuntashirAkon</a>
     */
    suspend fun launchApp(packageName: String, userId: Int) {
        val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
        val user = rootService.getUserHandle(userId)
        if (launcherApps.isPackageEnabled(packageName, user).not()) {
            // Package not enabled
            withMainContext {
                Toast.makeText(context, context.getString(R.string.app_is_frozen), Toast.LENGTH_SHORT).show()
            }
            return
        }
        val activityInfoList = launcherApps.getActivityList(packageName, user)
        if (activityInfoList.isEmpty()) {
            // No activities
            withMainContext {
                Toast.makeText(context, context.getString(R.string.no_activities_found), Toast.LENGTH_SHORT).show()
            }
            return
        }

        // Return the first openable activity
        val info = activityInfoList[0]
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .setComponent(info.componentName)

        context.startActivity(intent)
    }

    private fun getArchiveSrc(dstDir: String, dataType: DataType, ct: CompressionType) = "${dstDir}/${dataType.type}.${ct.suffix}"

    private suspend fun calculateArchiveDataSize(p: PackageEntity, dataType: DataType): Long = withTimeoutOrNull(5_000) {
        val dir = "${pathUtil.getLocalBackupAppsDir()}/${p.archivesRelativeDir}"
        // 归档实际类型可能与记录不一致（历史版本 user 数据曾强制 TAR 不压缩），按记录类型优先、其余类型兜底探测。
        val (_, src) = CompressionType.resolveArchive(
            expected = p.indexInfo.compressionType,
            pathOf = { getArchiveSrc(dir, dataType, it) },
            exists = { rootService.exists(it) },
        )
        rootService.calculateSize(src)
    } ?: 0

    suspend fun calculateLocalAppArchiveSize(app: PackageEntity) {
        // 云端备份的归档目录在远程 WebDAV，本地路径不存在，本地计算会得到 0 并覆盖 displayStats。
        // 云端实体跳过计算，保留备份时写入的 displayStats。
        if (app.indexInfo.cloud.isNotEmpty()) return
        val dataTypes = listOf(
            DataType.PACKAGE_APK,
            DataType.PACKAGE_USER,
            DataType.PACKAGE_USER_DE,
            DataType.PACKAGE_DATA,
            DataType.PACKAGE_OBB,
            DataType.PACKAGE_MEDIA,
        )
        val sizes = coroutineScope {
            dataTypes.map { dt -> async { dt to calculateArchiveDataSize(app, dt) } }.awaitAll()
        }
        // 兜底：归档目录/文件路径不存在（备份被移动/压缩类型不匹配等）时全部算出 0，
        // 此时保留备份时写入的 displayStats，避免详情页"闪一下归零"。
        val newTotal = sizes.sumOf { it.second }
        val oldTotal = app.displayStats.apkBytes + app.displayStats.userBytes + app.displayStats.userDeBytes +
            app.displayStats.dataBytes + app.displayStats.obbBytes + app.displayStats.mediaBytes
        if (newTotal > 0 || oldTotal <= 0) {
            sizes.forEach { (dt, size) ->
                when (dt) {
                    DataType.PACKAGE_APK -> app.displayStats.apkBytes = size
                    DataType.PACKAGE_USER -> app.displayStats.userBytes = size
                    DataType.PACKAGE_USER_DE -> app.displayStats.userDeBytes = size
                    DataType.PACKAGE_DATA -> app.displayStats.dataBytes = size
                    DataType.PACKAGE_OBB -> app.displayStats.obbBytes = size
                    DataType.PACKAGE_MEDIA -> app.displayStats.mediaBytes = size
                    else -> {}
                }
            }
            appsDao.upsert(app)
        }
    }

    private suspend fun resolveLocalArchiveDir(app: PackageEntity, appsDir: String): String {
        val newDir = "${appsDir}/${app.archivesRelativeDir}"
        return if (rootService.exists(newDir)) newDir else "${appsDir}/${app.legacyArchivesRelativeDir}"
    }

    suspend fun protectApp(cloudName: String?, app: PackageEntity) {
        if (cloudName.isNullOrEmpty().not()) {
            cloudName?.apply {
                protectCloudApp(this, app)
            }
        } else {
            protectLocalApp(app)
        }
    }

    private suspend fun protectLocalApp(app: PackageEntity) {
        val preserveId = DateUtil.getTimestamp()
        val protectedApp = app.copy(indexInfo = app.indexInfo.copy(preserveId = preserveId))
        val appsDir = pathUtil.getLocalBackupAppsDir()
        val src = resolveLocalArchiveDir(app, appsDir)
        val dst = "${appsDir}/${preserveArchiveRelativeDir(src.removePrefix("$appsDir/"), preserveId)}"
        rootService.writeJson(data = protectedApp, dst = PathUtil.getPackageRestoreConfigDst(src))
        rootService.renameTo(src, dst)
        appsDao.update(protectedApp)
    }

    private suspend fun protectCloudApp(cloudName: String, app: PackageEntity) = runCatching {
        cloudRepo.withClient(cloudName) { client, entity ->
            val preserveId = DateUtil.getTimestamp()
            val protectedApp = app.copy(indexInfo = app.indexInfo.copy(preserveId = preserveId))
            val remote = entity.remote
            val remoteAppsDir = pathUtil.getCloudRemoteAppsDir(remote)
            // 探测真实存在的目录：开关可能在两次备份间翻转，旧备份会落在 legacy（纯包名）目录下，
            // 只看 archivesRelativeDir 会找不到源目录（静默失败）。
            val srcRel = resolveExistingArchiveRelativeDir(app) ?: app.archivesRelativeDir
            val src = "$remoteAppsDir/$srcRel"
            val dst = "$remoteAppsDir/${preserveArchiveRelativeDir(srcRel, preserveId)}"
            val tmpDir = pathUtil.getCloudTmpDir()
            val tmpJsonPath = PathUtil.getPackageRestoreConfigDst(tmpDir)
            rootService.writeJson(data = protectedApp, dst = tmpJsonPath)
            cloudRepo.upload(client = client, src = tmpJsonPath, dstDir = src)
            rootService.deleteRecursively(tmpDir)
            client.renameTo(src, dst)
            // 修复：远程场景缺数据库更新，导致受保护标记（preserveId）不生效
            appsDao.update(protectedApp)
        }
    }.withLog()

    /**
     * 删掉某个版本后，若该应用目录（`remoteAppsDir/<应用目录>`）已经空了，就把它一并清掉，
     * 避免服务器上残留一堆空的应用文件夹。还有其他版本在时它不为空，自然不会被删。
     */
    private fun clearEmptyAppDir(client: CloudClient, remoteAppsDir: String, srcRel: String) {
        val appDir = srcRel.substringBeforeLast('/')
        if (appDir.isEmpty()) return
        runCatching { client.clearEmptyDirectoriesRecursively("$remoteAppsDir/$appDir") }.withLog()
    }

    /**
     * 本地删除某个版本后，若应用目录已空则一并清掉，避免残留空文件夹——与云端同一处理。
     *
     * 注：本地扫描 loadLocalApps 结尾本来也会清一次，但那是"下次扫描才生效"，
     * 用户点完删除立刻看目录还是空的壳；这里在删除时就即时清掉。
     */
    private suspend fun clearEmptyLocalAppDir(appsDir: String, srcRel: String) {
        val appDir = srcRel.substringBeforeLast('/')
        if (appDir.isEmpty()) return
        rootService.clearEmptyDirectoriesRecursively("$appsDir/$appDir").withLog()
    }

    /**
     * 取消保护：把保护版本（`user_X@时间戳`）改回正常版本（`user_X`），并把 preserveId 清零。
     *
     * 两条约束：
     * 1. 只改最后一段（剥掉 @时间戳），**不换父目录**——跨父目录 rename 在 FTP 上会崩。
     * 2. 目标目录已存在（说明已有一个正常版本）时**拒绝并返回 false**，绝不覆盖、不丢数据。
     */
    suspend fun unprotectApp(cloudName: String?, app: PackageEntity): Boolean {
        if (app.indexInfo.preserveId == DefaultPreserveId) return false
        val srcRel = resolveExistingArchiveRelativeDir(app) ?: return false
        if (!srcRel.contains('@')) return false // 本来就是正常版本
        val dstRel = srcRel.substringBefore('@')
        val unprotected = app.copy(indexInfo = app.indexInfo.copy(preserveId = DefaultPreserveId))

        if (cloudName.isNullOrEmpty()) {
            val appsDir = pathUtil.getLocalBackupAppsDir()
            val src = "$appsDir/$srcRel"
            val dst = "$appsDir/$dstRel"
            if (rootService.exists(dst)) {
                LogUtil.log { "AppsRepo" to "unprotect: target already exists, refusing: $dst" }
                return false
            }
            return runCatching {
                rootService.writeJson(data = unprotected, dst = PathUtil.getPackageRestoreConfigDst(src))
                rootService.renameTo(src, dst)
                appsDao.update(unprotected)
                true
            }.withLog().getOrDefault(false)
        }

        var ok = false
        runCatching {
            cloudRepo.withClient(cloudName) { client, entity ->
                val remoteAppsDir = pathUtil.getCloudRemoteAppsDir(entity.remote)
                val src = "$remoteAppsDir/$srcRel"
                val dst = "$remoteAppsDir/$dstRel"
                if (client.exists(dst)) {
                    LogUtil.log { "AppsRepo" to "unprotect: target already exists, refusing: $dst" }
                    return@withClient
                }
                val tmpDir = pathUtil.getCloudTmpDir()
                val tmpJsonPath = PathUtil.getPackageRestoreConfigDst(tmpDir)
                rootService.writeJson(data = unprotected, dst = tmpJsonPath)
                cloudRepo.upload(client = client, src = tmpJsonPath, dstDir = src)
                rootService.deleteRecursively(tmpDir)
                client.renameTo(src, dst)
                appsDao.update(unprotected)
                ok = true
            }
        }.withLog()
        return ok
    }

    suspend fun deleteApp(cloudName: String?, app: PackageEntity) {
        if (cloudName.isNullOrEmpty().not()) {
            cloudName?.apply {
                deleteCloudApp(this, app)
            }
        } else {
            deleteLocalApp(app)
        }
    }

    private suspend fun deleteLocalApp(app: PackageEntity) {
        val appsDir = pathUtil.getLocalBackupAppsDir()
        val src = resolveLocalArchiveDir(app, appsDir)
        if (rootService.deleteRecursively(src)) {
            appsDao.delete(app.id)
            clearEmptyLocalAppDir(appsDir, src.removePrefix("$appsDir/"))
        }
    }

    private suspend fun deleteCloudApp(cloudName: String, app: PackageEntity) = runCatching {
        // 探测真实存在的目录：开关可能在备份之后翻转过，只看 archivesRelativeDir 会指向
        // 不存在的路径，导致纯包名目录下的备份删不掉（静默失败，记录还在、又冒出来）。
        val srcRel = resolveExistingArchiveRelativeDir(app)
        if (srcRel == null) {
            LogUtil.log { "AppsRepo" to "deleteCloudApp: archive dir not found for ${app.packageName}" }
            return@runCatching
        }
        cloudRepo.withClient(cloudName) { client, entity ->
            val remoteAppsDir = pathUtil.getCloudRemoteAppsDir(entity.remote)
            val src = "$remoteAppsDir/$srcRel"
            if (client.exists(src)) {
                client.deleteRecursively(src)
                if (client.exists(src).not()) {
                    appsDao.delete(app.id)
                    clearEmptyAppDir(client, remoteAppsDir, srcRel)
                }
            }
        }
    }.withLog()
}
