# Penscribe

By saun_dere

A Scribble-style handwriting keyboard for Android pen tablets. Write with your pen in any
text field and, when you pause, your handwriting turns into typed text. Edit with pen
gestures: scratch out words, add or remove spaces, and join or split words.

Handwriting recognition runs on the device. Penscribe never sends what you write anywhere.

## Features

| Gesture | What it does |
|---|---|
| **Write** in any text field | Becomes typed text when you pause, with spacing and punctuation handled for you: "Hello, world.", "(word)", "well-known", "don't" |
| **Scratch** back and forth over words | Deletes them |
| **Wavy line** up and down over words | Deletes them. In empty space it's read as writing ("mmm") |
| **Vertical line** between two words | Joins them (removes the space) |
| **Vertical line** inside a word | Splits it (adds a space) |
| **⊔ space mark**: down, across, **hold** at the bottom-right corner until an orange dot appears, then up | Types a space where you drew it, or at the cursor in an empty field. Without the hold it's read as a "u" |

**Palm rejection:** only the pen writes. A palm or finger resting on the screen while you
write is ignored, and can't interrupt or erase a stroke in progress.

### Options

On Penscribe's setup screen:

- **Floating writing pad.** Tapping a text field opens a writing pad you can drag anywhere by
  its header, instead of the bottom bar. Useful when a field sits at the screen edge, under
  your hand, or somewhere awkward to write. Text goes in at the cursor. On the pad, scratching
  over ink rubs it out, scratching an empty pad deletes the last word, and the ⊔ mark types a
  space. The pad only inks with the pen, so a resting hand doesn't draw. Writing directly in
  fields still works while the pad is on.
- **Boox fast ink** (Boox tablets only, on by default). The e-ink display draws your pen's
  line itself as you write, so it keeps up with the nib instead of trailing behind. The status
  box under the switch shows whether it's working. It checks itself: if the display isn't
  drawing your strokes, it switches off and normal ink takes over, without losing anything.
  The first stroke of each writing session is drawn normally, because Android only hands the
  pen to Penscribe once that stroke has started.
- **Password fields.** Android doesn't allow pen writing in password fields, so choose what
  Penscribe does there:
  - **Penscribe's typing keypad** (default): a plain keypad with letters, numbers and
    symbols, or a number pad for PINs. Penscribe stays your keyboard, so the pen is back as
    soon as you leave the field. No suggestions, and nothing typed is stored.
  - **Switch to my other keyboard:** hands over to the keyboard you used before Penscribe.
    Android doesn't let Penscribe switch itself back, so you return to it yourself.

## Requirements

- **Android 14 or newer.** Pen writing in text fields was added in Android 14.
- **A pen the system reports as a stylus.** Most active pens are (Wacom EMR, USI, S Pen).
- **Internet, once,** to download the handwriting model for your language.

Developed and tested on a Boox Note Air6 C. Other Android 14+ pen tablets should work but
haven't been tested yet. Reports welcome.

## Install

Download the APK from [Releases](../../releases) and open it on your tablet. Android will
ask you to allow installs from that source the first time.

Or build it yourself: open this folder in a recent Android Studio, let Gradle sync, connect
your tablet with USB debugging on, and click **Run**.

## Set up

Open Penscribe. The setup screen walks you through it:

1. **Open keyboard settings** and turn on *Penscribe handwriting*. Android warns that any
   keyboard can read what you type; Penscribe only reads your pen strokes.
2. **Choose keyboard** and pick Penscribe.
3. Set your handwriting language as a language tag (`en-US`, `en-GB`, `de`, `fr`, …) and tap
   **Save**. The model downloads once; after that everything works offline.
4. Write in the **Try it** box.

Penscribe is a pen-only keyboard. When you tap a field with your finger, a small bar offers
space, delete and enter, plus **⌨** to switch back to your usual keyboard for typing.

## Troubleshooting

**No ink appears when writing in a text field.**
Check that Penscribe is the active keyboard (setup screen, step 2). If it is, Android's
pen-writing setting may be off. With the tablet connected to a computer, run:

```
adb shell settings put secure stylus_handwriting_enabled 1
```

**Writing scrolls the page instead of drawing ink.**
Your pen is being reported as a finger, so Android doesn't start pen writing.

