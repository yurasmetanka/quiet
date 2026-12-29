# Quiet: design spec

How Quiet looks and behaves, and the rules behind it. The code refers to these sections as "DESIGN §x".

- Every screen, rendered from the code: [screenshots/](screenshots/). `tools/screenshots.sh` makes them again.
- Every colour, type size, spacing value and timing: [Theme.kt](../app/src/main/kotlin/app/quiet/launcher/ui/Theme.kt).

> Units: all sizes are **px on a 1920×1080 canvas**. The app scales that canvas to the TV, so in code `1.dp` is one
> of these px (`QuietCanvas`) and the numbers here can be used as they are.

---

## 1. What it is, in one paragraph

Three screens stacked on top of each other: **Controls** above, **Home** in the middle, **Apps** below. You move between them with ↑ and ↓ on the remote, and there are no tabs. The look is "Quiet": type only, very few elements, a true black background in Dark. Only one thing on screen is ever highlighted. It comes in **Dark** and **Light** (a warm "paper" tone, not white). There's an optional **Colour from what's on** setting: a soft glow from the bottom of the screen, tinted by whatever is selected or playing.

## 2. Principles (use these when the spec doesn't cover something)

1. **One kind of thing per screen.** Home is for launching and resuming, Controls for TV and home settings, Apps for the full list. Don't mix them.
2. **Type, not tiles.** Apps and content are words, not icons or cards.
3. **One focus language.** On Home and Apps the focused item is bright and underlined in the accent colour. In Controls the focused item is a solid "slab". Nothing else on screen may look like either one (see §5.4).
4. **OLED first.** True black in Dark. No large bright areas, and nothing bright that stays still for long. The screen dims itself when nobody is using it (§9).
5. **Calm.** No ads, no recommendations, no auto-playing previews, no badges. Hide a section when it's empty rather than showing a placeholder.

## 3. Screens and navigation

```
        ┌───────────┐
        │ Controls  │   ↑ from Home  (Back or ↓ from its last item → Home)
        ├───────────┤
        │   Home    │   the launcher's start screen
        ├───────────┤
        │   Apps    │   ↓ from Home  (Back or ↑ from its top row → Home)
        └───────────┘
```

- **Home button** on the remote: always goes to Home, with focus on the first favourite (or the first Continue watching item if there are no favourites).
- **Back** on Home: does nothing. Don't exit, and don't show a "press again to exit" message.
- Moving between screens is a **vertical slide** of the whole screen: 320 ms, `cubic-bezier(0.2, 0, 0, 1)`. Controls comes in from the top, Apps from the bottom.
- Each screen **remembers its last focus** while the launcher is running. Controls also remembers the last category across restarts.

### 3.1 D-pad map

| Screen | Key | Result |
|---|---|---|
| Home | ← → | Move within the current row (Favourites, or Continue watching). |
| Home | ↓ on Favourites | Go to the Continue watching row, to the item nearest horizontally. If that row is hidden, go to Apps. |
| Home | ↓ on Continue watching | Go to Apps. |
| Home | ↑ on Continue watching | Go back to Favourites. If that row is hidden, go to Controls. |
| Home | ↑ on Favourites | Go to Controls. |
| Home | → on the last Continue item | Focus the mini player's pause button, if music is playing. ← returns. |
| Home | OK | Open the app, or resume the item in its app. |
| Home | Long OK on a favourite | Enter **move mode**: ← → reorder, OK or Back to finish. The item follows the D-pad with a 30 px chevron (`text.secondary`) in the gap on each side it can still move to, and the footer's "All apps" hint becomes keycaps "← → Move" · "OK Done". With nothing pinned yet, the apps shown are pinned first. |
| Controls | ↑ ↓ | Move between categories. The right side changes immediately, no OK needed. |
| Controls | → | Move into the detail list, focusing its first row. |
| Controls | ← in the detail list | Back to the category. |
| Controls | ↓ on the last category, or Back | Go to Home. |
| Controls | Back in the detail list | Back to the category. |
| Apps | ← → ↑ ↓ | Move around the grid (it fills down each column, then across). |
| Apps | ↑ on the top row, or Back | Go to Home. |
| Apps | OK | Open the app. |
| Apps | Long OK (≥ 600 ms) | Add to Home or remove from Home. The dot appears or disappears, and the legend shows "Added to Home" or "Removed from Home" for 2 s. |
| Update question | ↑ ↓, OK | Choose an answer. Back is "Later", and cancels while it downloads. |
| Anywhere | Media play/pause key | Controls the active media session, the same as the mini player. |

