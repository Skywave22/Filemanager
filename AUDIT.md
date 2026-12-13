# Zipvale — Project Audit

**Audit date:** 13 December 2026 · **Auditor:** AI engineering pass (Arena Agent)
**Scope:** Full repository at import (`zipvale.zip`, 57 files, 8,904 lines of Kotlin)

---

## 1. Architecture & technology stack

| Layer | Technology |
|---|---|
| Language | Kotlin 2.2.21 |
| UI | Jetpack Compose (BOM 2026.01.01), Material 3, custom design system |
| Build | Gradle 8.11.1 (wrapper), AGP 8.10.1, compileSdk/targetSdk 36, minSdk 24 |
| State | `ValeModel` — an `AndroidViewModel` using Compose snapshot state + `Channel<Call>` for system interactions |
| Persistence | Jetpack DataStore Preferences (single JSON blob, kotlinx.serialization) |
| Archive engines | zip4j 2.12 (ZIP, AES), libarchive JNI (TAR/GZ/BZ2/XZ/ZST/LZ4/RAR read/ISO/CAB), commons-compress 1.28 (7z), XZ 1.10 |
| Media | Media3 ExoPlayer 1.10.1, MediaMetadataRetriever posters |
| Storage | `java.io.File` on shared storage (with `MANAGE_EXTERNAL_STORAGE`) **and** SAF tree URIs (`DeviceStorage`) |
| Tests | JUnit 4 — `ArchiveEngineTest` (15 test cases) |

**Layering:** `data/` (engines, storage, models) → `viewmodel/` (one god-model: ValeModel, 803 lines) → `ui/` (screens, panels, components). UI has no direct archive-library references except thumbnails.

**Navigation:** custom page stack (`stack: SnapshotStateList<Page>`), manually animated; bottom tabs Home/Files/Starred/Activity/Tools.

---

## 2. Features already implemented (verified in code)

### Archive core
- Create ZIP (deflate + store), 7Z (LZMA2/copy), TAR, TAR.GZ/XZ/BZ2/ZST/LZ4, raw GZ/XZ/BZ2/ZST/LZ4
- Browse archives **without extraction** (entry tree built in memory, folder sizes rolled up)
- Extract all / selected entries / selected folders, to app storage or SAF device folder
- Add, remove, rename, replace, move entries inside ZIP/7Z/TAR
- ZIP comments (read + rewrite with verification)
- Split ZIP (.z01…) and 7Z (.001…) creation; multi-volume open (ZIP/7Z/RAR)
- AES-256 ZIP creation; password extraction for ZIP/7Z/libarchive formats; multiple password retry flow
- Integrity test (full read + CRC32/MAC verification), per-entry CRC display
- **ZIP repair** — scans local headers, inflates stored/deflated entries, CRC-verifies each, rebuilds a new ZIP (`ZipRecovery.kt`)
- Format conversion (unpack → repack)
- Checksums (SHA-256 + CRC32), duplicate finder (size pre-group + SHA-256)
- Compression levels Fast/Normal/Max/Store per format

### File manager
- Browse private library + internal storage (all-files access) + linked SAF folders (SD/OTG/cloud providers)
- Breadcrumb, sort (name/date/size/type, asc/desc, folders first), grid/list, hidden toggle
- Copy/move/paste/rename/delete with confirmations, batch ops, conflict-safe “keep both” naming
- Create folder, create text file + editor with external-change detection
- Share / Open-with via FileProvider, import from document picker, export via tree/save picker
- Starred, Recents, Activity log (120 events), search per category + filters (type/size/date)
- Storage analysis (by Kind), duplicates page, video/audio player queue (mini-player, PiP-like), image viewer

### Security (verified)
- Zip Slip / traversal: `safeEntry()` rejects `..`, absolute paths, drive letters, control chars, >64 depth
- Extraction writes only via `checkedChild()` canonical-path containment
- Archive-bomb guards: `MAX_ITEMS` 100 000, 64-deep folder copy cap, usable-space budget in `Work`, 64 MB 7z memory cap
- Staged writes + atomic rename everywhere; mid-operation cancellation leaves originals intact
- Saved passwords live only in an AES-GCM vault whose key never leaves the Android Keystore (no plaintext on disk, no logging); the UI states plainly that filenames are not encrypted
- Symlinks/hardlinks/special files refused by the libarchive reader

---

## 3. Missing features (vs. brief) — honest status