**Ink appears to one side of the pen, or a gesture doesn't trigger.**
Turn on **Show pen diagnostics** at the bottom of the setup screen. While writing, an orange
crosshair marks where Android reports the pen, with the coordinates, and each gesture-shaped
stroke pops up what Penscribe measured (direction changes, corner hold time). Please include
these in bug reports.

**After typing a password, I'm still on the other keyboard.**
That happens with the "switch to my other keyboard" option: Android doesn't let a keyboard
switch back by itself once it has handed over. Use the other keyboard's switch key (the globe
or keyboard icon) or the keyboard button in the navigation bar, or choose Penscribe's typing
keypad on the setup screen instead.

**Nothing happens in a particular app.**
Apps that draw their own text fields (some Flutter apps, games, some web editors) don't
support pen writing or editing gestures. That has to be fixed in the app.

### Boox tablets

- **Fast ink.** If ink flickers, lands in the wrong place, or the status box says it switched
  itself off, turn **Boox fast ink** off and on to try again, or leave it off. Logs:
  `adb logcat -s PenscribeFastInk:* RawInputReader:*`.
- **Refresh mode.** In the Boox app optimisation settings for Penscribe, choose the fastest
  refresh mode so the ink keeps up with the pen.
- **Boox pen features.** If Boox's own pen shortcuts or floating toolbar take over the pen in
  some apps, turn them off for those apps.

## Privacy

