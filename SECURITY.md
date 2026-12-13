# Security notes

## What the app protects against (implemented)

- **Zip Slip / path traversal** — every archive entry path passes `safeEntry()`: rejects `..`, absolute
  paths, drive letters, control characters, > 64 path segments, > 255-byte segments. Extraction targets
  additionally pass `checkedChild()`, a canonical-path containment check.
- **Archive bombs** — entry count cap (100 000), copy recursion cap (64), usable-space budget enforced
  byte-by-byte in `Work`, 7z reader memory cap (64 MB).
- **Symlink/hardlink escapes** — refused by the libarchive reader; only regular files and directories
  are ever created during extraction.
- **Partial-write corruption** — every mutation is staged to a hidden sibling directory and finalized by
  atomic rename. Cancellation or failure leaves originals untouched. Multi-file publishes roll back.
- **External modification races** — edits re-verify size/mtime (`Book.checkUnchanged()`) before commit.
- **Permission surface** — `MANAGE_EXTERNAL_STORAGE` is only requested when the user explicitly manages
  device files; otherwise the app operates through SAF tree grants and its private library.

## Credentials policy

- `debug.keystore` is a **debug-only** key (`android/android`). It must never be used to distribute a
  production build.
- Passwords typed by the user are held in memory only, never written to disk or logs.
- `local.properties` and any `*.jks`/`*.keystore` except the debug key are gitignored.

## Reporting

If you find a vulnerability, open a private security advisory on the repository rather than a public issue.
