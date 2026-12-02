# AGENTS.md — ShellaTV Engineering & Animation Lock Rules

> **CRITICAL DIRECTIVE (LOCKED BY OWNER — DO NOT MODIFY):**
> The D-Pad scroll physics, focus styling, EPG transition timing, Hold-OK state gate, and Release build configuration introduced in **ShellaTV v1.2.0** are **PERMANENTLY LOCKED**. Any AI agent, swarm worker, or contributor working on this repository **MUST NOT** alter, "enhance", or replace any of the locked animation/navigation behaviors documented below unless explicitly instructed by the repository owner.

---

## 1. Locked Animation & Focus Rules (`MainActivity.kt` & `PlayerScreen.kt`)

1. **NO Scale, Color-Tween, Crossfade, or Ripple Animations on Focus/Scroll:**
   - **NEVER** add `animateColorAsState`, `animateFloatAsState`, `graphicsLayer { scaleX / scaleY }`, `Crossfade`, or `AnimatedVisibility` to `ChannelListRow`, `CreamPill`, `EpgScheduleBox`, or the `PlayerScreen` transition.
   - **NEVER** wrap rows or pills in Material3 `Surface` or attach default Material3 Ripple focus indications (`indication = null` is mandatory). Translucent focus ripples and elevation shadows create ugly "shadow focus" halos on Android TV GPUs.
   - All card and row surfaces (`IvoryCard = #FFFDF9`, `LatteSurface = #FAF5EC`, `SelectedRowBg = #F3E8D6`, `CreamBorder = #D6C7B2`) **MUST** remain opaque over the `CreamGradient` background.

2. **Locked Channel List Scroll Spec (`TvChannelListBringIntoViewSpec`):**
   - Keep `TvChannelListBringIntoViewSpec` (`tween(durationMillis = 70, easing = LinearOutSlowInEasing)` with `1.15f` row lookahead margin) provided via `LocalBringIntoViewSpec` on `LazyColumn`.
   - Keep `ChannelListRow` at fixed `54.dp` height and keyed by unique `item.channel.id` (never `channel.url`).
   - Keep `LazyListState(0, 0)` keyed by `remember(selectedCategory)` so switching tabs resets scroll cleanly on the first frame.

3. **Locked State Isolation & EPG Settle (`55ms`):**
   - `focusedChannelState` and `previewChannelState` **MUST** remain stored as `MutableState<Channel?>` objects without reading `.value` inside `SimpleTvApp`, ensuring D-Pad movement never recomposes the whole screen or `LazyColumn`.
   - Keep `buildEpgSnapshots(...)` precomputed on `Dispatchers.Default` and keep the `55ms` settle in `EpgScheduleBox` so rapid D-Pad scrolling stays completely free of layout jitter.

4. **Locked Top-Bar <-> Channel-List D-Pad Routing:**
   - Top category bar **MUST** remain a non-lazy `Row` with `horizontalScroll(rememberScrollState())` inside a `Modifier.weight(1f)` container.
   - Pressing `DPAD_DOWN` on **any** top pill (`Nasional TV`, `Favorit`, `Berita ID`, `US News`, `Semua`, `+ Tambah Playlist`, `Refresh`) **MUST** route focus directly into the visible channel list (`moveFocusToChannelList`).
   - Pressing `DPAD_UP` on channel `#01` (`index == 0`) **MUST** route focus back to the currently active category tab (`moveFocusToActiveTab`).

5. **Locked Hold-OK Dialog Gate (`ChannelOptionsDialog`):**
   - Holding `OK` (`KEYCODE_DPAD_CENTER` / `KEYCODE_ENTER`) opens `ChannelOptionsDialog` with `"☆ Tambah ke Favorit"` / `"★ Hapus dari Favorit"` first, `"⬆ Pindahkan ke Atas"` second, and `"Tutup"` third.
   - Keep the `armedByFreshPress` (`repeatCount == 0` required) key gate inside `ChannelOptionsDialog` — **NEVER** replace it with a `delay(...)` timer. No button inside the modal may fire until the user releases the initial Hold-OK and performs a brand-new press.

6. **Locked Preview -> Fullscreen Flow & Release APK Packaging:**
   - Keep **1st OK = Live Preview** in the top-right box and **2nd OK on the same channel = Fullscreen** (`PlayerScreen`), with `Back` restoring focus to the last watched channel.
   - Always build and distribute **Release APKs** (`.\gradlew.bat :app:assembleRelease`) with `isDebuggable = false` and `signingConfigs.getByName("debug")` so Android TV runs full AOT/JIT release performance while allowing seamless in-place APK upgrades.
