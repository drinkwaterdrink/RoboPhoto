# RoboPhoto — Comprehensive Audit & Refinement Plan

> Finalized after end-to-end audit, modularization, and implementation across `app/src/main`, `app/src/test`, and `res/`.
> Performance & Memory Optimization Pass invariants (5-slice `LuminaViewModel`, byte-budgeted `MediaThumbnailIdentityCache` & `VideoStoryboardCache`, `SharedCoilImageLoader`, flattened `LazyColumn` rows) and NanoGPT conservative capability discovery (`CapabilityState` + `DualVectorIndexEngine`) remain intact.

---

## 1. Completed Refinements Summary

### P0 — Review Bin Permanent Delete & Storage Recovery
- **Photo Picker & SAF URI Partitioning (`MediaDeletionCoordinator.kt`, `LuminaRepository.kt`, `LuminaViewModel.kt`, `VaultScreen.kt`, `CleanupModals.kt`)**:
  - Excluded read-only Android Photo Picker URIs (`content://media/picker/...`, `content://media/picker_get_content/...`) from `MediaStore.createDeleteRequest` batches so one picked item never fails an entire delete batch.
  - Added external-delete reconciliation (`!isSourceUriStillAccessible`), writable SAF `DocumentsContract.deleteDocument` support, and per-URI `createBatchDeleteIntentSender` isolation fallback.
  - Added explicit **"Remove Reference(s) from Review Bin"** flow for read-only Photo Picker / missing URIs without misreporting freed device storage.
  - Evicted both `MediaThumbnailIdentityCache` and `VideoStoryboardCache` on deletion confirmation and pruned undo history deterministically via confirmed deleted photo IDs.
  - Upgraded `VaultScreen.kt` with multi-select, single-item permanent delete, sort orders (`Largest`, `Newest`, `Name`), actionable failure diagnostics card, and Material `Checkbox` confirmation inside `TwoStepPermanentDeleteDialog`.

### P1 — Launcher Icon, AI Quality Settings, Media3 Playback & Local OCR
- **Adaptive + Monochrome Launcher Icon (`res/mipmap-*`, `res/drawable/`)**:
  - Replaced active launcher assets with foreground artwork extracted cleanly from `img_robophoto_icon.jpg` (`ic_launcher_foreground_art.png` inside adaptive safe zone), `#0B1023` background (`ic_launcher_background.xml`), simplified Android 13+ vector monochrome silhouette (`ic_launcher_monochrome.xml`), and regenerated square + round `mipmap-{mdpi..xxxhdpi}` PNGs. Verified `android:icon="@mipmap/ic_launcher"` and `android:roundIcon="@mipmap/ic_launcher_round"`.
- **Cloud AI Image Quality Redesign (`ByokAiAdapterLayer.kt`, `AiHubSettingsSheet.kt`)**:
  - Defaulted new configurations to **Balanced** (`768 px • 85%`) while preserving persisted user overrides; lifted the hidden `768 px` downscale cap in `downscaleAndEncodePhoto` to `1024 px`.
  - Added primary **AI Image Quality** selector (`Efficient`, `Balanced ★ RECOMMENDED`, `Maximum Detail`) plus `Custom` state indicator, non-binding contextual payload estimate (`estimatePreviewPayloadRangeLabel`), and original-quality reassurance notice.
  - Replaced narrow-screen wrapping `Row`s inside Advanced compression settings with responsive `FlowRow`s (`maxLines = 1, softWrap = false`) so labels such as `"92% JPEG"` never wrap vertically.
- **Media3 Video Playback (`VideoPlayerView.kt`)**:
  - Replaced legacy `VideoView`/`MediaPlayer` with Media3 `ExoPlayer` (bounded buffer `DefaultLoadControl`) + `PlayerView`, lifecycle `ON_PAUSE`/`ON_STOP` pause and `onDispose` `release()`, error-recovery Retry overlay, storyboard frame seeking, and `RoboPerformanceMonitor` active player tracking.
- **On-Device Local OCR (`LocalOcrEngine.kt`, `MediaScannerEngine.kt`, `LuminaRepository.kt`, `LuminaViewModel.kt`)**:
  - Wired non-blocking background `runPendingLocalOcrPass()` using ML Kit Text Recognition (`OcrStatus.PENDING` targeted screenshots/receipts/documents), persisting `ocrText`, `ocrAnalyzedAt`, `ocrEngineVersion`, `ocrStatus`, and refined category/protection flags into Room for local search.

### P2 — Home Semantics, Cleanup Mechanics, Modularization & UI Polish
- **Home & Collections Semantic Accuracy (`QueuesScreen.kt`, `DuplicatesScreen.kt`)**:
  - Removed fake `1 Place` fallback on empty libraries (`folderCount = 0`), removed `"Similar Photos"` fallback onto `allDups`, and replaced empty-library `0/0/0/0` metrics with an actionable empty scan/picker card.
- **Triage & Detail Cleanup Mechanics (`SwipeDeckScreen.kt`, `PhotoDetailSheet.kt`, `LuminaViewModel.kt`)**:
  - Wired `TriageStatus.FAVORITE_ARCHIVE` cleanly in both `SwipeDeckScreen` and `PhotoForensicsDetailSheet`.
