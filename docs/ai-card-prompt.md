# Prompt for AI card builds

Used by `.github/workflows/ai-card-build.yml` and by contributors (see CONTRIBUTING.md). Same text as the wiki page *Contributing cards*.

```text
You are adding native support for a Home Assistant Lovelace card to HA Panel, an Android app (Kotlin, no WebView,
no Compose; classic Android Views) that renders Lovelace dashboards natively on Shelly Wall Displays
(X2: Android 8.1, 32 bit; X2i/XL: Android 11). Repository: this working copy of github.com/chochb/HA-Panel.

Card to add: <CARD TYPE, e.g. custom:my-card>
Reference: <URL of the card's source code and version, plus example YAML>

Goal: the card must look and behave like the original in the HA frontend (same layout, sizes, colours from the
active HA theme, tap/hold/double-tap actions, more-info), for every option the original supports.

Rules
1. Read first: raster/CardRegistry.kt (CardType interface), karten/hacs/VacuumCard.kt and one similar existing
   card, app/Capabilities.kt, changes.json (top entries). Follow their structure and naming. Code comments may be
   German like the rest of the code base.
2. Study the original card's source (render code, config/defaults, styles, getGridOptions, translations). Rebuild
   it; do not invent options. Sizes: CSS px map 1:1 to dp.
3. Create app/src/main/java/io/github/chochb/hapanel/karten/hacs/<Name>Card.kt (built-in HA cards: karten/)
   with `object <Name>Card : CardType`: `types`, `specs` (JSON with "keys" = every config option of the
   original, "values" for enums, "superfluous" for options without effect), `defaultSize`/`minSize` as in
   getGridOptions, `create()` returning a View or null for an unusable config.
   KDoc on the object: card name, source repo + version you rebuilt, measured sizes.
4. Register it in CardRegistry.ALL. Never register a type twice.
5. Reuse existing helpers (theme/, ui/, verbindung/, moreinfo/, features/) for theme values, entity state,
   formatting, icons, actions and dialogs. Search before writing new helpers.
6. Translations: ship the card's own strings as an asset JSON if it has them; otherwise use HA translations
   already available in the app. No hard-coded user-facing language.
7. No new Gradle dependencies. Keep each file under ~800 lines.
8. Add unit tests in app/src/test/java/io/github/chochb/hapanel/ for parsing, templates or maths you added.
9. Add a new entry at the TOP of changes.json:
   {"version": "<current versionName>", "date": "<today>", "kind": "card", "type": "<card type>", "text": "<one sentence>"}
   Do not change versionName/versionCode in app/build.gradle.kts.
10. Run `./gradlew testDebugUnitTest assembleDebug` and fix everything until it passes.
11. Commit on branch card/<card-type-without-custom:> with message "Card: <card type>" and open a pull request
    against chochb/HA-Panel main using .github/PULL_REQUEST_TEMPLATE.md. List any options you could not
    rebuild and why. If you cannot open the PR yourself, print the PR title and body.
```
