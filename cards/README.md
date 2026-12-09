# Card packages

HA Panel draws every dashboard card natively. Cards that the app does not know can be added as **card packages**:
a JSON file that builds the unknown card type from cards the app already supports (tile, entities, grid, button, markdown, …).
No app update is needed. Available from app 2.27.

## Two ways to add a package

1. **Your own package in Home Assistant** – copy the package file to `/config/www/hapanel/cards/` and list it in
   `/config/www/hapanel/cards/index.json`. The displays load it from `/local/hapanel/cards/` after the next connection
   (at most every 6 hours, or after an app restart). Local packages override catalog packages of the same card type.
2. **Pull request to this folder** – add your package here and to `index.json`. We test it on our displays (look and
   performance) and either merge it for everyone or explain why not. Packages we do not ship by default can still be
   kept in `community/` (not loaded automatically) for others who want to install them the first way.

Both ways use the same format. [PROMPT.md](PROMPT.md) is a ready-made prompt for an AI assistant to write a package for you.

## Format

```json
{
  "id": "my-package",
  "name": "Readable name",
  "version": "1.0.0",
  "min_app": "2.27",
  "cards": {
    "custom:some-card": {
      "defaults": { "icon": "mdi:robot-vacuum" },
      "template": {
        "type": "tile",
        "entity": "${entity}",
        "icon": "${icon}"
      }
    }
  }
}
```

- `template` is a normal card configuration. `"${key}"` is replaced by the option `key` of the dashboard card
  (falling back to `defaults`). A string that is only `"${key}"` keeps the value's type (lists, numbers, objects);
  inside longer text the value is inserted as text.
- List entries whose `entity` ends up empty are dropped, so optional entities can simply be listed.
- From app 2.52: a list entry that is only `"${key}"` and whose value is a list inserts the entries of that list (own
  rows, for example). An inserted entry with `conditions` (as in Home Assistant's conditional row, `{entity, state}` or
  `{entity, state_not}`) becomes a conditional row; without `entity` it shows a text row (`name`, `icon`, `text`).
- From app 2.52: entity rows understand `state_names` (`{"raw state or option": "shown name"}`; the original value is
  still sent), and a `vertical-stack` understands `collapse`: `{"after": 1, "expanded": false}` folds the cards from
  index 1 on under an arrow. Older apps ignore both.
- `visibility`, `grid_options`, `view_layout` and `card_mod` of the dashboard card are applied to the result.
- Built-in card types always win; a package cannot replace a card the app already draws.
- `index.json`: `{"version": 1, "packages": ["my-package.json"]}`.

## Catalog

| Package | Card types |
|---|---|
| [home-connect.json](home-connect.json) | `custom:home-connect-dishwasher-card`, `-dryer-card`, `-washer-card`, `-oven-card`, `-coffee-card` |
