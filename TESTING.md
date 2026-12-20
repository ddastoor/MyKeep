# Testing MyKeep

All tests run headlessly on the JVM with [Robolectric](https://robolectric.org); no emulator or device is needed.

```bash
./gradlew :app:testDebugUnitTest          # unit, workflow and UI tests
./gradlew :app:recordRoborazziDebug       # also write screenshots to app/build/screenshots/
./gradlew :app:testDebugUnitTest -PlayoutLintStrict=false  # report layout-lint violations without failing
```

## Screenshot tour (`app/src/test/java/com/example/visual/ScreenshotTourTest.kt`)

Renders every screen with realistic seeded data (long titles, unbroken words, nested tags, many notes)
using [Roborazzi](https://github.com/takahirom/roborazzi) on Robolectric's native graphics, in 7 setups:

| Setup | Size | Notes |
|---|---|---|
| `phone` | 411×891dp | baseline |
| `phone_dark` | 411×891dp | dark theme |
| `small_phone` | 320×640dp | narrowest supported width |
| `phone_font150` | 411×891dp | 150% font scale |
| `small_phone_font200` | 320×640dp | 200% font scale (worst case) |
| `phone_landscape` | 891×411dp | expanded layout with navigation rail |
| `tablet` | 1280×800dp | expanded layout |

Images land in `app/build/screenshots/<setup>/<NN_screen>.png`. CI uploads them as the `ui-screenshots`
artifact on every run, so a PR's UI can be reviewed without installing it.

## Layout lint (`LayoutLint.kt`)

After each screenshot the semantics tree is checked for breakages that pixel diffs miss or that would churn
baselines while several people change the UI:

- `STACKED_TEXT` – text squeezed so narrow it renders about one letter per line.
- `CLIPPED_TEXT` – text cut off without an ellipsis.
- `SQUEEZED_ACTION` – a button crushed to a sliver by its neighbours.
- `OFFSCREEN_ACTION` – a button pushed outside the window where no scroll container can reach it.
- `UNLABELLED_ACTION` – a button with no text or content description, which a screen reader can only call "button".

`ThemeContrastTest` checks that every text colour in the light and dark themes, and on every note colour, reaches
WCAG AA contrast (4.5:1). The web app runs axe-core on its main screens in both themes (`web/tests/a11y.spec.ts`).

Violations fail the test (pass `-PlayoutLintStrict=false` to only report them) and are written to `app/build/screenshots/layout-lint.txt`.

## Local setup notes

- JDK 21 and an Android SDK with `platforms;android-37.0` (AGP downloads missing pieces when licences are accepted).
- A debug keystore at `./debug.keystore` (gitignored); create one with
  `keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"`.
- No emulator is needed; Robolectric downloads its Android runtime jars from Maven Central on first run.
