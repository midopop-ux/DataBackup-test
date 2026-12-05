# Changelog

This document records the changes and enhancements in this custom edition compared to upstream [XayahSuSuSu/Android-DataBackup](https://github.com/XayahSuSuSu/Android-DataBackup).

## v3.16.0 (2026-11-14)

### Added

- **Show tags in list**: Added a "Show tags in list" switch in the filter panel (off by default). When enabled, all tags linked to an app appear directly inside list items instead of requiring opening the details page.
  - Tags match strictly by version identity (package name + userId + `preserveId`), keeping multi-user profiles and protected backups completely isolated;
  - Reads from the full tag cross-reference table, unaffected by active tag filters (all tags on each app remain visible regardless of filtering);
  - Filters out orphan links left behind by removed tags and refreshes immediately after batch tagging, removing, or deleting tags;
  - Renders compact single-line capsule chips (up to 3 chips with a `+N` badge for extras); long tags ellipsize within individual chips and the `+N` badge is protected from squishing on narrow screens.
- **One-click restore**: Added an entry on "Backup & Migration": pick local or cloud backup source -> confirm overwrite -> open the guided restore flow (symmetrical with one-click backup) to fine-tune Apps, Files, and System Data; automatically proceeds to File restore after App restore completes.
  - System data restores strictly from cloud backups (consistent with backup scope) upon tapping "Continue"; schema mismatches (missing tables or columns) trigger an interactive confirmation dialog rather than overwriting silently;
  - Clears residual selections before selecting all items so selections from previous runs never bleed into the current restore flow.
- **One-click backup includes system data**: SMS, Call Logs, and Wi-Fi upload alongside "Continue" into the `system_data/` directory of the active cloud account, sharing the same directory layout and filenames as manual cloud backups; the "System Data" row matches Apps/Files layout with item-level selection and honest per-item status reporting.
- **Distinguishable file history versions (File Strategy Phase 0)**: Historical file backups previously shared an identical shield icon with no version order. Shield icons now show numbered indices at the center (`Shield 1` = newest), ordered by `preserveId` rather than `lastBackupTime` ("Protect" only updates version metadata while sharing group timestamps). Details page displays formatted timestamps supporting both legacy 13-digit epoch millis and 14-digit `yyyyMMddHHmmss` stamps; "Protect" standardizes to 14-digit `yyyyMMddHHmmss` synced with cloud accounts and JSON configs.
- **Restore conflict option mapping (File Strategy Phase 0)**: Added conflict strategy enums and pure mapping helpers verified with GNU `tar` 1.35 on physical devices. Corrected an option conflict where `--overwrite` and `--overwrite-dir` are mutually exclusive (passing both returns `exit 2` and fails extraction); confirmed clean restore overrides conflict strategies.
- **Selectable file restore conflict strategies (File Strategy Phase 1)**: Under "Settings -> Restore Settings -> Clean Restore", added Replace, Skip, Keep Both, and Ask every time options:
  - Replace: Overwrites existing local files (default, previous behavior);
  - Skip: Leaves local files untouched and only extracts newly added files from backup;
  - Keep Both: Snapshots conflicting local files before extraction;
  - Applies identically across local and cloud restore paths; disabled cleanly with explanation when Clean Restore is enabled.
- **Pre-restore conflict preview & completion summary (File Strategy Phase 2)**: Inspects archive entries against local files before extraction and prompts with counts for Overwrite / Skip / Snapshot / Add / Clean Remove / Excluded items. Canceling skips all remaining directories cleanly (prompting once per task). Completion page shows cumulative itemized counts and skipped directory totals; gracefully falls back to normal extraction if archive listing fails.
- **Keep Both upgraded to local snapshot backups (File Strategy Solution 2)**: Instead of renaming conflicting files into scattered `a.jpg.~1~` copies, conflicting old local files are packaged into a restorable archive with config JSON and registered as `MediaEntity(preserveId != 0)`.
  - Appears in File restore list as "Main Version + Shield 1/2" with selection, deletion, ordering, and timestamp support;
  - Snapshots stay strictly inside the local backup directory (never uploaded to cloud storage); automatically falls back to `tar` `--backup=numbered` renaming if snapshot archiving fails or exceeds 20,000 entries.
- **Per-directory interactive conflict prompt "Ask every time" (File Restore Phase 2 Batch 2)**: Prompts per conflicting directory with conflict/addition counts and an "Apply to all remaining directories" checkbox. Uses `--skip-old-files` as safe non-destructive fallback if interrupted.
- **File history preservation & 3-way strategy selector (File Strategy Phase 1 & 2)**: Added "File backup strategy" under Backup Settings (`Replace`, `Skip`, `Copy`) along with an independent "File historical version limit" slider (visible when `Copy` is selected, default limit 2, off/Replace by default). Archives old main backups as `dirName@<14-digit timestamp>` only when content actually changes, exits early before directory creation when skipping, migrates legacy boolean preferences cleanly, and keeps archive directories, JSON configs, and database records in sync across local and cloud backups.
- **Itemized system data status on completion page**: Added a dedicated "System Data" summary card showing per-item Success/Failed results and `N / M` counts on one-click flows (`skipSetup=true`), isolated from ordinary backup/restore runs.

### Fixed & Improved

- **Restore reading outdated versions from JSON (Custom Fix)**: `AppsRepo` and `FilesRepo` now update existing Room records directly from backup `config.json` metadata (`lastBackupTime`, version, size) with deduplicated batch upserts/deletes and legacy polluted `dirName` record cleanup instead of ignoring existing entries and showing stale app versions.
- **Eliminated list lag and counter jitter on resume (Custom Fix)**: Removed heavy automatic `onResume` full scanning from Backup and Restore list views (`ListViewModel`) while keeping the manual refresh action responsive (superseding upstream automatic `onResume` refresh).
- **Cleaned obsolete legacy backup directories (Custom Fix)**: Removes leftover legacy `packageName`-only main backup directories (`legacyArchivesRelativeDir`) after saving a new labeled main backup cleanly in `AbstractBackupService`.
- **Accurate preserved version pruning by timestamp (Custom Fix)**: Sorts preserved versions by actual creation time (`lastBackupTime`) and normalizes `preserveId` fallback stamps (14-digit/12-digit/13-digit) to unified epoch milliseconds via `DateUtil.parsePreserveTimestampToMillis` so 13-digit and 14-digit timestamps never sort out of order.
- **Fixed settings layout and vertical text squishing (Custom Fix)**: Updated `Settings.kt` and `restore/Index.kt` so `Selectable` places option buttons on a dedicated line beneath title/subtitle (`bottomContent`), `Clear device fingerprint` places `(Experimental)` below the title (`titleBottomContent`), and trailing info icons no longer squish titles vertically.
- **Multi-language changelog support (Custom Fix)**: Added full English `CHANGELOG.md`, observed the user's in-app language choice (`readMappedLanguage`) in `PageChangelog`, fixed sectionless and slash-combined version parsing in `ChangelogUtil`, and avoided bare colon splitting on URLs.
- **Fast Arm64-only CI builds & manual workflow discipline (Custom Fix)**: Enforced manual `workflow_dispatch` triggers across CI workflows and added `Arm64Only` build toggle (default `true`) for rapid builds; properly organized `values-zh-rTW` resources in `:feature:main:processing`.
- **Cloud retention pruning leaving orphan remote dirs**: Recreated a short-lived cloud connection during `afterPostProcessing()` deletion instead of reusing a disconnected `clear()` client so remote folders, JSON configs, and Room stay synchronized.
- **System data dialog selection rollback & silent skip**: Canceling the one-click System Data dialog now reverts selection changes from a snapshot; entering one-click flows resets System Data selections so items are not silently skipped at `0 / 3`.
- **"Select None" ignoring hidden filtered items**: "Select None" now clears activation across the whole database table for the current `opType` rather than only visible filtered items; "Select All" and "Inverse" remain filter-scoped.
- **One-click cloud restore routing & source filtering**: Forwarded active cloud/backupDir parameters into Apps/Files list routes; scoped Restore header counters `(N/M)` to the active backup source; kept `(0/N)` visible when 0 items are selected instead of hiding the counter.
- **One-click restore showing `0.00 Bytes` initially**: Synchronously scans local/cloud manifests when the restore table for the chosen source is empty before auto-selecting items.
- **Refreshing restore list clearing checkboxes**: Preserves existing `activated` states when reloading entities rather than unchecking everything; runs independent scanning and binds `SetCloudEntity` for both apps and files on one-click cloud restore.
- **One-click cloud account synchronization & upload cleanup safety**: Syncs global activated cloud account when choosing one-click source; only deletes local temporary upload archives on upload success and retains failed uploads inside private `failed_uploads` (outside `clear()` temp cleanup).
- **One-click restore chained file route crash & completion accuracy**: Normalized URL parameters (`decodeURL().trim().ifEmptyEncodeURLWithSpace()`) when chaining app -> file restore; excluded `SKIP` directories from success totals, computed skipped count accurately, downgraded >20k Keep Both snapshots cleanly, added `ArchiveRollback` on Copy failure/empty archives, aligned UI strings (`directories`), trimmed label names in `LabelsRepo.addLabel()`, skipped Markdown code blocks/blockquotes/tables in `parseChangelog`, fixed Room `distinctUntilChanged()` on label flows, and fixed missing Traditional Chinese strings.

## v3.15.2 (2026-10-19)

### Fixed

- **Three-line app list layout (App Name / Version / Package Name)**: Enabling "Show version name" previously crowded three fields onto one row, truncating app names on narrow screens or large fonts. Now each field occupies its own dedicated line cleanly while honoring both visibility toggles.

> `v3.15.1` had a tag and release created previously, then was folded directly into `v3.15.2` during layout adjustments.

## v3.15.1 (Unreleased — merged into v3.15.2)

- Internal tag/release prior to finalizing the three-line list layout; all changes are included in `v3.15.2`.

## v3.15.0 (2026-10-17)

### Added

- **Batch app tagging**: Added "Add existing label", "Create & apply new label", and "Batch remove labels" to the App list selection menu using single-transaction writes across all globally selected apps.
- **Persistent sort preferences**: Remembers sort field and ascending/descending direction separately for Apps and Files across process restarts.
- **List visibility toggles for package name & version**: Independent toggles in the filter panel applied immediately (`package · versionName (versionCode)`).
- **Split version fields in App Details**: Separated "Version Name" and numeric "Version Code".
- **FAT32 partition size pre-check**: Detects FAT32 volumes via `/mnt/media_rw/<VOL>` and skips types whose source data exceeds 6 GiB with a clear message before hitting the 4 GiB file limit (`exit 70` / corrupted archives).

### Fixed

- Fixed batch tagging skipping items hidden by active filters, list failing to auto-refresh after tagging, deleting a label leaving orphan cross-refs, filter panel scrolling blockage with many labels, stale countdown snackbars/screen-off triggers after short tasks, and bare `(versionCode)` parentheses when `versionName` is empty.

## v3.14.0 (2026-10-05)

### Added

- **Incremental local backups via `.manifest` hashes**: Computes source tree manifests (path, size, mtime) alongside compression settings and exclusion lists to skip unchanged local data types (`SKIP`) or reuse unchanged preserved archives (`APK` / `user_de`) without re-compressing tens of gigabytes. Cloud backups always run full uploads to prevent partial missing uploads.
- **Per-version Backup Notes (`AppNoteEntity`)**: Added custom free-text notes per backup version (package + userId + `preserveId` + location), displayed below app names in lists and searchable from the list search bar; includes `ManualMigrations.MIGRATION_9_10`.

### Fixed

- Fixed reload wiping polluted records without immediately re-inserting cleaned entities; fixed `USER_DE`/`DATA`/`OBB`/`MEDIA` reload selection flags (`8` lines across reload handlers); retained prior main archives when source folders disappear; cleaned partial reuse files on failure; eliminated duplicate directory hashing scans; documented `/sdcard` FUSE hardlink/copy fallback and `pipefail` assumptions.

## v3.13.4 (2026-10-04)

### Fixed

- Unified Android trash filtering across app/file backup and restore using AOSP `TrashedFilePatterns` (`(?i)^\.(pending|trashed)-(\d+)-([^/]+)$`), covering both `.trashed-*` and `.pending-*` case-insensitively.
- Logged up to 5 skipped sample filenames plus total skipped count on both media/app exclusion paths for easier diagnostics.

## v3.13.3 (2026-09-22)

### Fixed

- Excluded system `.trashed-*` gallery files during backup and restore so restored albums are not falsely hidden or permanently purged by `MediaScanner` expiration.

## v3.13.2 (2026-09-20)

### Fixed

- Fixed File restore setup emitting `UpdateFiles` before `SetCloudEntity` (causing `0.00 Bytes` totals on cloud restore).
- Fixed `WorkManagerInitializer.loadFileBackups` discarding `cloudName` and passing `null` (which caused empty cloud file restore lists).
- Disabled cloud accounts without an existing `system_data/` backup in the System Data cloud restore selector.
- Unified non-zero `tar` exit handling (`Permission denied`, exit code 1/2) across app and media backups so intact archives passing `tar -tf` structure validation succeed reliably instead of failing falsely.

## v3.13.1 (2026-09-20)

### Fixed & Improved

- Filtered `.md5` checksum files out of `walkFileTree` reloads, eliminating `Failed to parse compression type` log spam.
- Guarded reload loading state with `try/finally`, localized hardcoded `current` badge text (`reload_version_current`), and clarified collapsible "Compression level" / "Compression threads" descriptions across 19 languages.

## v3.13.0 (2026-09-18)

### Added

- **Split cloud uploads**: Configurable "Cloud split size" (`Off`, `1 GB`, `2 GB`, `4 GB`) splitting oversized remote uploads into `<archive>.part.aaa/.aab...` chunks across App backups, File backups, and Migration exports while verifying full `.md5` integrity and streaming merge reassembly.
- **Large cloud archive warning**: Logs a one-time reminder per task when uploading >10 GB archives without splitting enabled.
- **In-app Changelog**: Viewable from home top-bar version badge and "Settings -> About -> Changelog" powered by bundled repository `CHANGELOG.md`.

### Fixed & Improved

- Defaulted "Restore permissions" OFF on HyperOS; reorganized backup settings (collapsible Compression Level / Threads, moved Cloud Split Size); fixed split restore existence checks (`whole archive or parts`); replaced shell `cat ... > ...` part merging (which injected sentinel strings) with verified stream concatenation.

## v3.12.1 (2026-09-15)

### Fixed & Optimized

- Throttled foreground notification updates during app scans to 250 ms intervals (reducing 291 main-thread Binder IPC calls down to 6).
- Wrapped `setForeground` calls with `setForegroundSafely` across 7 workers to prevent Android 12+ `ForegroundServiceStartNotAllowedException` failures when triggered in background.
- Added process-level `PermissionInfo` cache, reused `SsaidUtil` HandlerThreads per `userId`, reused singleton `Gson` inside Room `Converters`, added `ForegroundProgressThrottler` tests, and added benchmark scripts.

## v3.12.0 (2026-09-14)

### Added & Fixed

- **System Data backup & restore (`feature/main/system`)**: Backup and restore SMS/MMS (`mmssms.db`), Call Logs (`calllog.db`), and Wi-Fi networks (`WifiConfigStore.xml`) locally or to cloud `<remote>/system_data/`.
- **Database schema compatibility guard**: Inspects missing tables and columns before overwriting system databases across different Android/OEM ROMs.
- **Security & architecture**: Redacted credentials/Wi-Fi passwords from exported logs; dynamically preserved UID/mode/SELinux context; removed leading icon & aligned History subtitle under Advanced settings; extracted shared `SystemDataUtil.stageToCache` / `restoreFromStaged` helpers with proper `withIOContext` and app-owned staging directories.

## v3.11.0 (2026-09-13)

### Added, Fixed & Optimized

- Preserved cloud export success if local temp cleanup hits minor errors; added WebDAV post-upload `getcontentlength` verification; cleaned interrupted partial uploads on FTP/SFTP/SMB/WebDAV; moved large directory scans off main thread; anchored export tasks in `viewModelScope` to survive screen rotation; supported both labeled and legacy pure-package backup folders during exports.
- Added localized cloud migration success messages, 4-stage transfer telemetry, 300 ms WebDAV progress throttling, and double-tap protection.

## v3.10.5 (2026-09-12)

### Fixed

- Fixed cloud backup crashes on cross-parent `archiveMainBackup` renames when `pkgOnly` toggled between runs; updated both base and cloud overrides to resolve existing directories (`resolveArchivesRelativeDir` + `preserveArchiveRelativeDir`) cleanly before deleting; added bidirectional Protect/Unprotect support; cleaned empty parent app directories after deletions; covered behavior with 13 unit tests.

## v3.10.1 (2026-09-11)

### Fixed

- Fixed Backup and Restore size summaries summing unselected or non-existent archive data types (`APK`-only backups no longer include App/User data sizes); locked calculation rules with 5 unit tests.

## v3.10.0 (2026-09-11)

### Fixed & Improved

- Fixed top filter bar & user-tab desync when returning between dual list screens; prevented bulk/one-click "Select All" from checking system apps even when displayed; synced selection counters with "Load system apps" switch; handled deleted multi-user profiles cleanly; hid non-existent file paths on unbacked apps.
- Updated translations across 15 languages; simplified Chinese labels (`中文简体` / `中文繁体`, remapping `zh-HK` to `zh-TW`); cached unchanged size computations on one-click setup; pinned Kill App Option at top of Backup Settings, defaulted "Preserve historical backups" ON, and moved Scheduled Backups under "Backup & Migration".

## v3.9.0 (2026-09-06)

### Notice: Signing Key Change

- Replaced lost signing key with a new release signature; existing users upgrading from earlier versions must uninstall and reinstall cleanly (export app settings first via "Backup itself").

### Added & Fixed

- Added "Cloud directory package name only" toggle (default ON) to avoid FTP/cloud encoding errors on CJK app names; fixed scheduled backups failing on cold start (`zstd not found` / `tar` errors), cloud restore detection in package-only mode, and crash capture completeness in exported logs.

## v3.6.7 (2026-08-27)

### Added & Fixed

- Added direct "Export to Cloud" and "Import from Cloud" flows (`migration/` folder) with SHA-256 verification, path traversal rejection, and full main + protected version support.
- Filtered out non-local cloud records from export pickers, timestamped migration archive names (`yyyyMMdd_HHmmss`), and enhanced `companion v1.2` with `--diagnose` mode, non-blocking startup prompts, clean `.bat` encoding, and fixed `vv3.6.6` banner typo.

## v3.6.6 (2026-08-25)

### Fixed & Improved

- Handled GNU `tar` exit code 1 (`file changed as we read it`) cleanly across app data and media backups when `tar -tf` & MD5 verification pass; clamped Material3 `TabRow` user index on deleting the last backup in dual/work profiles; fixed `stat` owner scanning argument splitting; enforced `restorecon -R -F` on `Android/{data,obb,media}` restores.
- Enriched crash reports with device/ABI/flavor metadata + last 300 logcat lines, bundled `system_evidence.txt` (dropbox/system logcat) inside exported log zips, timestamped log filenames, and added R8 mapping archiving task (`docs/mappings/`).

## v3.6.5 (2026-08-24)

### Added & Fixed

- Added automatic post-restore UID ownership verification/repair switch ("Fix data owner", default ON) plus a manual deep scanner under Settings for internal storage and `Android/{data,obb,media}` (safely skipping other active multi-user UIDs).
- Localized launcher name by system language (`DataBackup` vs `数据备份`); fixed v3.6.0 APK backup regression where quoting `./*.apk` prevented shell glob expansion.

## v3.6.0 (2026-08-23)

### Security & Cleanup

- Replaced double-quoted shell interpolation with strict POSIX single-quote escaping (`SymbolUtil.shellQuote`) across all root commands; rejected dangerous archive entries (`../` or leading `/`) during migration imports; added SHA-256 display & verification for migration packages; enforced HTTPS for WebDAV unless insecure mode is explicitly enabled; removed dormant `dex/` module (84 files).
- Simplified the migration export confirmation dialog actions.

## v3.5.0 (2026-08-19)

### Fixed (HyperOS)

- Fixed HyperOS data migration crashes, garbled app labels, ANRs during large migration scans/exports, and transient `0` sizes on Backup Details.

## v3.4.5 (2026-08-19)

- Repackaged release carrying the same HyperOS migration and ANR fixes as `v3.5.0`.

## v3.4.0 (2026-08-19)

### Added & Fixed

- Fixed app restore failures after major OS upgrades (e.g., HyperOS 3 -> HyperOS 4); added `tar -tf` archive integrity pre-check before restoring.

## v3.3.1 / v3.3.0 (2026-08-18)

- Rebuilt releases from the `v3.2.3` baseline with no standalone code changes.

## v3.2.3 (2026-08-18)

- Fixed backed-up version recording by reading live installed version metadata from `PackageManager` instead of stale cached records.

## v3.2.2 (2026-08-18)

### Added

- **Data Migration**: One-click `.tar.zst` migration package export (with search, user filtering, and protected version selection) and import directly into local backup storage while preserving main and protected versions.

## v3.2.1 (2026-08-17)

- Fixed WebDAV URL encoding, protected version timestamp display, size formatting, and added HyperOS guidance description to "Restore permissions".

## v3.2.0 (2026-08-17)

### Added & Fixed

- Added GAID / GSF ID device fingerprint randomization; fixed permission restore behavior so previously denied permissions remain denied.

## v3.1.8 (2026-08-15)

### Performance (HyperOS / Xiaomi Lag Fixes)

- Parallelized app details size calculation with timeouts, fixed native directory traversal null pointer crash, skipped unnecessary storage stat lookups during app scans, and removed list item placement animations to eliminate stutter.

## v3.1.7 (2026-08-15)

### Performance & Diagnostics

- Added global in-memory app icon cache with background bitmap conversion; added Settings -> Advanced -> Export Logs (`.zip`) via system SAF picker with automatic crash stack logging.

## v3.1.5 (2026-08-15)

### Added & Improved

- Added **Preserve historical backups** (with version cap slider, newest main backup + numbered shields), multi-version timestamps & badges, multi-version restore overwrite warning, `AppName_packageName` folder naming, and quick "File path" copy in App Details.
- Removed redundant zstd `--ultra` flag and disabled compression level slider for `TAR`; improved Kill App Option copy, simplified Android ID randomization dialogs, restored Setup "Restore settings" icon, and used second-precision backup timestamps (`yyyyMMddHHmmss`).

## v3.1.0 (2026-08-14)

- Added **Randomize Android ID** support to generate fresh Android IDs when restoring apps.