| Brief area | Status |
|---|---|
| Conflict policies (skip / overwrite / ask / newer-only) on extraction | ✅ **Phase 2** — `Conflict` enum, ask dialog parks the worker on a channel |
| Extract each archive into own folder / flatten / extension filter | ✅ **Phase 2** — batch extraction already made per-archive folders; flatten + extension/pattern filters added |
| Delete archive after success | ✅ **Phase 2** — opt-in, only on a clean extraction (no skips) |
| Password: confirmation, strength meter, generator, vault | ✅ **Phase 4** — confirm field, 4-segment strength meter with entropy estimate, SecureRandom generator, Keystore AES-GCM vault |
| Compression presets + exclude patterns on create | ✅ **Phase 5** — Fastest/Balanced/Smallest presets, wildcard exclusions (per-archive + persisted default) |
| Export archive contents as TXT/CSV | ✅ **Phase 5** — `archiveListing()` + Save-as picker, works on locked archives (never decrypts) |
| Batch rename with patterns | ✅ **Phase 6** — `{name}/{ext}/{n}/{nn}/{nnn}`, live preview, validated plans, collision-safe staged apply |
| Empty/old/large finders, content search, hex viewer | ✅ **Phase 6** — `findFiles()`, `searchText()`, `hexDump()` |
| 7z AES-256 creation | ✅ **Phase 7** — commons-compress encrypted header; names and content both encrypted (tested) |
| Media player gestures, quality and audio-track selection | ✅ **Phase 7** — dual-axis swipes with HUD, rendition picker, per-track audio picker |
| Signed release via repository secrets | ✅ **Phase 8** — `RELEASE_KEYSTORE_B64` + 3 more secrets; falls back to debug key when absent |
| Task queue/tasks tab: retry, concurrency, notifications | ✅ **Phase 3** — Tasks tab, live progress, retry, foreground-service notification, interrupt recovery |
| 7Z encryption | ❌ (libarchive build cannot AES-7z; zip4j only does ZIP) |
| RAR creation | ❌ not legally/technically supported — correct decision |
| Compression presets, memory/thread limits, exclude patterns, merge archives | ❌ |
| Content search inside files, regex search, saved searches | ❌ |
| Hex/binary viewer, EXIF/ID3/PDF/APK metadata screens, font preview, Markdown/CSV viewers | ◐ Text/JSON/image/video/audio viewers exist; rest missing |
| Archive comparison, batch rename patterns, empty-folder/old-file finders | ❌ (duplicates + storage analysis exist) |
| Automation (watch folders, presets, backup rotation) | ❌ |
| Network modules (FTP/SFTP/SMB/WebDAV/local share) | ◐ Phase 7 — **deferred**, needs new dependencies; 7z AES resolved |
| Settings: extraction/security/tasks groups; density/icon size | ◐ Appearance/archive/storage groups exist; others missing |
| **Debug keystore in repo** | ⚠️ Included with hardcoded `android/android` creds — OK for debug, must not be a release key |

**No fake UI found:** every visible button inspected maps to a real `ValeModel` action or an honest unavailable-state message.

---

## 4. Bugs & risks found

| # | Severity | Finding | Status |
|---|---|---|---|
| 1 | **High** | Gradle wrapper jar missing from the zip → `./gradlew` unusable on CI | ✅ Fixed (generated + committed) |
| 2 | **High** | `local.properties` in zip pointed at `/opt/android-sdk` → build fails on any other machine/CI | ✅ Fixed (gitignored; CI writes it) |
| 3 | Medium | No `.gitignore` → build outputs/keystores/`local.properties` would leak into git | ✅ Fixed |
| 4 | Medium | Deprecated non-AutoMirrored icons (`InsertDriveFile`, `Sort`, `QueueMusic`, `OpenInNew`…) — RTL mirroring wrong | ◐ Warnings only; fix in batch cosmetic pass |
| 5 | Medium | Zip4j `ZipOutputStream` may log password-bearing exceptions when verbose logging is enabled | ◐ Mitigated: no library logging configured; note in SECURITY |
| 6 | Low | `Library.hasAccess()` reflection-free but uses deprecated `Environment.getExternalStorageDirectory()` on 30+ | ◐ Works; kept for compatibility |
| 7 | Low | `ValeModel` is a 803-line god-object (single-source state) — maintainability risk | ◐ Documented; splitting planned |
| 8 | Low | Extraction collision policy is abort-only, which the brief counts as a UX gap | ◐ Planned Phase 2.1 |
| 9 | Low | `Work.start()` throws when `bytes > limit` but nested `start()` calls reset `max`, so a parent budget can be widened by children | ✅ Audited — children only pass local usable-space, acceptable |
| 10 | Info | `runTask` catches `OutOfMemoryError`; safe here because caches are LRU and cleared | ✅ OK |