- Your handwriting is recognised on the device by Google's
  [ML Kit Digital Ink Recognition](https://developers.google.com/ml-kit/vision/digital-ink-recognition).
  Your strokes and the recognised text are processed on the device and are not sent to Google.
- Penscribe itself has no servers, analytics or accounts, and never sends what you write anywhere.
- ML Kit does contact Google: it downloads the language model, checks for model updates, and
  sends Google performance and usage metrics about the recognition library. This is why the
  app has internet permission. See Google's
  [ML Kit Terms & Privacy](https://developers.google.com/ml-kit/terms) for details.

## Known limitations

- **Text goes in at the cursor,** not exactly where you wrote.
- **Writing on top of existing words can edit them.** "mmm" or "www" written over words
  deletes them, and "l", "I" or "1" written through a word splits it. Write in clear space.
- **Top guess only.** Penscribe always takes the recogniser's best match and doesn't offer
  alternatives yet.
- **Not yet supported:** circle to select, and a gesture for starting a new line.

## How it works

1. Android 14 added **stylus handwriting**. When the active keyboard declares
   `supportsStylusHandwriting`, Android notices the pen starting to write on a text field and
   hands the pen strokes to the keyboard instead of the app.
2. `PenscribeIme` accepts the session and puts a transparent `InkView` in the ink window
   the system provides. Some themes make that window "floating" (shrunk and centred), so
   Penscribe forces it back to full screen and maps pen events through screen coordinates.
3. 650 ms after the pen lifts, the strokes go to ML Kit. The best match is typed at the
   cursor, with spacing decided by `Spacing`.
4. Before that, each stroke is checked for gestures (`ScratchDetector`):
   - A **back-and-forth** stroke rubs out unrecognised ink under it, or sends Android's
     `DeleteGesture` to delete the words under it.
   - A **wavy** stroke on its own tries `DeleteGesture` and, if there's no word there, is
     recognised as writing instead.
   - A **vertical line** sends `JoinOrSplitGesture`, but only when it lies inside a line of
     text. Penscribe asks the field for its line positions (`CursorAnchorInfo` visible line
     bounds), so a line anywhere else stays an "l", "I" or "1".
   - A **⊔** with a 300 ms hold at its corner sends `InsertGesture` with a space, falling back
     to the cursor when it's not over text.
5. The **floating pad** is the keyboard's own view, in a keyboard window stretched to cover
   the screen. `onComputeInsets` reports that the keyboard takes up no space (so the app isn't
   resized) and that only the pad's rectangle is touchable, so everything else reaches the app.
6. **Boox fast ink** (`FastInk`, `BooxInk`): on Boox tablets, the Onyx pen SDK's `TouchHelper`
   has the e-ink controller draw the live line over the pad, or over the whole screen during a
   writing session. Penscribe still uses its own pen points; the SDK only draws the preview and
   reports pen-downs, which is how Penscribe checks it's working. All Onyx calls are in
   `BooxInk`, created only on Boox, and `PenscribeApp` opens the hidden APIs the SDK needs.
7. 1.5 s after the last stroke, the session ends and the pen goes back to tapping and scrolling.

### Project structure

| File | What it does |
|---|---|
| `PenscribeIme.kt` | The keyboard service: handwriting session, floating pad, password keypad or hand-off, recognition, gestures |
| `InkView.kt` | Draws the ink, records strokes, shows the hold dot and diagnostics |
| `InkStroke.kt` | One pen stroke: points, timings, bounds |
| `InkRecognizer.kt` | ML Kit wrapper: model download and recognition |
| `ScratchDetector.kt` | Recognises gesture strokes from their shape |
| `PasswordKeypad.kt` | The typing keypad for password fields |
| `Spacing.kt` | Decides when a recognised word needs a space before it |
| `SettingsActivity.kt` | Setup checklist, language, options and a box to try writing in |
| `FastInk.kt` | Boox fast ink: when to switch it on and off, self-check, status |
| `BooxInk.kt` | The only file using the Onyx Boox pen SDK |
| `PenscribeApp.kt` | Opens the hidden Android APIs the Boox SDK needs (Boox only) |
| `PadRoot.kt` | The floating pad's full-screen container |
| `Prefs.kt` | Saved settings |

### Tuning

| Constant | Where | Effect |
|---|---|---|
| `RECOGNIZE_DELAY_MS` | `PenscribeIme.kt` | Pause before ink becomes text. Lower is faster; raise it if long words get cut in two |
| `END_SESSION_DELAY_MS` | `PenscribeIme.kt` | How long after writing the pen goes back to normal touch |
| `SPACE_MARK_HOLD_MS` | `PenscribeIme.kt` | Hold time at the ⊔ corner |
| `MIN_REVERSALS` | `ScratchDetector.kt` | Direction changes for a back-and-forth scratch |
| `MIN_WAVES` | `ScratchDetector.kt` | Direction changes for a wavy scratch |

## Releasing

`.github/workflows/release.yml` builds a signed APK on GitHub. Pushing a tag such as `v1.0`
builds it and publishes it as a GitHub Release. You can also run it by hand from the
**Actions** tab, which just builds the APK and attaches it to the run.

**One-time setup:**

1. Create a release keystore if you don't have one: in Android Studio, **Build → Generate
   Signed App Bundle / APK → APK → Create new…**. Keep the `.jks` file and its passwords
   somewhere safe outside the repo: every future update must be signed with the same key.
2. Encode the keystore as text. In PowerShell:
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\release.jks")) | Set-Clipboard
   ```
   On macOS or Linux: `base64 -i release.jks | pbcopy` (or `base64 -w0 release.jks`).
3. In the GitHub repo, go to **Settings → Secrets and variables → Actions** and add:

   | Secret | Value |
   |---|---|
   | `KEYSTORE_BASE64` | The encoded keystore from step 2 |
   | `KEYSTORE_PASSWORD` | Keystore password |
   | `KEY_ALIAS` | Key alias (e.g. `key0`) |
   | `KEY_PASSWORD` | Key password |

**Each release:**

1. Increase `versionCode` (and update `versionName`) in `app/build.gradle.kts`, and commit.
2. Tag and push:
   ```
   git tag v1.0
   git push origin v1.0
   ```
3. The Release appears with `Penscribe-v1.0.apk` attached a few minutes later.

To sign a release build on your own machine instead, set the same values as the environment
variables `PENSCRIBE_KEYSTORE_PATH`, `PENSCRIBE_KEYSTORE_PASSWORD`, `PENSCRIBE_KEY_ALIAS` and
`PENSCRIBE_KEY_PASSWORD` before running `gradlew assembleRelease`.

## AI disclosure

Penscribe was built with some AI assistance. I directed the design and gestures, and built and tested
it on a real device (Boox Note Air 6c). Please report bugs through Issues.

## Licence

2026 saun_dere

Apache License 2.0. See [LICENSE](LICENSE).

Penscribe uses Google ML Kit and the Onyx Boox pen SDK, which are provided under their makers'
own terms and are not covered by this licence. It also uses
[HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) (Apache 2.0) on Boox tablets.