- **Modularization & Accessibility (`AiHubSettingsSheet.kt`, `CleanupModals.kt`, `PhotoDetailSheet.kt`, `LuminaApp.kt`, `LuminaComponents.kt`, `Pass4SheetsAndDialogs.kt`)**:
  - Split oversized `ModalsAndSheets.kt` (3,071 lines) into focused `AiHubSettingsSheet.kt`, `CleanupModals.kt`, and `PhotoDetailSheet.kt`.
  - Removed `SheetValue.Hidden` lock on `ByokAiHubSheet` while retaining `blockSheetSwipeOnVerticalScroll`.
  - Updated deprecated `Icons.Filled.Undo`/`VolumeUp`/`VolumeOff` to `Icons.AutoMirrored.Filled.*`, cleaned compiler warnings in `MediaScannerEngine.kt` & `MediaCacheManager.kt`, and enforced `48.dp` accessible touch targets in top bar & sheets.

### P3 — Final Product Audit, Semantic & Navigation Polish
- **Rule Engine & Search Accuracy (`NaturalLanguageRuleEngine.kt`, `QueuesScreen.kt`)**:
  - Fixed `ScreenshotSubType.ADDRESS_MAP` exclusion check (previously mapped to `IMPORTANT_CONVERSATION`), added `SERIAL_MODEL_TAG`, `PASSWORD_WIFI` (`wifi`), `RECEIPT_INVOICE` (`invoice`), and `important` exclusions, added `week`/`year` age thresholds and `document`/`download` rule categories.
  - Upgraded `semanticSearch` to strip punctuation and match reliable capture month/year, and wired Home **Browse & Search** directly through `NaturalLanguageRuleEngine.semanticSearch`.
- **Queue Disjointness & Review Flow Reliability (`LuminaViewModel.kt`, `QueuesScreen.kt`, `SwipeDeckScreen.kt`)**:
  - Kept **Duplicates** (`EXACT_DUPLICATE`) and **Similar Photos** (near-duplicate/burst/video extras) strictly disjoint in both `buildSmartBatches` and `buildHomeCleanupGroups` to eliminate double-counted buckets.
  - Fixed the Review `Skip` exhaustion trap in `skipPhotoInReview` so skipping the last unskipped item cleanly wraps back through skipped items without freezing the deck.
  - Added contextual Hero CTA fallback (`Open Review Bin` / `Scan Library to Begin`), `"Review Remaining Library"` fallback when a filtered queue empties, and accurate per-queue remaining count on the Review card overlay.
- **Adaptive Tablet Rail & Touch Ergonomics (`LuminaApp.kt`, `RulesScreen.kt`, `DuplicatesScreen.kt`, `LuminaComponents.kt`)**:
  - Added responsive `NavigationRail` on `Expanded` screens (`width >= 840.dp`) with `WindowInsets.safeDrawing` parity, centered `RulesScreen` at `widthIn(max = 680.dp)`, replaced wrapping button `Row`s with `FlowRow` in `RulesScreen`, prevented Collections header compression on narrow screens, and enlarged interactive hit targets on cluster Rename, Not-Duplicate, card details/compare/zoom pills, and fullscreen viewer buttons.

### P4 — Data Safety, Background Maintenance & Modularization
- **Atomic Vault Persistence & Honest Empty Metrics (`EncryptedMediaCache.kt`, `MediaCacheManager.kt`, `LuminaViewModel.kt`)**:
  - Updated `persistToDisk()` to write to a temporary file (`lumina_encrypted_vault_v1.bin.tmp`), `fd.sync()`, and atomically replace the vault file while cleaning up stray `.tmp` artifacts on startup.
  - Replaced synthetic `96%` / `100%` initial hit-rate fallbacks with `0%` before any lookups occur.
- **WorkManager Background Maintenance (`BackgroundMaintenance.kt`, `BackgroundMaintenanceSection.kt`, `AndroidManifest.xml`)**:
  - Added optional `WorkManager` periodic delta scan + bounded local OCR pass (`LibraryMaintenanceWorker`, daily or weekly, battery/charging-aware constraints) and cleanup-ready alerts gated by Android 13+ `POST_NOTIFICATIONS` runtime permission.
- **Settings Modularization (`RoboLabDiagnosticsCard.kt`, `BackgroundMaintenanceSection.kt`, `AiHubSettingsSheet.kt`)**:
  - Extracted RoboLab Performance & Memory diagnostics and Background Maintenance controls out of `AiHubSettingsSheet.kt` into dedicated Compose components.

---

## 2. Verification Matrix (Verified vs. Physical Device Required)

### Automated & Build Checks (Verified in Cloud Environment)
- [x] `gradle :app:testDebugUnitTest` — All JVM + Robolectric unit tests passed (including deletion/Photo Picker partitioning, `AiImageQualityPreset` defaults/estimates, `LocalOcrEngine` Room persistence, atomic `EncryptedMediaCache` persistence & `0%` initial hit rate, explicit `MIGRATION_6_7` OCR backfill, `WorkManager` background maintenance scheduling & worker execution, empty-library `folderCount = 0`, NanoGPT capability discovery, and byte-budgeted caches).
- [x] `compile_applet` — Debug Kotlin & Compose compilation passed cleanly.

### Physical Device / Interactive Runtime Checks (No ADB / Emulator in Environment)
- [ ] OS `MediaStore.createDeleteRequest` system confirmation prompt end-to-end flow on Android 11–15 device storage.
- [ ] Live hardware-decoded Media3 `ExoPlayer` playback, mute toggle, and frame-seek responsiveness on real MP4 clips.
- [ ] On-device Google ML Kit Latin OCR execution speed and accuracy across real device screenshots/receipts.
- [ ] Pixel/OneUI/OEM launcher adaptive icon mask rendering (squircle, circle, teardrop) and Android 13+ Material You themed monochrome home-screen icon preview.
- [ ] Live Android 13+ `POST_NOTIFICATIONS` prompt & scheduled periodic `WorkManager` background alert delivery on device.