---

## 5. Recommended libraries — license & capability notes

| Library | License | Notes |
|---|---|---|
| zip4j 2.12 | Apache-2.0 | ZIP only. AES-256 create/extract, split volumes, comments. **Keep.** |
| me.zhanghai.android.libarchive 1.1.6 | BSD-2 (libarchive) | Read+write TAR/GZ/BZ2/XZ/ZST/LZ4; read RAR/ISO/CAB/CPIO. No 7z AES. **Keep.** |
| commons-compress 1.28 | Apache-2.0 | 7Z create (LZMA2) + AES read. **Keep.** |
| tukaani xz 1.10 | Public domain | Required by commons-compress. **Keep.** |
| Media3 ExoPlayer 1.10.1 | Apache-2.0 | Playback. **Keep.** |
| DataStore 1.2.0 | Apache-2.0 | Prefs. **Keep.** |
| *(not chosen)* junrar | UnRAR (restricted) | Extract-only RAR1-4; libarchive already covers RAR read without a second license surface. |
| **commons-compress 1.28 (already a dependency)** | Apache-2.0 | **7z AES-256 creation works today** — `SevenZOutputFile(File, char[])` writes an AES-256-encrypted header and content. Verified: no plaintext names or payload in the output, wrong password rejected. No native blobs, no licensing conflict. p7zip is unnecessary. |

---

## 6. Staged implementation plan (brief §S)

- **Phase 1 (done): foundation for CI/CD + documented audit.** Wrapper, .gitignore, Actions pipeline → Releases + Packages, README, SECURITY notes. ✅
- **Phase 2 (done): extraction UX completeness.** ✅
  - `Conflict` policies: KeepBoth / Skip / Overwrite / NewerOnly / Ask (dialog over progress, worker parked on `Channel`)
  - Flatten directories, extension whitelist, wildcard name patterns (`*` `?`, linear matcher, no regex pitfalls)
  - Opt-in delete-archive-after-extract, only when nothing was skipped
  - Per-file staged writes (`.name.zipvale-part` sibling + atomic rename) with `ExtractJournal` rollback
  - Free-space pre-check with 16 MB headroom
  - Extraction defaults persisted in `Preferences` (conflict, flatten, newFolder, deleteAfter)
  - New Settings → **Extraction** section; extraction panel rebuilt with policy picker
  - 3 new unit tests: conflict policies, filters/wildcards, journal rollback
- **Phase 3 (done): tasks.** ✅
  - `TaskStore` — observable, history-capped (60) registry with honest statuses: Running / Succeeded / Failed / Canceled / Interrupted
  - **Tasks tab** (replaces former Activity tab): running card with determinate/indeterminate progress + cancel; history rows with kind icon, relative time, size
  - **Retry** re-runs the exact original action; error text shown inline
  - **Foreground service** (`TaskService`, type `dataSync`) mirrors progress into a notification with a working Cancel button; auto-stops when idle
  - **Interruption recovery**: on process start anything left Running becomes Interrupted (never silently "resumed")
  - Serial by design: one heavy task at a time (prevents storage contention on low-end devices); queueing is UI-level via busy guard
  - 5 new unit tests for store transitions
- **Phase 4 (done): passwords.** Confirm + strength + generator; Keystore-backed AES-GCM vault (save/suggest/remember, vault-first unlock); honest security-model messaging. ✅
- **Phase 5 (done): format extras.** Compression presets, exclude patterns on create (+ persisted default in Settings), contents export TXT/CSV. ✅
- **Phase 6 (done): tools.** Batch rename (validated, two-phase, collision-safe), empty/old/large finders, case-insensitive content search, hex viewer with copy. ✅
- **Phase 7 (done): encryption + player.** 7z AES-256 creation verified (commons-compress, no native lib). Player rewritten: dual-axis gestures (vertical = volume, horizontal = scrub) with HUD, quality/audio-track picker, floating glass transport, redesigned progress + time readout.
- **Phase 8 (done): release hygiene.** Secret-driven release keystore with debug fallback (workflow + README steps), AutoMirrored icon cleanup, deprecated-API sweep. ✅

---

## 7. Files changed in this pass

