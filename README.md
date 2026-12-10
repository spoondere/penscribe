# Penscribe

A Scribble-style handwriting keyboard for Android 14+ pen tablets. Write with the pen in
any text field and, when you pause, your handwriting turns into typed text. Scribble back
and forth over a word to delete it.

Prototype 0.1, built for a Boox Note Air6 C (Android 16).

## How it works

1. Android 14 added **stylus handwriting**. When the active keyboard declares
   `supportsStylusHandwriting`, Android notices the pen starting to write on a text field
   and hands the pen strokes to the keyboard instead of the app.
2. `PenscribeIme` accepts the session and puts a transparent `InkView` in the ink window
   that the system provides, so the strokes appear where you write.
3. 650 ms after the pen lifts, the strokes go to **ML Kit Digital Ink Recognition**, which
   runs on the device. The best match is typed at the cursor, with a space added if needed.
4. A wide back-and-forth stroke counts as a **scratch-out** (`ScratchDetector`). Over ink
   that hasn't been recognised yet, it rubs that ink out. Over text already in the field,
   it sends Android's `DeleteGesture` to delete the words underneath.
5. A wavy up-and-down stroke on its own also deletes the words under it. If there are no
   words there, it's read as writing ("mmm", "www").
6. A vertical line through a line of text adds a space there, or removes the space if it's
   drawn between two words (`JoinOrSplitGesture`). Penscribe asks the field where its lines
   of text are, so a line drawn anywhere else is read as an "l", "I" or "1".
7. A "⊔" space mark types a space: down, flat across, **hold at the bottom-right corner**
   until an orange dot appears (300 ms), then up. Without the hold it's read as a "u".
   Inside text, the space goes where you drew the mark; in an empty field or past the end
   of the text, at the cursor. Drawn straight after a
   word that's still being recognised, the space goes after that word.
8. Spacing follows typing conventions (`Spacing.kt`): "Hello, world.", "(word)",
   "well-known", "don't", "she said \"hi\"".
9. 1.5 s after the last word, the session ends and the pen goes back to tapping and scrolling.

| File | What it does |
|---|---|
| `PenscribeIme.kt` | The keyboard service: session handling, timing, committing text, scratch-out |
| `InkView.kt` | Draws the ink and records strokes |
| `InkRecognizer.kt` | ML Kit wrapper: model download and recognition |
| `ScratchDetector.kt` | Spots gesture strokes: scratch-outs (back-and-forth or wavy), vertical join/split lines and the ⊔ space mark |
| `Spacing.kt` | Decides when a recognised word needs a space before it |
| `SettingsActivity.kt` | Setup checklist, language choice and a box to try writing in |

## Build and install

1. Open this folder in Android Studio (Narwhal or newer) and let Gradle sync. Accept any
   suggested Android Gradle Plugin update.
2. On the Boox, turn on **Developer options → USB debugging** and connect it by USB.
3. Click **Run**. The Penscribe setup screen opens.

## Set up on the tablet

1. **Open keyboard settings** and turn on *Penscribe handwriting*.
2. **Choose keyboard** and pick Penscribe.
3. Leave the language as `en-US` or change it (e.g. `en-GB`, `ms`) and tap **Save**.
   The model downloads once, about 20 MB, then everything works offline.
4. Write in the *Try it* box.

The setup screen shows three checks. If the first two are ticked but
**"Pen writing in text fields is on"** isn't, turn on Android's handwriting setting
from a computer:

```
adb shell settings put secure stylus_handwriting_enabled 1
```

## Boox-specific notes

- **Refresh mode.** In the Boox *App Optimisation* (or refresh) settings for Penscribe,
  choose the fastest mode (*Speed* / *X mode*) so the ink keeps up with the pen.
- **Pen type.** This relies on the Boox pen being reported as a stylus, which it normally is.
  If writing in fields behaves like finger touches (scrolling instead of ink), that's the cause.
- **Boox features using the pen.** If Boox's own pen shortcuts or a floating toolbar take over
  the pen in some apps, turn them off for those apps.

## Limitations of this prototype

- **Typing.** The keyboard bar has only space, delete, enter and a ⌨ button to go back to your
  usual keyboard. Penscribe is for the pen.
- **Insertion point.** Text goes in at the cursor, not exactly where you wrote.
- **Unsupported apps.** Apps that draw their own text fields (some Flutter apps, games, some
  web editors) don't support pen writing or scratch-out. That has to be fixed in those apps.
- **Gestures.** Scratch-out and join/split only. Circle to select and new lines are next:
  Android has `SelectGesture` and `InsertGesture` for them.
- **"mmm" over text.** Writing "mmm" or "www" directly on top of existing words deletes them.
- **Recognition.** Penscribe always takes ML Kit's top guess and never offers alternatives.

## Ideas to tune

- `RECOGNIZE_DELAY_MS` in `PenscribeIme.kt`: lower for faster text, higher if long words get cut in two.
- `SPACE_MARK_HOLD_MS` in `PenscribeIme.kt`: how long to hold at the ⊔ corner (300 ms).
- `MIN_REVERSALS` and `minSwing` in `ScratchDetector.kt`: if words like "mm" get deleted, raise them.
