# Contributing

Thanks for helping! Most contributions are **new or improved cards**.

- Full guide, checklist and a **prompt for AI coding assistants**:
  [Wiki › Contributing cards](https://github.com/chochb/HA-Panel-Integration/blob/main/docs/wiki/Contributing-Cards.md)
- The prompt is also in [docs/ai-card-prompt.md](docs/ai-card-prompt.md).
- No time to build it? Open a [card request](https://github.com/chochb/HA-Panel/issues/new?template=card_request.yml).
  Maintainers can hand it to an AI build (label `ai-build`), which opens a pull request.

## Pull request path

1. Fork, branch `card/<card-type>` (or `fix/<topic>`) from `main`.
2. `./gradlew testDebugUnitTest assembleDebug` passes locally; CI runs the same.
3. New entry at the top of `changes.json`. Do not bump `versionName`/`versionCode`.
4. Open the PR with the template, including screenshots HA vs. HA Panel.
5. Maintainer reviews, merges and releases.

Integration changes (Python, Home Assistant side) go to
[HA-Panel-Integration](https://github.com/chochb/HA-Panel-Integration).