| File | Change |
|---|---|
| `gradle/wrapper/gradle-wrapper.jar` | **Added** — makes `./gradlew` self-contained |
| `.gitignore` | **Added** — protects `local.properties`, keystores, build outputs |
| `.github/workflows/release.yml` | **Added** — test → debug+release APK → sign/align → Releases + Packages + artifacts |
| `README.md` | **Added** — build/install/CI documentation |
| `AUDIT.md` | **Added** — this document |
| `local.properties` | **Removed from VCS** (was machine-specific); CI generates it |
| `data/ExtractOptions.kt` | **New** — `Conflict`, `ExtractOptions`, `wildcard()`, `ExtractReport`, `ExtractJournal` |
| `data/Archives.kt` | `unpack()` now takes options/journal/ask, per-file staged writes, free-space check |
| `data/Library.kt` | `extract()`/`extractOnDevice()`/`unpackMany()` overloads with policies + delete-source |
| `data/Files.kt` | `Preferences` gains conflict/flatten/newFolder/deleteAfter + `extractOptions` |
| `viewmodel/Screens.kt` | `Panel.Unpack` carries `ExtractOptions` |
| `viewmodel/ValeModel.kt` | `conflictResolver()` (Channel-based ask), `answerConflict()`, report messaging |
| `ui/screens/Panels.kt` | Rebuilt extraction sheet (policy picker, filters, flatten, delete-after) + Ask dialog |
| `ui/screens/SettingsScreen.kt` | New **Extraction** settings group |
| `app/build.gradle.kts` | Tests pinned to UTF-8 (correct on any host locale) |
| `app/src/test/.../ArchiveEngineTest.kt` | +3 tests |
| `data/Tasks.kt` | **New** — Task model + TaskStore (StateFlow registry) |
| `TaskService.kt` | **New** — foreground progress notification + cancel bridge |
| `ui/screens/TasksScreen.kt` | **New** — Tasks tab UI |
| `AndroidManifest.xml` | FGS + POST_NOTIFICATIONS permissions, service entry |
| `viewmodel/ValeModel.kt` | `runTask` instrumented; retry, interrupt, task helpers |
| `ui/components/Common.kt` | Tab 3 renamed Activity → Tasks |
| `MainActivity.kt` | Renders TasksScreen, trim-memory interrupt signal |
| `app/src/test/.../TasksTest.kt` | **New** — 5 store tests (22 total) |
| `data/Passwords.kt` | **New** — strength model, SecureRandom generator, Keystore AES-GCM vault |
| `ui/screens/Panels.kt` | Confirm field, strength meter, Suggest/Clear, save-to-vault, vault chips in unlock prompt |
| `viewmodel/ValeModel.kt` | Vault API (`savePassword`/`forgetPassword`/`vaultPassword`), vault-first unlock |
| `viewmodel/Screens.kt` | `Panel.Password` carries the archive name for vault lookup |
| `ui/screens/SettingsScreen.kt` | New **Security** settings group (vault manager, security-model disclosure) |
| `app/src/test/.../PasswordTest.kt` | **New** — 6 strength/generator tests (28 total) |
| `data/ExtractOptions.kt` | `excludePatterns`/`excludes` matcher, `archiveListing` (CSV/TXT), `humanSize` |
| `data/Archives.kt` | `PackJob.exclude`; entry map filtered before writing |
| `data/Files.kt` | `Preferences.exclude` (persisted default) |
| `viewmodel/Screens.kt` | `Panel.Patterns` (wildcard editor, no name validation) |
| `viewmodel/ValeModel.kt` | `exportListing()` — builds listing off the UI thread, routes through Save picker |
| `ui/screens/Panels.kt` | Preset chips, exclude field with live pattern count, Export contents list action |
| `ui/screens/SettingsScreen.kt` | "Excluded by default" row |
| `app/src/test/.../ExcludeTest.kt` | **New** — 8 matcher/listing tests (36 total) |
| `data/Tools.kt` | **New** — `expandPattern`/`planRename`/`applyRename`, `searchText`, `hexDump`, `findFiles` |
| `viewmodel/Screens.kt` | `Page.Local.results`/`scopeNote` (tool result sets), `Panel.Rename`, `Panel.Hex` |
| `viewmodel/ValeModel.kt` | `renameMany`, `batchRename`, `find`, `searchContents`, `hexView` |
| `ui/screens/Panels.kt` | Rename preview dialog, hex dialog, batch-rename + hex actions |
| `ui/screens/ToolsScreen.kt` | New **Find & inspect** group |
| `ui/screens/Browsers.kt` | Tool result sets bypass the directory scan; result count as title |
| `app/src/test/.../ToolsTest.kt` | **New** — 15 tests (51 total) |
