# Zipvale

A fast, private Android file manager and archive utility — create, browse, extract, repair, and manage archives without leaving your device.

<p>
  <img alt="min SDK" src="https://img.shields.io/badge/minSdk-24-3DDC84">
  <img alt="target SDK" src="https://img.shields.io/badge/targetSdk-36-3DDC84">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.2.21-7F52FF">
  <img alt="Compose" src="https://img.shields.io/badge/Compose-Material_3-4285F4">
</p>

## Download

Every push to `main` builds and publishes:

- **GitHub Releases** → signed release APK + debug APK
  `https://github.com/Skywave22/Filemanager/releases/latest`
- **GitHub Packages** → `com.agon:zipvale`
  `https://github.com/Skywave22/Filemanager/packages`

Install: download the APK on Android, open it, allow *Install unknown apps*.

## Features

**Archives**
- Create **ZIP, 7Z, TAR, TAR.GZ, TAR.XZ, TAR.BZ2, TAR.ZST, TAR.LZ4**, and raw **GZ, XZ, BZ2, ZST, LZ4**
- Compression levels: Fast, Normal, Maximum, Store
- Browse archive contents *without extracting*; per-entry sizes, CRC32, encryption method
- Extract all or selected entries to app storage or any SAF folder
- **Conflict policies**: ask, keep both, skip, overwrite, or only-if-newer
- Flatten directories, extension whitelist, wildcard name patterns (`*.log`)
- **Exclude patterns** when creating (`*.tmp`, `.DS_Store`, `node_modules`) — per archive or saved as default
- **Export a contents list** to CSV or TXT — works on locked archives without decrypting
- Optional delete-archive-after-extract (only on a fully clean extraction)
- Add, remove, rename, replace, move entries inside ZIP/7Z/TAR
- **AES-256** password-protected ZIPs **and 7Z** (header + content encrypted); password extraction for ZIP/7Z and libarchive formats
- **Compression presets** (Fastest / Balanced / Smallest) plus fine-grained level control
- Password **confirmation**, live **strength meter** (entropy estimate), and one-tap **secure generator**
- **Password vault** — save/suggest passwords, unlocked by a key held in the Android Keystore; vault-first unlock
- Split archives (.z01… / .7z.001…)
- Integrity testing with CRC authentication
- **Repair damaged ZIPs** — recovers every byte-verified entry into a fresh archive
- Format conversion, SHA-256 / CRC32 checksums, duplicate finder

**Files**
- Private Zipvale library + full internal storage + any linked folder (SD card, USB OTG, cloud document providers)
- Copy, move, rename, delete, batch select, batch compress/extract
- Search with type, size, and age filters; Starred, Recent
- **Tasks tab** — live progress, cancel, retry, and a foreground notification for long operations
- Built-in editor for text files, image zoom viewer, and a **media player** with dual-axis gestures (swipe for volume or seek), quality and audio-track pickers, speed control, subtitles, play queue and a mini-player
- **Batch rename** with patterns — `{name}_{nn}`, live preview, collision-safe
- **Finders**: empty folders, files untouched for 2+ years, and files over 100 MB
- **Content search** across text files, with line numbers
- **Hex viewer** for the first 8 KB of any file
- Storage analysis by category

**Privacy**
- Works fully offline
- Saved passwords are AES-GCM–encrypted with a key that never leaves the Android Keystore; nothing is logged
- The security model is disclosed in-app: ZIP encrypts contents, not file names
- Zip Slip, archive-bomb, and path-traversal protections built in
- Staged writes: canceling never corrupts existing files

## Build locally

Requirements: JDK 17, Android SDK with platform 36 + build-tools 36.

```bash
git clone https://github.com/Skywave22/Filemanager
cd Filemanager
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # unsigned release APK
./gradlew testDebugUnitTest      # unit tests
```

## Release signing

Out of the box the release APK is signed with the debug key — fine for sideloading,
**not** for Google Play. To sign with your own keystore, add four repository secrets
(*Settings → Secrets and variables → Actions → New repository secret*):

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_B64` | `base64 -w0 release.jks` (Linux/macOS) or `[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks"))` (Windows) |
| `RELEASE_KEYSTORE_PASSWORD` | keystore password |
| `RELEASE_KEY_ALIAS` | key alias |
| `RELEASE_KEY_PASSWORD` | key password |

Create a keystore first if you don't have one:

```bash
keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 4096 \
  -validity 10000 -alias zipvale
```

Once the secrets exist, the workflow signs with `release.jks` automatically, deletes
the temporary keystore from the runner, and prints the certificate it used. **Back up
`release.jks` and its passwords** — losing them means you can never update an installed
app under the same identity.

## CI/CD

`.github/workflows/release.yml` runs on every push to `main`, every `v*` tag, and manually:

1. JDK 17 + Gradle cache
2. Unit tests (informational)
3. `assembleDebug` + `assembleRelease`
4. zipalign + apksigner — **your release keystore if configured**, otherwise the debug key
5. **Upload to GitHub Packages** as `com.agon:zipvale:<version>.<run>`
6. Upload APKs as workflow artifacts
7. Publish a GitHub Release (auto-tagged `v1.0`)

> To ship a *production* build, set repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
> `KEY_ALIAS`, `KEY_PASSWORD` and edit the signing step. See `SECURITY.md`.

## Project layout

```
app/src/main/java/com/agon/app/
├── data/          # ArchiveEngine, Library, DeviceStorage, ZipRecovery, models
├── viewmodel/     # ValeModel (state + operations), Page/Panel types
├── ui/screens/    # Compose screens (Home, Files, Archive, Viewer, Player, Tools, Settings)
├── ui/components/ # Design system: cards, buttons, icons, art
└── ui/theme/      # Colors + type (DM Sans)
```

## License & notices

Bundled third-party notices live in `app/src/main/assets/notices/` and are viewable in-app
(**Settings → Open-source notices**). Zipvale's own sources are provided as-is for this project.
