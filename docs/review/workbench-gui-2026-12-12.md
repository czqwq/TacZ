# Gunsmith workbench GUI review (2026-12-12)

## Report and cause

Opening the workbench with a material in hand can enable the held-item filter and produce an empty result page. The screenshot shows alternate button states, arrows, and the atlas footer underneath the intended panels.

The port's ten-argument `GuiGraphics.blitNineSliced` interpreted the final argument as a texture size and stretched the entire atlas. The actual upstream arguments describe a source rectangle within a 256×256 atlas. The workbench requests a four-pixel border around the 96×107 region at UV (112,19), expanded to a 208×187 panel. Drawing the entire atlas split that panel into unrelated graphic regions and made the correctly centered text appear misplaced.

References:

- `tmp/TACZ-1.20.1/src/main/java/com/tacz/guns/client/gui/GunSmithTableScreen.java:849-857`: the empty-page background uses `blitNineSliced(..., 4, 96, 107, 112, 19)`.
- `tmp/minecraft-src-1.20.1/src/main/java/net/minecraft/client/gui/GuiGraphics.java:392-460`: overload forwarding, fixed corners, repeated edges/center, identity and one-axis branches, and centered cropping of repeated slices.
- `tmp/minecraft-src-1.20.1/src/main/java/com/mojang/math/Divisor.java:14-44`: distributes integer remainders across slices.

## Changes

Restored the upstream ten-, eleven-, and thirteen-argument overload semantics. Texture UVs remain relative to 256×256; only the requested source rectangle is sampled. Borders retain their pixel size, while edges and center use repeated, evenly distributed slices. The port implements the same remainder distribution directly because 1.7.10 has neither modern `GuiGraphics` nor Mojang's `Divisor`; its existing Tessellator-backed `blit` remains the drawing backend.

The obsolete, unused nine-argument overload and the incompatible interpretation of the eleven-argument overload were removed/replaced. Current call sites were checked. Removed a stale CreativePackFilters comment describing the old broken fallback; its existing drawing behavior is unchanged.

Reviewed the hint and clear-filter button against upstream `GunSmithTableScreen.java:400-417,599-609`. The panel center is `left + 136 + 208/2 = left + 240`, exactly the hint text center; the button spans `left + 190` through `left + 290`, with the same center. Vertical placement, wrapping width, and button dimensions match upstream. No text coordinate adjustment was needed. The 1.7.10 `GuiContainer` matrix is popped before the screen's final text rendering (`build/rfg/minecraft-src/java/net/minecraft/client/gui/inventory/GuiContainer.java:100-101,180`), so there is no extra container translation.

The empty-page early return did skip the deferred F-button tooltip. Extracted common button-tooltip rendering and call it on both paths, preserving the upstream tooltip behavior (`tmp/TACZ-1.20.1/src/main/java/com/tacz/guns/client/gui/components/FlatColorButton.java:58`). Deferral until after widgets is specific to this 1.7.10 GUI implementation.

## Validation

- Independent teammate review completed for hint/button geometry, matrix restoration, and upstream tooltip behavior.
- IDEA reports no Java errors in all three changed Java files.
- Final `git diff --check` passed.
- Authorized local-wrapper `./gradlew.bat --offline compileJava` passed: `BUILD SUCCESSFUL in 3m 13s`, 9 actionable tasks (3 executed, 6 up-to-date). The compiler used the existing `D:/gradle_cache` cache; no Gradle home or wrapper was copied. Spotless is disabled and was not run.
- No in-game GUI capture was performed; compilation does not establish visual runtime acceptance.
