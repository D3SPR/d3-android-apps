# :design

Named after darkfield microscopy: glowing subjects on a black field.

Darkfield on Android, direction C "Cut-out": the HUD's frame idea on a phone. One
thing per screen gets a dashed outline and a huge number; everything else is
small caps band text in the zones around it, so the number reads first.

- `DarkfieldTheme` wraps Material 3 with Darkfield's colours (dark, never dynamic),
  JetBrains Mono for every style (tabular figures), and token radii.
  It also keeps content in the safe zones (status/nav bars, keyboard, camera
  cutout, plus `DarkfieldSpace.curve` off mobius's curved sides), so screens
  don't need their own insets padding. `safe = false` opts a window out.
- `DarkfieldScale` (`Scale.kt`), applied through `LocalDensity` so it reaches
  hardcoded sizes too: every dp ×1.1, and text on a curve on top, so small
  text grows most (10sp ×1.32, 15sp ×1.20, 28sp ×1.10) while heroes barely
  move (84sp ×1.03). Dialogs and sheets are separate windows with their own
  density: wrap their content in `DarkfieldScaled` (`DarkfieldDialog` already does).
- `Darkfield.colors`, `Darkfield.type`, `DarkfieldSpace`, `DarkfieldMotion`: tokens. Colours,
  radii, gap and durations are generated from dotfiles; nothing is hand-copied.

## Components (`dev.d3spr.darkfield.design.components`)

| | flourish |
| --- | --- |
| `CutOut` the hero zone, dashed at the window radius | dashes march when `marching` (ringing) |
| `Zone` the quiet filled zone under it | |
| `Band`, `BandText`, `DarkfieldTopBar` small caps HUD lines | |
| `Tag` inverted label / button | squeezes on press |
| `NewTag` the FAB: an inverted "+ NEW" | the plus turns on press |
| `KeyTabs` bottom tabs as text keys | accent block slides between keys |
| `DarkfieldRow` list row: bold lead, dim caps detail, trailing control | fades to faint when inactive |
| `BlockToggle` `[■]` / `[ ]` | the block pops in |
| `BlockGauge` `████▒▒▒` filling its width | leading cell flickers when `live` |
| `Sparkline` `▁▃▅▇` | |
| `DarkfieldDialog` a cut-out floating on the frame | |
| `DarkfieldTextField` with the palette's `>` prompt | |
| `HoldToConfirm` a gauge that fills while held | drains if let go early |
| `AccentPicker` the accent zone: five named hues and a ring for any hue | the pick's `■` pops in; the app tints live while you drag |

Every app's window theme is `@style/Theme.Darkfield`.

## The accent

The accent on mobius is the phone's own: **picked once, for every Darkfield app**,
from five named hues (tide, reef, kelp, dusk, shell) or any hue on the ring.
Until something's picked it's **tide** (240°). Nothing syncs it from caspian:
his accent follows the wallpaper several times a day, and the phone doesn't
care. The tokens' accent (`DarkfieldTokens.Colors.accent`, `@color/darkfield_accent`)
is pinned to tide; `syncDarkfieldTokens` leaves it alone, and
`AccentTest.tokensHoldTheDefault` fails if it ever drifts.

- **Compose:** read `Darkfield.colors.accent` / `accentInk`, as always.
  `DarkfieldTheme` follows the pick, eases to a new one, and tints live during a
  drag in the picker.
- **Outside Compose** (notifications, Glance widgets, services):
  `DarkfieldAccent.colors(context)` or `DarkfieldAccent.pair(context)`. Never
  `DarkfieldTokens.Colors.accent` or `DarkfieldColors.Default`.
- **The picker:** drop `AccentPicker()` into the app's settings as its own
  zone. The stateless `AccentPicker(selected, onPick, onPreview)` is there if
  an app wants to hold the state itself.
- **Live updates outside Compose:** `DarkfieldAccent.store(context).state` is a
  `StateFlow<AccentChoice>`. A widget that should repaint on a new pick can
  collect it from the `Application` (a pick in another app starts this
  app's process to deliver it) and call `updateAll`.
- **Launcher icons** stay on `@color/darkfield_accent` (tide): an icon can't
  follow a runtime pick.

How it's shared: each app keeps the pick in device-protected storage
(`darkfield-accent.json`, readable before first unlock for the alarm screen) and
carries an `AccentProvider` from this module's manifest. `DarkfieldAccent.pick`
writes it locally and pushes it to every installed sibling; a fresh install
pulls the newest pick once. Only apps signed with the same key can call the
provider (a signature permission, checked in `call`). A new Darkfield app needs
its package added to `AccentSync.APPS` and the manifest's `<queries>`.

Every hue shares one OKLCH lightness and chroma (accent L 0.83 / C 0.09, ink
L 0.31 / C 0.09, clamped to sRGB), so any pick sits on the frame with the
same weight.
Previews for the picker are `AccentTest` (`build/screens/accent-*.png`).
