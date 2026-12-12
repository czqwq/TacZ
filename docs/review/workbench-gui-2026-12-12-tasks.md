# Workbench GUI review task board (2026-12-12)

| Owner | Write scope | Task | Status |
| --- | --- | --- | --- |
| Main | `mcshim/GuiGraphics.java`, `client/gui/GunSmithTableScreen.java`, one stale comment in `client/gui/components/CreativePackFilters.java`, review documentation | Restore upstream nine-slice atlas sampling and empty-page tooltip; review final diff and compile | Complete: IDEA no errors, diff check passed, authorized offline compileJava passed in 3m 13s |
| `lens_review` teammate | Read only: `client/gui/**`, upstream GUI, atlas resources | Independently check the empty held-item filter layout, text, and button coordinates | Complete: coordinates match upstream; found skipped empty-page F tooltip, fixed by main |

Compilation depends on completion of teammate review. Only the main agent runs the local wrapper with authorization; Spotless is disabled and will not run.