## 4. Layout

- Canvas 1920×1080. **Left and right margins: 120 px.** Header top: 56 px. Footer bottom: 56 px.
- The header row is 52 px tall. Footer content is bottom-aligned 56 px from the bottom edge.
- Sections are positioned absolutely by design. Don't let them shift when a section above is empty; keep everything where it is.

## 5. Visual system

### 5.1 Colour

The values are in `DarkColors` and `LightColors`. What each colour is for:

| Token | Used for |
|---|---|
| `background` | The full screen. Dark is **#000000**, true black for OLED. |
| `text.primary` | Normal text: titles of items, values you can read. |
| `text.strong` | Headings and the focused favourite or app name. |
| `text.secondary` | Labels, meta lines, hints, unfocused favourites and apps, icons. |
| `line.hairline` | Dividers between rows, the vertical divider in Controls, the progress ring track. |
| `line.border` | 1 px outlines (keycaps, round buttons, pills), slider tracks. |
| `selected.bg` | A Controls category that's selected while focus is in the detail list. |
| `focus.bg` / `focus.text` / `focus.ring` | The focus slab in Controls. |
| `accent` | Focus underline, "Ready" status, on-Home dots, toggles that are on. **Use sparingly.** |

Contrast has been checked: secondary text on the background is about 6.2:1 in Dark and about 5.5:1 in Light. Keep body text at 4.5:1 or above.

### 5.2 Type

Manrope throughout. Bundle the font (OFL license). The full scale is `Type`; the most important sizes:

- Clock: 248 / weight 200 / tracking −0.045em / tabular numerals.
- Favourites: 46 / 300; the focused one is 76 / 500.
- Section labels: 20 / 500, UPPERCASE, tracking 0.16em, secondary colour.
- Nothing smaller than 16 px. Viewing distance is about 3 m.

### 5.3 Icons

Outline icons with a 1.6–1.8 px stroke (any outline icon set will do), drawn in `currentColor`, usually 22–30 px. There are no filled icons except media controls (play, pause, previous, next).

### 5.4 Focus and selection (important)

- **Home and Apps:** the focused item uses `text.strong`, a heavier weight, and an **accent underline** below the text: 56×4 on favourites, 44×3 on app names, radius 2. Unfocused items are `text.secondary` at a light weight.
- **Controls:** the focused item is a **slab**: `focus.bg` fill, `focus.text` text, radius 20 (menu) or 16 (rows), plus a 6 px ring in `focus.ring`.
- **Rule:** an underline means "focused". **Nothing else may be a short horizontal line under text.** This is why Continue watching progress is a ring and not a bar (§6.1).
- Focus changes animate over 140 ms (colour, weight, size).

## 6. Screens

### 6.1 Home

