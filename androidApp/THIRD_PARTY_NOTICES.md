# Android Third-Party Notices

This document records upstream provenance and third-party license notices for UI infrastructure vendored into `androidApp/`.

## Vendored Components (Pinned Cirro Commit `094f8660dbaea17f3039679d564c9be123cbaa16`)

| Component | Local Path | Upstream Source | License / Notice |
| --- | --- | --- | --- |
| `com.kyant.shapes` | `androidApp/src/main/java/com/kyant/shapes/` | `niki914/Cirro` (`shapes/src/main/kotlin/com/kyant/shapes/`) | Apache License 2.0 (`androidApp/licenses/shapes-LICENSE`) |
| `sh.calvin.reorderable` | `androidApp/src/main/java/sh/calvin/reorderable/` | `niki914/Cirro` (`reorderable/src/main/kotlin/sh/calvin/reorderable/`) | Apache License 2.0 (`androidApp/licenses/reorderable-LICENSE`, `androidApp/licenses/reorderable-LICENSE.upstream`) |
| `com.nevoit.kinetic` | `androidApp/src/main/java/com/nevoit/kinetic/` | `niki914/Cirro` (`app/src/main/java/com/nevoit/kinetic/`) | PolyForm Noncommercial License 1.0.0 (`androidApp/licenses/cirro-LICENSE`) |
| `com.nevoit.material` (player, list, menu & dialog subset) | `androidApp/src/main/java/com/nevoit/material/` | `niki914/Cirro` (`app/src/main/java/com/nevoit/material/`) | PolyForm Noncommercial License 1.0.0 (`androidApp/licenses/cirro-LICENSE`); `PopupMenu.kt` deterministically decouples `R.drawable.checkmark` into an inline `ImageVector` |

## Exclusions

- Zero Cirro prebuilt native binaries (`.so`) are included.
- Zero Cirro launcher icons or brand logos are included.
- Byte-identical (and deterministic adapted) provenance is tracked in `androidApp/cirro-vendor-manifest.json` and verified by `scripts/verify-cirro-vendor.py`.
