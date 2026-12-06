# Changelog

This document records the changes and enhancements in this custom edition compared to upstream [XayahSuSuSu/Android-DataBackup](https://github.com/XayahSuSuSu/Android-DataBackup).

## v3.16.0 (2026-11-14)

### Added

- **Show tags in list**: Added a "Show tags in list" toggle in the filter panel (off by default); when enabled, all tags applied to an app are displayed directly in the Select Apps list item without opening each app's details page.
  - Tags match strictly by version identity (package name + user + `preserveId`), so multi-user profiles and preserved versions never cross over;
  - Backed by the complete tag association table and **unaffected by active tag filters** — all tags on an app remain visible even while filtering by a tag;
  - Filters out orphan links left behind by deleted tags; the list updates immediately after batch tagging, removing, or deleting tags;
  - Displayed as compact single-row capsule chips (up to 3 chips, with the rest collapsed into a `+N` badge); overly long tags ellipsize within individual chips and the `+N` badge is protected from squishing on narrow screens; enabling this adds one row per list item so slightly fewer apps fit per screen.
- **One-click restore**: Added an entry in "Backup & Migration": dialog to select a local or cloud backup source → one-line overwrite confirmation → guided restore page symmetrical with backup setup where Apps, Files, and System Data rows can each be fine-tuned; file restore chains automatically once app restore finishes.
  - System data restores exclusively from cloud backups (matching the backup scope) and runs selected items when tapping "Continue"; schema mismatches (missing columns or tables in the backup database) open a confirmation dialog on the guided page and never overwrite silently — only confirming overwrites, while canceling skips that item and lets other restores continue normally;
  - Clears residual selections before selecting all items prior to one-click restore so selections from a previous run never mix in.
- **One-click backup includes system data**: SMS, Call Logs, and Wi-Fi upload alongside "Continue" to the `system_data/` directory of the currently active cloud account, sharing the exact same directory structure and filenames as manual cloud backups; the "System Data" row on the guided page matches Apps/Files formatting (dedicated icon, subtitle, right arrow) so items can be selected individually and upload results are reported truthfully per item.
- **Distinguishable historical file versions (File Versioning Strategy Phase 0)**: Historical file backups previously shared the exact same shield icon with no way to tell their order. Shield icons now overlay a version number at the center (newest = Shield 1), calculated by `preserveId` rather than backup timestamp (protecting files only updates version fields while the whole group shares the same timestamp); the details page displays version timestamps, compatible with both legacy 13-digit millisecond timestamps and new 14-digit date strings. The "Protect" action now standardizes on 14-digit `yyyyMMddHHmmss` synced with cloud accounts and config files, eliminating ghost records that lack directories.
- **Restore conflict strategy parameter mapping (File Versioning Strategy Phase 0)**: Added reusable strategy enums and pure mapping functions verified with dry runs against GNU `tar` 1.35 on physical devices. Corrected a hard incompatibility discovered in testing: `--overwrite` and `--overwrite-dir` are **mutually exclusive** (passing both fails with `exit 2` and aborts extraction); also confirmed that enabling "Clean restore" causes any conflict strategy to be silently overridden. Phase 0 establishes the data model and unit tests cleanly.
- **Selectable file restore conflict strategies (File Versioning Strategy Phase 1)**: Under "Settings -> Restore settings -> Clean restore", added a conflict strategy selector (now 4 options, including the later "Ask every time"): Replace (backup overwrites device — default, consistent with prior versions), Skip (keeps device files untouched and only extracts additional files present in backup), Keep Both (packages conflicting local files into a restorable snapshot — see below). Applies across both local and cloud restore pipelines (both share the same extraction path). Independent from backup versioning strategies with separate preferences; greyed out with a "Clean restore takes priority" note when Clean Restore is enabled so strategies never appear active while silently ignored.
- **Pre-restore conflict preview & completion statistics (File Versioning Strategy Phase 2)**: Lists archive entries read-only and compares them against the target directory before extraction, showing a confirmation summary of exact counts for To Overwrite / Skip / Snapshot / Add / Clean Restore Delete / Excluded items; confirming proceeds, while canceling skips all directories in the task (prompting only once per task). Beyond "N directory(-ies) restored", the completion page also displays itemized cumulative counts and skipped directory counts. Falls back cleanly to normal extraction if archive listing fails, and reuses the listed entries for trash exclusion logging without reading the archive twice.
- **"Keep Both" upgraded to local snapshot versions (File Versioning Strategy Solution 2)**: Selecting "Keep Both" no longer renames overwritten files into loose `a.jpg.~1~` copies; instead, before extraction, **only the conflicting local files** are packed into a restorable archive with a config JSON and registered as `MediaEntity(preserveId != 0)`. File restore lists therefore display "Main Version + Shield 1/2" with selection, deletion, sequence numbers, and timestamps just like app backups.
  - Snapshots write strictly to the local backup directory and **never upload to cloud** (keeping private local files off FTP / cloud storage); after restoring from a cloud source, switch to the Local source on the Restore page to view snapshot shields, as noted in the preview dialog and setting description;
  - Generated only when the user chooses "Keep Both", Clean Restore is off, and conflicting local files actually exist; canceling the preview skips creating any snapshot; if packing fails or entries exceed 20,000 files, falls back automatically to legacy `.~1~` numbered renaming so old files are never lost;
  - Large directories log packed file counts and elapsed time in task logs; per-file snapshot UI progress bars and multi-10 GB stress tests are not included yet.
- **Interactive per-directory conflict prompt "Ask every time" (File Restore Phase 2 Batch 2)**: Added a 4th strategy "Ask every time". Whenever a directory has conflicting local files, a dialog pops up showing the conflict and addition counts for that directory, allowing an immediate choice of "Replace / Skip / Keep Both" plus an "Apply to all remaining directories" checkbox to avoid repeated prompts.
  - Prompted per **directory** because `tar` extracts archives as a stream and cannot pause mid-archive per file; this cleanly lets users apply different rules to different directories, defaulting to the previous choice;
  - Cancel = skip that directory and all remaining directories in the task without extracting anything, matching pre-restore preview cancellation semantics;
  - The chosen rule regenerates `tar` flags, recomputes itemized completion counters, and controls whether Keep Both creates a local snapshot without cross-contamination;
  - Disabled when Clean Restore is active (`ASK` degrades cleanly to `--recursive-unlink` without prompting); extracts normally without prompting if archive listing is unavailable or there are no conflicts;
  - Under extreme fallback conditions (if the decision channel fails), `ASK` safely defaults to `--skip-old-files` rather than silently overwriting local files.
- **Automatic historical backups for files (File Versioning Strategy Phase 1)**: Under "Settings -> Backup settings", added an independent "Preserve backup history (files)" toggle and "Max preserved versions (files)" slider. When enabled, backing up a directory archives the previous main backup as `dirName@<14-digit timestamp>` and keeps the new backup as the main version, showing "Main Version + Shield 1/2" in the File restore list.
  - **Off by default with a default cap of 2**, completely independent from the app history setting (which defaults ON with cap 3) so large media directories spanning tens of GBs do not silently multiply disk usage on upgrade; the app setting title was updated to "Preserve backup history (apps)" to avoid confusion;
  - Archives only when **actually re-packing**: when incremental backup hits `SKIP` due to unchanged content, nothing is archived so `.manifest` stays in place and subsequent runs remain incremental;
  - Re-creates the main directory before packing after archiving, writes `preserveId` into the archived config JSON, and inserts a new DB record (`id=0`) instead of reusing the main row's ID so directory, config, and database always remain consistent;
  - Deletes oldest versions in descending `preserveId` order when exceeding the cap; invalid cap values clamp cleanly to at least 1 so all history is never wiped out at once;
  - Cloud backups do not use incremental skipping, so every run adds a version — UI descriptions clearly warn about cloud capacity and retention limits; cloud archiving performs remote rename, config upload, main directory re-creation, and remote pruning within the same parent directory just like app backups;
  - Physical-device bug caught and fixed: service `mkdirs` previously ran before archiving, leaving `Tar.compress` without a destination directory after the old folder was renamed away; the main directory is now re-created consistently after `beforeCompress`.
- **Three-way file backup strategy selector (File Versioning Strategy Phase 2)**: Upgraded Phase 1's boolean toggle in Backup Settings into "File backup strategy": Replace (default, overwrites old backup), Skip (skips backing up the directory if a main backup already exists), and Copy (archives old backup as a historical version for versioned restore). The "Max preserved versions (files)" slider appears only when Copy is active.
  - Dialog options explain each mode and clearly distinguish the "Skip" strategy from incremental "skip packing when content is unchanged"; UI notes explicitly warn about cloud storage growth under Copy since cloud does not run incremental checks;
  - **Smooth migration**: migrated internally to the `media_backup_strategy` preference key while compatibly reading the legacy Phase 1 boolean toggle when unset (`true` → Copy) so existing users keep their setting across upgrades until saved again;
  - "Skip" exits early before creating directories, packing, or uploading, preventing empty remote directories on cloud storage; version cap pruning runs only under Copy;
  - Verified across 7 consecutive local backup rounds on physical device (Replace / Skip / Copy rounds + unchanged runs): main backup contents, archived directories, config `preserveId`, and database records stayed consistent; migration, default Replace, slider visibility, and incremental SKIP vs strategy SKIP all passed.
- **Itemized system data results on completion page**: Previously one-click backups only showed `3 / 3` on setup for SMS / Call Logs / Wi-Fi with no per-item visibility on completion. The final completion screen now adds a dedicated "System data" card listing per-item Success/Failed states, `N of M succeeded` counts, live uploading indicator while in progress, and an explicit notice when no cloud account is configured.
  - Reuses existing `@Singleton` `SystemDataCoordinator` results without altering `ProcessingServiceProxy`, Room task schemas, or backup pipelines; renders only on one-click flows (`skipSetup=true`) so ordinary backups/restores never misreport stale results;
  - Verified on physical device across three scenarios: partial cloud upload (`2 / 3` succeeded with matching files on FTP and SMS failure displayed accurately), local flow without cloud account notice, and ordinary backups hiding stale state.

### Fixed & Improved

- **Restore reading outdated app & file versions from JSON (Custom Fix)**: Updated restore scanning to refresh existing database records directly from backup `config.json` metadata (`lastBackupTime`, version, size) using deduplicated batch upserts and deletes, preserving existing `blocked` and valid cached size states, cleaning polluted legacy directory-name records before upsert, and pruning ghost file backup records whose folders no longer exist.
- **Eliminated app & file list lag and counter jitter on resume (Custom Fix)**: Disabled automatic full re-scanning inside `onResume` when lists already contain records (superseding upstream automatic `onResume` refresh), limiting automatic scanning to a single one-time load when the current source has zero entries while keeping the top refresh button instant, and batching backup-list uninstall deletions.
- **Cleaned obsolete legacy package-only main backup folders (Custom Fix)**: Safely migrates an existing legacy package-only local main directory into the labeled main folder when incremental backup is active without history preservation (so unchanged types like removed OBBs are never lost), deletes leftover legacy directories once a new main backup succeeds, and cleans empty parent folders.
- **Accurate preserved version pruning & shield ordering by creation timestamp (Custom Fix)**: Sorted preserved versions chronologically by actual `lastBackupTime` and normalized 12/13/14-digit `preserveId` fallbacks uniformly to epoch milliseconds so legacy 13-digit and new 14-digit stamps sort accurately; skipped version pruning on failed backups so good old versions are never deleted after a failure.
- **Fixed settings layout and vertical single-letter squishing (Custom Fix)**: Moved `Selectable` action buttons to a dedicated horizontal row beneath the title and subtitle, placed the `(Experimental)` badge beneath the "Clear device fingerprint" title, aligned the ownership-repair subtitle above its button consistently, and constrained animated titles so trailing info icons never crush titles vertically across non-Chinese locales.
- **Multi-language changelog support & improved rendering (Custom Fix)**: Added this full unabridged English `CHANGELOG.md` alongside the existing Chinese changelog, wired the user's selected in-app language directly to the Changelog screen with asynchronous IO loading and zero language flicker, fixed parser support for slash-combined version headers and sectionless entries, and matched bold markdown headings directly without arbitrary truncation or URL splitting.
- **Fast Arm64-only CI builds & manual workflow discipline (Custom Fix)**: Configured all GitHub Actions workflows for manual `workflow_dispatch` only, added an `Arm64Only` fast-build toggle defaulting to `true`, moved processing module `values-zh-rTW` strings into the processing module cleanly, and restored strict release lint checks after resolving `ExtraTranslation`.
- **Cloud retention pruning deleted DB rows while leaving remote directories behind**: `afterPostProcessing()` ran after `clear()` disconnected the cloud client, causing FTP `exists()` (`runCatching { ... }.isSuccess`) to return false silently, skip remote deletion, delete the DB row, and re-scan the orphaned folder back on the next run. Both file and app cleanup now open a short-lived cloud connection per task account and log cleanup failures; multi-round device verification confirmed remote folders, config `preserveId`, and database records match cleanly.
- **One-click System Data dialog selection rollback**: Tapping "Cancel" in the one-click System Data dialog now restores the snapshot taken when opening the dialog instead of keeping live checkbox edits (confirmed canceling after changing `0 / 3` → `1 / 3` restores `0 / 3`).
- **Silent skipping of System Data in one-click flows**: Because `SystemDataCoordinator` holds process-wide singleton selections, disabling all 3 items in one run previously carried `0 / 3` into subsequent one-click backups without warning; entering one-click backup or restore now resets all 3 items to selected by default while still allowing per-run adjustments on the guided page.
- **"Deselect All" leaving filtered-out items selected**: "Deselect All" previously deselected only items visible under active filters or search queries (causing uninstalled cloud apps hidden by filters to remain selected and overwrite the device during one-click restore). It now clears selections across the full table for the active operation type regardless of filters, while "Select All" and "Invert Selection" remain scoped to the visible filtered list.
- **One-click cloud restore jumping to local list when tapping Apps or Files**: Navigation from both backup and restore guided setup pages did not forward the active cloud source parameters, causing list edits to modify local records instead of the selected cloud backup. All four guided Apps/Files routes now pass source parameters cleanly.
- **Restore header counter `(N/M)` mismatching filtered source**: Restore list contents filtered by active backup source while top counts queried all sources combined; restore list app and file counts now scope to the active source (`opType + cloud + backupDir`) while honoring the "Load system apps" toggle and preserving full-database totals on backup lists.
- **Header counter vanishing when 0 items were selected**: Changed visibility to hide only when `total == 0`, keeping `(0/N)` visible after tapping Deselect All so users can clearly verify zero selection.
- **One-click restore showing `0.00 Bytes` until manually refreshing**: Confirming a backup source now runs a synchronous manifest scan for that source before auto-selecting items whenever its restore table is empty, so guided setup displays accurate sizes and app icons right away.
- **Refreshing restore list wiping existing checkboxes**: Reloading app records now inherits previous `activated` states before deleting stale records while leaving newly discovered entries unchecked; file loading continues preserving existing states.
- **One-click cloud restore failing to restore any files (`0` restored)**: Fixed two compounded bugs where file scanning was skipped whenever apps already existed for that cloud source, and `skipSetup=true` bypassed `SetCloudEntity` so file restore bound the local service; now app and file tables check emptiness independently, scope clear/select-all to the chosen source, and apply cloud parameters before service binding (also removed a duplicate import).
- **One-click cloud restore using wrong account**: Selecting a cloud source in the one-click restore dialog now syncs the global active cloud account (writing an empty string for local) so multi-account setups always connect to the chosen account.
- **Deleting local archives even when cloud upload failed**: `CloudRepository.upload()` previously deleted source archives and split chunks unconditionally; now local files are deleted only on upload success and preserved with clear logs on failure for retry/diagnosis.
- **In-app changelog swallowing callouts, comments, and tables**: Updated `parseChangelog` to skip blockquotes (`> [!warning]`), HTML/Obsidian comments, code fences, tables, and horizontal rules cleanly, adding spacing on continuation lines only between ASCII words while keeping CJK text continuous (locked by 2 unit tests).
- **New label creation skipping whitespace trimming**: `LabelsRepo.addLabel()` now trims names centrally and returns `-1L` on blank input so blank labels cannot be saved from any entry point.
- **Completion screen saying "files" instead of "directories"**: Updated Simplified Chinese, Traditional Chinese, and English completion strings for file backups/restores (including failure messages) from "files" to "directories".
- **Crash chaining from one-click app restore into file restore**: Normalized route arguments with `decodeURL().trim().ifEmptyEncodeURLWithSpace()` at the handoff so slashes, local `+`, and CJK cloud names never double-decode and crash with `IllegalArgumentException`.
- **Completion screen counting `SKIP` as succeeded and omitting skip counts**: Excluded `SKIP` directories from succeeded totals, calculated skipped counts as `total - succeeded - failed` ("N directory(-ies) skipped at your request"), and accumulated conflict preview totals only after extraction succeeds.
- **One-click cloud backup sending files to local storage when all apps were deselected**: Forwarded account and remote path arguments into the file backup processing graph (including `skipSetup` chaining) so files upload to the selected cloud destination even if zero apps are selected.
- **"Keep Both" missing old files when exceeding 20,000 entries**: Instead of packing only the first 20,000 entries and overwriting the rest, exceeding the 20,000 threshold now downgrades the whole directory cleanly to `tar --backup=numbered` so zero files are lost.
- **Old main backup lost when Copy strategy fails during compression or upload**: Added `ArchiveRollback` so failed Copy backups automatically restore the archived folder back to the main path along with its JSON config and database row.
- **Cloud archives preserved after upload failure wiped by `clear()`**: Moved retained failed archives out of the cloud staging directory into the app-private `failed_uploads` directory where task cleanup cannot delete them.
- **Batch of state and consistency fixes**: Stopped deleting DB rows when directory removal fails (local/cloud × files/apps); linked Ask-every-time cancellation bidirectionally with preview cancellation, added a 5-minute decision timeout using `complete` rather than `cancel`; validated config JSON writes; read conflict strategies once per task; stopped excluding system apps from Restore "Select All"; added missing `resetRestoreState()` at the end of one-click restore.
- **Batch of URL encoding, timestamp, and changelog parser consistency fixes**: Made `decodeURL` idempotent and percent-encoded spaces in `encodeURL` to eliminate `+` misinterpretation; rolled colliding `preserveId` timestamps cleanly by calendar seconds using `Locale.US`; improved mixed-script line continuation and multi-line comment skipping in `parseChangelog`; moved `cd` inside `finally` when archiving by file list.
- **Ghost history version left in restore list after Copy rollback**: Because newly archived rows inserted with `id = 0` did not back-fill the generated Room ID in memory, rollback deletion by `id = 0` was a no-op; rollback now queries the matching entity by business key (`opType`, `preserveId`, name, compression type, cloud, backupDir) without touching the main version and logs cleanly if already absent.
- **Falsely reporting backup success when `tar` exits 0 without producing an archive**: Verified on both backup and upload paths that the output archive file actually exists and is non-empty, treating missing/0-byte archives as failures and triggering rollback when using Copy.
- **Completed missing Traditional Chinese strings**: Added missing Traditional Chinese translations for "Show version name in list" and "Show package name in list" so they no longer fall back to English.
- **Deduplicated tag-link Room Flows**: Added `distinctUntilChanged()` and moved emissions onto the default dispatcher across list, filter sheet, and details subscriptions so unrelated DB writes no longer trigger redundant list refreshes.
- **Skipped reading tags when "Show tags in list" is off**: Avoids reading tag cross-references or occupying the main thread when disabled, and gracefully falls back to hiding tags if tag loading fails without breaking app list rendering.
- **Added concurrency guards and exception handling to one-click actions**: Shows explicit feedback when another task is already active and reports Room failures instead of failing silently.

## v3.15.2 (2026-10-19)

### Fixed

- **Three-line app list layout (App Name / Version / Package Name)**: Showing the version number previously squeezed three items onto a single row, causing the app name to truncate to `...` on narrow screens or larger font sizes (e.g. `155.0.8059.79 (805907904)`).
  - Row 1 displays App Name, Row 2 displays Version (`versionName` + `versionCode` in smaller text), and Row 3 displays Package Name so none competes for horizontal width;
  - Preserves both toggles: disabling Package Name leaves 2 rows, and disabling Version displays App Name + Package Name in 2 rows just like before;
  - Increases row height from ~72dp to ~92dp (showing 2–3 fewer apps per screen) in exchange for full readability of all three fields.

> `v3.15.1` previously received a git tag and release, then was merged directly into this release during layout iterations rather than shipped separately.

## v3.15.1 (Unreleased — merged into v3.15.2)

- Previously tagged and released internally during layout iterations (`single row -> three rows`); all changes are folded into `v3.15.2`.

## v3.15.0 (2026-10-17)

### Added

- **Batch app tagging**: Added three actions to the app list "For selected" menu — Add existing tag, Create & apply new tag, and Batch remove tags — replacing per-app editing in details pages.
  - Operates on the **full globally selected set** rather than only filter-visible items, matching the top selection counter;
  - Keeps all three menu items permanently visible (showing guidance instead of hiding options when no tags exist yet);
  - Wraps writes in a single transaction so mid-way failures never leave partial tag associations.
- **Persistent sort preferences**: Saves sort criterion and ascending/descending order separately for Apps and Files across process restarts, instead of `resetTransientState` resetting back to A–Z ascending every visit.
- **List toggles for package name & version number**: Added two switches in the filter panel (package name ON by default, version OFF by default); enabling both formats the subtitle as `com.databackup.version · 3.15.0 (3615124)`, and disabling both omits the subtitle row cleanly (preferences apply immediately outside `Filters`).
- **Split version rows on Details page**: Split "Version" into "Version name" (`versionName`, e.g. `5.5`) and "Version code" (`versionCode`, e.g. `55`) to distinguish same-name builds accurately.
- **FAT32 destination partition pre-check**: Checks destination filesystem type before backing up and skips data types over 6 GiB on FAT32 with an explicit message instead of writing for minutes before hitting `Write error : cannot write block : File too large` (exit 70) and deleting the truncated archive as corrupted.
  - Uses a **6 GiB source-data threshold** rather than 4 GiB output to avoid falsely blocking compressible ~5 GB sources that pack below 4 GB, while `isTooLargeError` catches actual overflow failures;
  - Resolves filesystem mounts via `/mnt/media_rw/<VOL>` instead of `/storage/<VOL>` FUSE mounts;
  - Uses localized string resources (avoiding raw English error dumps in localized UI) and logs an explicit note when size estimation is missing.

### Fixed

- **Batch tagging missing filtered-out selected apps**: Previously selecting 5 apps and filtering down to 3 tagged only those 3 and silently skipped the other 2.
- **App list not refreshing immediately after tagging**: Tag filters previously mapped only filter conditions without observing the association table, requiring a manual filter toggle to see updated tags.
- **Deleting tags leaving orphan cross-reference records**: Now cascades deletion across app and file tag associations and shows a confirmation warning that the tag will be removed from both apps and files.
- **Filter panel unable to scroll when many tags exist**: Large tag lists pushed sort/radio controls off-screen; switched the sheet to full-height scrollable layout on Apps (while keeping half-expanded height on Files with only two sort options).
- **Completion screen stuck showing "Screen will turn off in N seconds"**: Short tasks finishing within 3 seconds (common under incremental `SKIP`) canceled the countdown coroutine while clearing only the count and leaving the indefinite snackbar visible.
- **Stale countdown triggering immediate screen-off when auto-off is disabled**: Canceling a prior task mid-countdown left a non-zero timer value that falsely triggered screen-off on the next run.
- **Bare parentheses in app subtitles**: When `versionName` was empty (common on restore scans without APK info), formatting produced `(55)`; now renders the version code cleanly on its own.

## v3.14.0 (2026-10-05)

### Added

- **Incremental backups: skip re-packing unchanged data**: Computes a source manifest hash (path, size, mtime — without reading file contents) before each backup and compares it against the `.manifest` written alongside the previous archive:
  - **Entirely unchanged → skips that type directly (`SKIP`)** instead of re-compressing hundreds of MBs to tens of GBs every run (major CPU and thermal savings on directories like WeChat with tens of thousands of small files);
  - **Only changed types re-pack**: Modifying user data allows unchanged types (`APK` / `user_de`) to **inherit archives directly** from the preserved version created when archiving history;
  - Compares compression level, thread count, and exclusions too — changing any parameter invalidates incremental reuse and triggers a full pack cleanly;
  - Treats incomplete reads (such as unreadable subdirectories) as "changed", preferring safe re-packing over ever missing modified files;
  - **Cloud backups excluded from incremental skipping**: Because cloud backups stage locally before upload, leftover staging files could trigger `SKIP` and leave a remote type missing; cloud always performs full backups while local backups get incremental speedups.
- **Per-version Backup Notes**: Added a "Note" row on App Details where users can save a free-text note shown directly beneath the app name in lists (e.g., "Clean starter setup — do not overwrite", "Configured with account") and editable anytime.
  - Stored per **version** (package + user + `preserveId` + location) so main, preserved, local, and cloud copies each carry independent notes;
  - Complements tags (`LabelEntity`): tags group multiple apps, while notes describe a specific backup version;
  - List **search box also matches notes** so users can locate backups by remembered notes;
  - Added Room `AppNoteEntity` table (DB v8 → v9 → v10 primary-key expansion via `ManualMigrations.MIGRATION_9_10`, affecting no existing user data).
- **Companion `.manifest` alongside each archive**: Records source manifest hashes and compression parameters using the same protection and cleanup lifecycle with negligible space overhead.

### Fixed

- **Cloud restore list turning empty after Reload until re-backing up**: Reload deleted polluted DB entries immediately but relied on `ExistingWorkPolicy.KEEP` background workers that silently ignored new runs if a prior worker had stalled/failed; now inserts the cleaned `PackageEntity` directly right after deleting the polluted record (verified restoring all 9 cloud entries immediately instead of wiping to 0).
- **`USER_DE` / `DATA` / `OBB` / `MEDIA` never pre-selected on Reload**: Reload loops had 8 lines setting `dataStates.xxxState = Selected` on a discarded local variable instead of `packageEntity.dataStates`; fixed both local and cloud reload paths so selection states accurately reflect existing archives.
- **Emptied data types disappearing from main backups**: When previously backed-up data (such as OBB) was later cleared on-device and "Preserve backup history" archived the previous main backup, the new main backup lost that type; `keepPreviousArchive` now carries over the previous archive so main backups stay complete.
- **Leftover half-copied files when archive reuse failed**: Cleans partially copied destination files on reuse failure so invalid un-manifested archives are never left behind.
- **Eliminated duplicate directory hashing scans before backup**: Reuses one source scan across archive-decision, skip-decision, and reuse paths instead of hashing large directories like WeChat twice.
- **Corrected misleading comments and documented prerequisites**: Documented that Android `/sdcard` FUSE forbids hard links (so `tryReuse` falls back to `cp` while still saving compression CPU/heat) and that `computeSourceHash` relies on shell `pipefail` to detect unreadable directory branches.

## v3.13.4 (2026-10-04)

### Fixed

- **Included `.pending-*` alongside `.trashed-*` using AOSP's canonical pattern**: Android's `MediaProvider/FileUtils.PATTERN_EXPIRES_FILE` regex (`(?i)^\.(pending|trashed)-(\d+)-([^/]+)$`) matches both `.trashed-` and 7-day `.pending-` files case-insensitively; unified all four code paths (app media / file media × backup / restore) onto the shared `TrashedFilePatterns` constant so nothing slips through.
- **Logged exact skipped filenames alongside total count**: Replaced generic pattern logs with up to 5 sample skipped filenames and the total hit count (scanning source dirs on backup and archive listings on restore, omitting output when count is 0).
- **Added missing exclusion logs on file media paths**: Aligned file media exclusion logging with app data logging so users can verify skipped entries.

## v3.13.3 (2026-09-22)

### Fixed

- **Excluded Android / ColorOS `.trashed-*` gallery files from backup and restore**: Deleted photos remain on disk for 30 days renamed as `.trashed-<expiry>-<name>` (`is_trashed=1`); restoring them caused `MediaScanner` to hide them from albums and purge them on expiry. Both backup and restore now exclude `.trashed-*` (verified on OnePlus 15: directory entries dropped from 11 to 7 while keeping every normal photo intact).
  - Recovering already-archived trashed photos: strip the `.trashed-<digits>-` prefix from filenames or restore from the gallery's Recently Deleted folder;
  - If photos appear missing after restore, also verify whether "Settings -> Clean restore" is enabled, as it clears target directories before extracting.

## v3.13.2 (2026-09-20)

### Fixed

- **Cloud backups showing `0.00 Bytes` on File restore setup**: `medium/restore/Setup.kt` previously dispatched `UpdateFiles` before `SetCloudEntity`, querying local instead of cloud records; aligned the dispatch order with App restore setup (`SetCloudEntity` first, then `UpdateFiles`).
- **Cloud Files list staying completely empty**: `WorkManagerInitializer.loadFileBackups` ignored its `cloudName` parameter and always passed `null` to `buildRequest(null)`, forcing `FilesRepo.load()` to scan local storage only; passing `cloudName` fixes cloud file discovery cleanly.
- **System Data "Restore from cloud" failing silently on accounts without backups**: Cloud account picker now probes each account and disables/labels accounts lacking a `system_data/` backup ("No backup under this account") rather than letting users tap through to a generic error.
- **Single unreadable entry marking an entire `tar` backup red**: Backup of `DCIM` hit `tar: DCIM/.tmfs: Cannot open: Permission denied` (exit 2) and marked a complete 25 GiB archive as failed even though `tar -tf` succeeded; now delegates verdict on both app and media paths to `tar -tf` archive verification while still catching genuine write failures such as disk full (re-verified on the reporter's device with `DCIM` finishing 1/1 green).

## v3.13.1 (2026-09-20)

### Fixed

- **Filtered `.md5` checksum files out of Reload directory walks**: Stopped Reload from attempting to parse `.tar.zst.md5` as archive extensions, cutting sample log spam from 445 lines to 274, reducing `Failed to parse compression type` errors from 36 to 0, and counting 46 real archives instead of 83 mixed paths.
- **Reload UI getting stuck loading after exceptions**: Wrapped reload loading state management in `try/finally` so errors always reset `isLoading`.
- **Hardcoded English `current` on Reload screen**: Replaced hardcoded `current` with localized `reload_version_current` string resources across languages.

### Improved

- **Clarified Compression Level / Compression Threads summaries**: Appended clarifying text across 19 languages noting that disabling the switch only collapses the slider while keeping the active value (defaults 1 and 2), and removed redundant `(e.g. 2)` examples.

## v3.13.0 (2026-09-18)

### Added

- **Split cloud uploads**: Added Backup Settings -> "Cloud split size" (`Off`, `1 GB`, `2 GB`, `4 GB`, off by default) splitting oversized cloud uploads into `<archive>.part.aaa/.aab...` chunks across App backups, File backups, and Migration exports to bypass single-file limits on hosts like WebDAV; restore/import reassembles chunks in sequence with full `.md5` verification while leaving **local backups single-file and untouched**.
- **Large archive reminder**: Logs a once-per-task warning with actual size when uploading cloud archives larger than 10 GB while splitting is disabled.
- **In-app Changelog screen**: Accessible from the home top-bar version badge and "Settings -> About -> Changelog", rendering current and past releases offline from bundled `CHANGELOG.md` instead of opening a browser.

### Improved

- **Defaulted "Restore permissions" OFF on HyperOS**: On HyperOS, permission restoration grants all permissions unconditionally rather than matching snapshot states, so it now defaults off for the OS to manage while respecting explicit user toggles.
- **Reorganized Backup Settings layout**: Moved "Cloud split size" beneath "Kill app options" and turned "Compression level" and "Compression threads" into collapsible toggles (expanded by default, preserving level 1 and threads 2 defaults).

### Fixed

- **User data skipped when restoring split cloud backups**: Existence checks previously looked only for monolithic archives (`Failed to connect to cloud or file not exist`); updated checks to accept either a full archive or `.part.*` chunks.
- **Corrupted merged archives when reassembling split parts**: Shell redirection `sh -c "cat ... > ..."` captured appended sentinel output into the output file (producing 121-byte corrupted files from 1.73 GB splits); replaced with streaming binary concatenation and exact total-length verification.

## v3.12.1 (2026-09-15)

### Fixed

- **Main thread saturated by foreground notification updates during app scans**: Updating foreground progress per app triggered 291 synchronous Binder IPC calls on the main thread in 0.79 seconds across just 47 apps (5x overhead, causing ANRs with 100+ apps); throttled updates to 250 ms intervals (always emitting first and last), reducing updates from 291 down to 6.
- **Background worker crashes on `ForegroundServiceStartNotAllowedException`**: On Android 12+, `startForegroundService()` throws when launched in background, failing `AppsLoadWorker` and blocking restore loading; wrapped 7 call sites with `setForegroundSafely` so notification failures never abort background loads.

### Optimized

- **Process-level cache for permission definitions**: Cached `getPermissionInfo` and `permissionToOpCode` lookups per process instead of repeating `N × M` cross-process IPC calls across apps.
- **Reused `SsaidUtil` per `userId`**: Reused persistent singleton instances instead of leaking unclosed `HandlerThread` instances and re-parsing the SSAID file on every query.
- **Reused `Gson` singleton in Room `Converters`**: Eliminated per-row/per-column `GsonBuilder().create()` and `TypeToken` allocations on large columns such as permissions (~1,385 B/row).

### Engineering

- Added 7 unit tests for `ForegroundProgressThrottler` (first/throttled/last/zero-based end/empty range/full run) and enabled `library.test` on `core:util`.
- Added diagnostic tools `build/analyze_notify.py` and `build/perf_probe.sh` for notification rate and primitive timing benchmarks.

## v3.12.0 (2026-09-14)

### Added

- **System Data backup & restore**: Added a new `feature/main/system` module and "System Data" quick-action entry on home for backing up and restoring core system databases:
  - **SMS / MMS**: `/data/data/com.android.providers.telephony/databases/mmssms.db`
  - **Call Logs**: `/data/data/com.android.providers.contacts/databases/calllog.db`
  - **Wi-Fi Networks**: `WifiConfigStore.xml` (`apexdata` on Android 11+, falling back to `/data/misc/wifi` on older versions)
- **Local & Cloud dual paths**: Supports saving to user-picked local locations (SAF) or uploading to `<remote>/system_data/` using distinct real filenames on cloud to prevent collisions.
- **Pre-restore database schema compatibility check**: Compares tables and columns between the local database and backup database before overwriting, prompting users on schema differences across OEMs (e.g., OnePlus `oplus_*` / `rcs_*` vs Xiaomi `miui_*`) to prevent broken telephony queries.

### Security

- Explicitly warns that backed-up Wi-Fi configs store plaintext passwords and scrubs credential-bearing commands from exported logs (0 leaks verified).
- Dynamically inspects and preserves file owner UID, mode, and SELinux labels on restore rather than hardcoding UIDs (verified on both `u0_a72` phone and `u0_a73` tablet targets).

### Fixed

- **Schema check missing absent tables**: Early checks only compared columns of matching tables, silently allowing mismatched DBs (such as restoring call logs over `mmssms.db` lacking `sms`/`threads` tables); missing entire tables are now flagged properly.

### Improved

- **"Advanced -> History" row alignment**: Removed its leading icon, refined Chinese title to "历史记录", and added its missing subtitle so row height matches neighboring settings cleanly.

### Engineering

- Extracted shared `SystemDataUtil.stageToCache` / `restoreFromStaged` helpers so local and cloud paths share identical staging/restore logic.
- Replaced `CloudRepository.download` inside system data restore with app-owned staging directories (plus explicit `chown` fallback for legacy root-owned folders) to avoid `EACCES` permission errors.
- Wrapped all cloud network operations in `withIOContext` to eliminate `NetworkOnMainThreadException`.

## v3.11.0 (2026-09-13)

### Fixed

- **Cloud export misreporting success as failure**: Ignored minor local temp cleanup errors (logging only) once cloud upload succeeds so users don't retry and overwrite or duplicate uploads.
- **Missing integrity verification on WebDAV uploads**: Added remote `getcontentlength` size comparison after WebDAV uploads (skipping cleanly if server omits the header) so truncated uploads aren't treated as complete before deleting local temp files.
- **Leftover partial archives on failed uploads**: Cleans incomplete remote uploads across FTP, SFTP, SMB, and WebDAV whenever transfers fail or sizes mismatch.
- **Export page ANR on large backup folders**: Moved large directory scanning from main thread to IO dispatcher.
- **Screen rotation canceling migration exports**: Anchored export coroutines in `viewModelScope` so orientation changes never interrupt packing or uploads.
- **Legacy package-only backups reporting "Directory not found"**: Export now detects both `AppName_packageName` and legacy pure-package directory formats.

### Added

- **Dedicated cloud migration success message**: Displays "Migration package uploaded to cloud" rather than reusing the local file export wording (localized across 18 languages).

### Improved

- **Four-stage export telemetry**: Reports live progress, byte counts, speeds, and elapsed durations across Verify / Pack / Hash / Upload phases.
- **300 ms upload progress throttling**: Prevents progress bar jitter and tens of thousands of UI updates from 256 KB WebDAV callbacks on multi-GB uploads.
- **Double-tap guard**: Prevents launching duplicate cloud export tasks on rapid taps.

## v3.10.5 (2026-09-12)

### Fixed

- **Cloud backup crash on `archiveMainBackup`**: Archiving when "Cloud directory package name only" toggled between versions caused cross-parent rename crashes (`IOException`); updated both base and cloud overrides to archive strictly within the existing directory's own parent folder.
- **Cloud delete failing silently when directory setting changed**: Resolved the actual existing directory (labeled or package-only) before deleting remote backups, keeping the database row and logging on failure rather than creating phantom cloud backups.
- **Local delete directory resolution**: Aligned local deletion to resolve the real directory before deleting.
- **App Details "File path" mismatch**: Fixed details file path resolution to probe the real existing local or remote directory instead of assuming `AppName_packageName`.
- **Bidirectional "Protect / Unprotect"**: Turned one-way backup protection into a reversible toggle (refusing unprotect cleanly if an unprotected main version already exists so no data is overwritten).
- **Leftover empty app folders after deleting backups**: Removes empty parent app folders immediately on version deletion and cleans historic empty folders during scans without touching remaining versions.

### Engineering

- Extracted `PackageEntity.resolveArchivesRelativeDir(pkgOnly)` and `preserveArchiveRelativeDir()` backed by 13 JVM unit tests (7 directory resolution + 5 size stats + 1 existing).
- Audited all `archivesRelativeDir` / `legacyArchivesRelativeDir` call sites across the codebase (catching 4 out of 5 inconsistent consumers).
- Documented verification checklist for `open`/`override` refactors so subclass overrides are never missed.

## v3.10.1 (2026-09-11)

### Fixed

- **Inflated "Apps" size totals on backup**: Selecting only `APK` previously added sizes of unchecked User/App data types (e.g. reporting 207 MB as 552 MB); totals now count only selected data types.
- **Restores also over-counting missing archive types**: Excluded absent data types from Restore list and setup totals, backed by 5 JVM unit tests.

## v3.10.0 (2026-09-11)

### Fixed

- Fixed top filter controls and user profile switcher breaking after returning between dual list screens.
- Stopped batch "Select All" and one-click backup from selecting system apps automatically ("Load system apps" now controls visibility only, while individual system apps can still be checked manually).
- Synced top `selected / total` counters with "Load system apps" so turning it off counts third-party apps only.
- Handled removed multi-user profiles cleanly: Restore lists label missing profiles as `User (Deleted)`, target pickers show only live users, and stale backup selections are cleared automatically.
- Stopped displaying non-existent "File path" entries for apps that have never been backed up.

### Other

- Completed translations across 15 languages; renamed Chinese options to "中文简体 / 中文繁体" and remapped legacy `zh-HK` selections to `zh-TW`.
- Cached unchanged size totals on one-click backup setup and refined spinner stroke weight/rounded caps.
- Moved Kill App Option to the top of Backup Settings, defaulted "Preserve backup history" ON for fresh installs, and moved Scheduled Backups into "Backup & Migration".

## v3.9.0 (2026-09-06)

### Notice: Signing Key Change

- Replaced lost signing key with a new signing certificate; **existing users must uninstall before installing cleanly** (use in-app "Backup itself" beforehand to preserve backup metadata and cloud accounts).

### Added

- Added **"Cloud directory package name only"** toggle (default ON) to avoid garbled CJK directory names and upload failures on FTP/cloud servers.

### Fixed

- Fixed scheduled backups failing on cold start due to uninitialized binary environment (`zstd not found` / invalid `tar` flags).
- Fixed cloud restore list failing to recognize backups under package-only folder mode.
- Hardened crash reporting completeness and bundled system crash artifacts in exported logs.

## v3.6.7 (2026-08-27)

### Added: Cloud Support for Data Migration

- **Export to Cloud**: Added "Export to Cloud" button uploading migration archives directly into remote `migration/` folders across WebDAV, FTP, SMB, and SFTP without PC transfer.
- **Import from Cloud**: Added "Import from Cloud" listing remote `migration/` archives for direct download and import with identical SHA-256 verification, dangerous-path rejection, and preserved-version retention.
- Unified preserved-version packing and parsing identically across local and cloud migration archives.

### Fixed

- **Export failures (`tar: Cannot stat`)**: Restricted export pickers strictly to local backup records (excluding cloud restore DB rows) and pre-checked directory existence with clear diagnostics.
- **Human-readable migration filenames**: Updated archive naming from epoch millis (`DataBackup_migration_<ms>.tar.zst`) to readable timestamps (`DataBackup_migration_<yyyyMMdd_HHmmss>.tar.zst`) on both local and cloud exports.

### Companion Tool (`companion v1.2`)

- **Added `--diagnose` mode**: One-click diagnostic archive collecting environment details, FTP status, backup inventory, config JSON validity, `.md5` pairings, 0-byte checks, and cloud migration lists alongside mobile exported logs.
- Fixed 1–3s startup input delay in `.bat` launcher by deferring online update checks until after user input.
- Fixed Windows `cmd` UTF-8 `.bat` parsing errors by converting batch comments to English.
- Fixed double-v banner version display (`vv3.6.6` → `v3.6.6`).

## v3.6.6 (2026-08-25)

### Fixed

- **Large app backups no longer fail on background writes**: Handled GNU `tar` exit code 1 (`file changed as we read it`, common when apps rebuild caches during packing) as valid across both app data (`USER`/`USER_DE`/`DATA`/`OBB`/`MEDIA`) and media backups whenever `tar -tf` structure and MD5 checks pass.
- **Crash when deleting the last backup in a secondary/work profile**: Clamped Material3 `TabRow` user tab index both in `ListDataRepo` and UI layers when deleting the final app under profiles like user 999.
- **"Check and fix now" ownership scan failing**: Fixed space-splitting of `stat` format strings that misreported directories and failed repairs.
- **Hardened external storage SELinux labeling**: Unconditionally ran `restorecon -R -F` when restoring `Android/{data,obb,media}` so leftover directories pre-created by `MediaProvider` without category labels cannot linger.

### Improved (Logging & Diagnostics)

- **Enhanced crash reports**: Added `versionCode`, flavor, OS version string, manufacturer, and trailing 300 in-process logcat lines to crash headers.
- **Added `system_evidence.txt` to exported log zips**: Captures system logcat tail and recent dropbox crash/ANR entries via root for post-restore target app crash analysis without `adb logcat`.
- **Timestamped log filenames**: Switched from `log_<millis>.txt` to `log_20260825_144401.txt` for instant identification.
- **R8 mapping archiving task**: Added Gradle task archiving release ProGuard mappings locally under `docs/mappings/` for obfuscated crash retracing.

## v3.6.5 (2026-08-24)

### Added: Fix Data Ownership

- **Added "Fix data owner" toggle in Restore Settings** (default ON): Automatically verifies restored app data UIDs and fixes stale pre-uninstall ownership across files so games never fail with unwritable directory errors (e.g. UE4 update error `556793857`).
- **Added "Data repair" section with manual "Check and fix now" action**: Deeply scans all app internal and `Android/{data,obb,media}` directories to repair nested UID mismatches while safely skipping directories owned by other active multi-user profiles.

### Other

- Localized launcher app title by system language ("数据备份" on Chinese locales, "DataBackup" otherwise).
- **Fixed APK backup failure regression**: Removed over-quoting around `./*.apk` introduced in `v3.6.0` security hardening so shell glob expansion works for APK packing again.

## v3.6.0 (2026-08-23)

### Security Hardening

- **Eliminated root shell command injection risks**: Replaced double-quoted shell path concatenation with strict POSIX single-quote escaping (`SymbolUtil.shellQuote`) across all backup, restore, permission, SELinux, and directory root commands.
- **Migration import path-traversal guard**: Rejects entire migration packages if any tar entry contains dangerous paths such as `../` or leading `/`.
- **Migration package integrity verification**: Displays copyable SHA-256 checksums upon export, verifies pasted checksums strictly on import, and logs local export history for cross-checking.
- **Enforced HTTPS for WebDAV**: Blocks plaintext HTTP unless "Allow insecure connections" is explicitly enabled.
- **Removed dormant `dex/` module**: Removed unused 84 legacy files to reduce repository bloat.

### Other

- Streamlined the export safety reminder dialog buttons ("Got it / Continue export") to start export right away on confirmation.

## v3.5.0 (2026-08-19)

### Fixed (HyperOS)

- Fixed HyperOS data migration crashes and garbled app labels.
- Fixed main-thread ANRs when scanning, exporting, or importing large migration datasets.
- Fixed Backup Details sizes intermittently flashing as `0`.

## v3.4.5 (2026-08-19)

- Repackaged release carrying the exact HyperOS migration and ANR fixes from `v3.5.0`.

## v3.4.0 (2026-08-19)

### Fixed

- Fixed app restore failures after major OS upgrades (such as HyperOS 3 → ported HyperOS 4).

### Added

- Added backup archive integrity pre-check (`tar -tf` structure verification) prior to restoring.

## v3.3.1 / v3.3.0 (2026-08-18)

- Rebuilt releases from the `v3.2.3` baseline with no standalone code changes.

## v3.2.3 (2026-08-18)

- Fixed backed-up version recording by reading live installed version metadata from `PackageManager` instead of stale cached records.

## v3.2.2 (2026-08-18)

### Added

- **Data Migration**: One-click packaging and import for switching devices:
  - Export: select backed-up apps (with search, profile filter, and expandable protected-version checkboxes) and pack into a `.tar.zst` migration archive;
  - Import: select a migration archive to inspect contents, unpack straight into local backup storage, and refresh the restore list automatically;
  - Preserves both main backups and protected historical versions intact across export and import.

## v3.2.1 (2026-08-17)

- Fixed WebDAV URL encoding.
- Fixed preserved version timestamp display.
- Fixed backup size display.
- Added guidance subtitle to "Restore permissions" toggle (recommending OFF on HyperOS).

## v3.2.0 (2026-08-17)

### Added

- Added Clear Device Fingerprint: GAID / GSF ID randomization.

### Fixed

- Fixed permission restore behavior so previously denied permissions stay denied.

## v3.1.8 (2026-08-15)

### Performance Optimization (HyperOS / Xiaomi Lag Fixes)

- Parallelized app details size calculation with timeouts so it never gets stuck "Calculating".
- Fixed native null-pointer hazard when traversing large directories.
- Skipped unnecessary storage stat lookups when scanning local apps to eliminate scan stutter.
- Removed list item placement animations to reduce refresh lag.

## v3.1.7 (2026-08-15)

### Performance Optimization

- Added global in-memory app icon cache and moved bitmap decoding off the main thread for smoother list scrolling.

### Log Export

- Added Settings -> Advanced -> Export logs via system file picker.
- Packages recent application logs into a `.zip` archive.
- Writes uncaught app crash stack traces directly into logs for post-crash export and analysis.

## v3.1.5 (2026-08-15)

### Added

- **Preserve backup history**: Toggle + max preserved versions slider; latest backup stays normal while older versions become protected with numbered shields.
- **Multi-version badges**: Restore list shows backup timestamp + numbered shield icons to tell versions apart at a glance.
- **Multi-version overwrite warning**: Prompts when multiple versions of the same app are selected for restore together.
- **App names in backup directories**: Changed folder naming to `AppName_packageName` for easy recognition in file managers.

### Improved & Fixed

- Compression level improvements: removed redundant zstd `--ultra` flag and disabled compression level slider when `TAR` is selected.
- Updated "Kill app options" wording to be clearly descriptive.
- Refined "Randomize Android ID" dialog and removed unnecessary confirmation dialog for "Restore Android ID".
- Fixed mismatched timestamps and shield indices on multi-version restore lists.
- Added icon to the "Restore settings" entry on Setup.
- Added one-tap "File path" copy on App Details.
- Switched backup directory preserve IDs to second-precision timestamps to avoid collisions within the same minute.

## v3.1.0 (2026-08-14)

- Added **Randomize Android ID** support to generate fresh Android IDs when restoring apps.