| Element | Spec |
|---|---|
| Header, left | Hint "Controls" with a 22 px up-chevron, 22 px text, `text.secondary`. Navigable with ↑ (it isn't a focusable button). |
| Header, right | Date, e.g. "Saturday, 28 November", 24 px, `text.secondary`. Uses the device locale format. |
| Clock | Top 176, left 112 (8 px further left so the digits line up with the 120 margin). 24-hour or 12-hour according to the system setting. |
| Weather line | 10 px below the clock, indented 14 px, 32 / 300, `text.secondary`. Shows the temperature in `text.primary` / 400, then the condition, city, and tonight's low, separated by "·" with 20 px gaps. |
| Favourites | Section label "FAVOURITES" at top 556. 22 px below it, a single baseline-aligned row with 60 px gaps. Items are app names; see §5.4 for states. |
| Continue watching | Section label at top 762. 22 px below it, a row with 72 px gaps. Each item has a title (30 / 400, `text.primary`), then 8 px below, a meta row: **progress ring** + 10 px + meta text "23 min left · Netflix · S2 E4" (21 px, `text.secondary`). |
| Progress ring | 20×20, radius 8, stroke 2.5. Track in `line.border`, arc in `text.secondary`. Starts at 12 o'clock, runs clockwise, round cap. Arc length is the watched fraction. |
| Footer, left | Hint "All apps" with a down-chevron (same style as the header hint). |
| Footer, right (mini player) | Two right-aligned lines: "SPOTIFY" (the source app name, 16 / 500 uppercase, `text.secondary`), then "Track — Artist" (24 px, track in `text.primary`, artist in `text.secondary`). Then a 52 px round pause/play button with a 1 px `line.border` outline. Hidden when no media session is active. |

Focus on Continue watching uses the same treatment as favourites: title in `text.strong` / 500 with a 44×3 accent underline under the title. It mirrors the Apps grid.

### 6.2 Controls

The layout is a list on the left and details on the right.

| Element | Spec |
|---|---|
| Header | "Controls" (30 / 500, `text.strong`) on the left, the time (30 / 500, tabular) on the right. |
| Category list | Item boxes from x 92 to 628, so the text starts at 120. Top 176, items 92 tall with 8 px gaps, padding 0 28, radius 20. Each item is a 30 px icon, 22 px gap, then the label (32 px). |
| Category states | Unfocused: `text.secondary` / 400. **Focused:** slab. **Selected while focus is in the detail list:** `selected.bg` fill, `text.strong` / 600, no ring. |
| Divider | x 680, 1 px `line.hairline`, from 176 to 936. |
| Detail panel | x 760, width 1040, top 176. Title 52 / 300 `text.strong`, then a description 22 px `text.secondary` (margin 8 above, 28 below), then rows. |
| Footer | Hint "Home" with a down-chevron, then keycaps "↑ ↓ Category" and "→ Into the list" (§7.1). |

**Row types** (all 100–112 px tall, with a 1 px `line.hairline` under each except the last):

| Type | Content |
|---|---|
| Value row | Label (30 px, `text.primary`) on the left; value (26 px, `text.secondary`) and a 22 px chevron on the right. OK opens a picker (§6.2.1). |
| Two-line row | As a value row, plus a sub-line under the label (20 px, `text.secondary`). |
| Toggle row | Two-line row with a switch on the right: 84×46 pill. On: `accent` fill with the knob (34 px, `focus.text`) on the right. Off: 1 px `line.border` outline with the knob in `text.secondary` on the left. OK toggles it. |
| Slider row | Label (240 px wide), then a 6 px track (`line.border`) with fill (`text.primary`), radius 3, then the value (28 px, tabular). With the row focused, ← → change the value by 10%. |
| Stepper row | Label, then − and + round buttons (50 px, 1 px `line.border`) around a value (28 px, centred, 70 px wide). ← → step by 0.5°. |
| Pills row | "Scenes" label (22 px, `text.secondary`), then pills: 58 px tall, padding 0 26, fully rounded, 1 px `line.border`, 23 px text. Each one is focusable. |

**Focused detail row**: a slab behind the whole row, extended 20 px past the row on both sides, radius 16. Text uses `focus.text`. The hairline under a focused row is hidden. A switch inside a focused row keeps its own colours.

**Categories and their rows:**

1. **Sound & picture.** Sound output (value, e.g. "Soundbar") · Picture mode ("Filmmaker") · Sleep timer ("Off") · Wi-Fi (network name) · Turn screen off ("Music keeps playing", which starts the screen-off overlay in §9).
2. **Watch from** (the TV's inputs). One two-line row per HDMI input: the name (the device's name, or a name the user gave it) with the port underneath ("HDMI 1"). Status on the right: "Ready" in `accent` with a 9 px dot when there's a signal, "No signal" in `text.secondary` otherwise. An empty port shows "HDMI 3 / Nothing plugged in" in `text.secondary`. **OK switches the TV to that input.**
3. **Living room** (smart home). Example rows: Ceiling lights (slider) · Desk lamp (toggle) · Heater (stepper) · Scenes (pills). The sub-line under the title shows the indoor temperature if available. The device list comes from Home Assistant.
4. **Now playing.** Title 64 / 300 `text.strong`, artist 30 / 300 `text.secondary`. 40 px below, a progress bar: 4 px, track `line.border`, fill `text.primary`, with times on each side (21 px, tabular). 36 px below that, previous / pause / next as 68 px round outline buttons. The description line under the heading is the source app name. Note this progress bar is a media scrubber, not a short line under text, so it doesn't clash with the focus underline.
5. **Appearance.** Theme (value: Light / Dark / Automatic) · Colour from what's on (toggle) · Dim when idle (value: Off / 1 / 2 / 5 / 10 min, default 2).

#### 6.2.1 Pickers

When OK is pressed on a value row, swap the detail panel's rows for that row's options. Each option is a row with a check mark on the right of the current one. OK picks it and returns; Back returns without changing anything. Use the same row style. Don't use dialogs or pop-ups.

### 6.3 Apps

| Element | Spec |
|---|---|
| Header | Hint "Home" with an up-chevron on the left, the time on the right. |
| Title row | Top 170: "Apps" (56 / 300, `text.strong`), then 32 px later on the same baseline, the legend "24, A to Z · ● on Home" (21 px, `text.secondary`, with the dot in `accent`). |
| Grid | Top 290, left 120. **6 rows of 64 px, filled column by column (A→Z down, then across).** Columns are as wide as their content with **96 px** between them. With more apps the grid gains columns and scrolls sideways, keeping focus at least 120 px from the edges. |
| App item | Name at 30 px. Unfocused: 300 `text.secondary`. Focused: 500 `text.strong` plus a 44×3 accent underline 6 px above the row's bottom. Apps on Home have a 7 px `accent` dot 12 px after the name. |
| Footer | Keycaps: "OK Open" · "Hold OK Add to Home or remove" · "Back Home". |

Sort alphabetically, ignoring case and a leading "The". Hide the launcher itself and any apps without a TV launch intent.

### 6.4 Updates

A release of Quiet asks GitHub once a day, while the launcher is visible, whether there's a newer one. It never downloads or
installs anything by itself.

- **The question** is a page, not a pop-up: "Update Quiet to 1.2.0?" (56 / 300, `text.strong`), the current version under it, then
  two rows as in Controls: *Update now* and *Later*. It comes in from the top.
- **Once per version,** and only as the launcher appears (from another app, or as the TV wakes), so it never opens under a key
  you're pressing. *Later* and Back are an answer. The Home button only leaves the page, and it asks again next time.
- **After "Later"** it waits in Controls as a last category, *Update*, which is hidden when there's nothing newer. No badge anywhere.
- **Update now** shows the download in per cent, then Android replaces Quiet, which opens again by itself. Before Android 12 the system asks once
  more. If it fails, the page says why and offers *Try again*.
- Builds of your own don't check: Android wouldn't let a release replace them.

## 7. Shared components

### 7.1 Key hint (footer)

A keycap (17 px text, padding 2/10, radius 8, 1 px `line.border`, text in `text.primary`), then a 12 px gap, then a label (21 px, `text.secondary`). Hints are 40 px apart. They aren't focusable.

### 7.2 Edge hints ("Controls" / "Home" / "All apps")

A 22 px chevron, a 10 px gap, then 22 px text in `text.secondary`. They tell you which way to press; they're never focusable. On a TV with a pointer remote, clicking one does the same as the key press.

## 8. Colour from what's on (setting)

- **Off by default.** It's turned on in Controls › Appearance.
- A layer behind all content: 680 px tall, pinned to the bottom edge, filled with `radial-gradient(70% 70% at X% 100%, colour@peak, colour@0 72%)`.
- **Where the colour comes from, in order:**
  1. The artwork or banner of the **focused** item (a favourite's app, a Continue watching item, an app in Apps).
  2. Otherwise, the **now-playing** artwork (on Controls).
  3. Otherwise, no glow.
- **X:** roughly under the focused item (clamped to 15–85%). On Controls use 72%, on the right side.
- **Extracting the colour:** take a vibrant or dominant colour from the image, then clamp it per theme:
  - **Dark:** saturation ≥ 45%, lightness 30–45%, peak alpha 0.32.
  - **Light:** saturation ≥ 60%, lightness 72–82%, peak alpha 0.50. Light-theme glows must be **light and saturated, never dark**, or the grey text over them stops being readable.
- **Change:** a 600 ms crossfade, starting 250 ms after focus stops moving, so fast scrolling doesn't flicker.

## 9. OLED behaviour (requirements, not nice-to-haves)

1. **Dark background is #000000**, so the pixels are off.
2. **Dim when idle:** after N minutes with no input (setting, default 2), fade a black overlay to 75% over 2 s. Any key restores the screen immediately. **That first key press is used only to wake the screen; it doesn't also act.**
3. **Turn screen off** (Sound & picture): a full black overlay with nothing on it, while audio keeps playing. On OLED that's the same as the panel being off. Any key wakes it.
4. **Don't stop the system screensaver or sleep.** Don't keep the screen awake from the launcher.
5. **Pixel shift:** move the whole UI by up to ±4 px every 3–5 minutes, slowly (2 s ease). It should be invisible in normal use.
6. **No still, bright elements.** The clock is the biggest risk, which is why it's thin (weight 200) and in `text.primary`, not pure white.
7. **Theme → Automatic:** light during the day, dark from local sunset to sunrise (using the configured city, the device location or the time zone's city). The change is a 1 s crossfade.
8. **Light theme is "paper" (#E7E3DA), not white**, to keep overall brightness and panel wear down.

## 10. Empty states and edge cases

| Situation | Behaviour |
|---|---|
| No Continue watching data | Hide the whole section, label included. ↓ from Favourites goes to Apps. |
| No media session | Hide the mini player. The Now playing category shows "Nothing playing" (52 / 300 title only). |
| Weather unavailable or older than 3 h | Hide the weather line; the clock stays. |
| No favourites yet | Show the first 5 apps in alphabetical order as favourites until the user pins some. |
| Every favourite removed | Hide the whole section, label included; the first 5 apps don't come back. Focus starts on Continue watching. If that's hidden too, nothing is focused: ↑ goes to Controls and ↓ to Apps. |
| Long names | Favourites truncate at 360 px, Continue titles at 420 px, app names at 360 px, with an ellipsis. Detail row values truncate at 420 px. |
| Many favourites | The row scrolls sideways, keeping focus at least 120 px from the edges. |
| Input disconnected while selected | The status changes to "No signal" without moving focus. |
| Smart-home backend unreachable | The Living room category shows its title and the line "Can't reach the living room right now". There are no rows. |
| First launch | Default theme Automatic, colour from what's on Off, dim when idle 2 min. |

## 11. Accessibility

- The focused item must always be visible and obvious (§5.4). Never hide focus during animations.
- Every icon-only button needs a spoken label (pause, previous, next, −, +, switches).
- Announce category and screen changes for TalkBack ("Controls, Living room").
- Text contrast should be 4.5:1 or above, including over the glow (§8).
- Pointer remotes: every focusable thing should also respond to hover and click, and the edge hints should act as buttons.
