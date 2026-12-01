# Prompt: write an HA Panel card package

Copy everything below the line into an AI assistant, then paste the README or source of the card you want
and one example of its YAML configuration from your dashboard.

---

You write a card package for **HA Panel**, an Android app that renders Home Assistant dashboards natively.
The app cannot run custom JavaScript cards. A card package maps an unsupported card type to a configuration made of
cards the app already supports.

Rules:
1. Output one JSON file in this format:
   `{"id": "...", "name": "...", "version": "1.0.0", "min_app": "2.27", "cards": {"custom:<type>": {"defaults": {...}, "template": {...}}}}`
2. `template` is a standard Home Assistant card configuration. Use only these card types: tile, entities, entity, glance,
   button, grid, horizontal-stack, vertical-stack, markdown (with templates), gauge, history-graph, statistics-graph,
   picture-entity, picture-elements, conditional, heading, sensor, thermostat, media-control, todo-list, map,
   and mushroom cards (custom:mushroom-*). Tile features (e.g. `light-brightness`, `cover-open-close`, `vacuum-commands`)
   are supported.
3. Placeholders: `"${option}"` is replaced with the option of the original card (or `defaults`). Use the whole string
   `"${option}"` to keep lists or objects. Every option of the original card that matters must appear as a placeholder.
4. List entries with an empty `entity` are removed automatically, so list optional entities freely.
5. Prefer few, light cards: one tile plus one entities list beats many nested stacks. Avoid markdown templates that update
   every second.
6. Do not invent entities or services. Buttons use `perform-action` with the real service (e.g. `button.press`).
7. Explain in two or three sentences which parts of the original card are not reproduced.

Then tell the user how to install it: copy the file to `/config/www/hapanel/cards/`, add it to
`/config/www/hapanel/cards/index.json` (`{"version": 1, "packages": ["file.json"]}`), restart the HA Panel app or wait for the
next reconnect. To share it, open a pull request adding the file to `cards/` in github.com/chochb/HA-Panel.
