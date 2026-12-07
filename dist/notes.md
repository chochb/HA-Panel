- Sonoff NSPanel Pro 86 Gen2: both relays as switches in Home Assistant (driver nodes `/sys/class/st_relay/relay1|2`;
  needs integration 2.4.1b1, which makes them writable after every boot). eWeLink doesn't see changes made by HA Panel.
  ([#15](https://github.com/chochb/HA-Panel/issues/15))
- Original interface (eWeLink, tablet launcher): HA Panel no longer takes the screen back when Android starts it as
  home screen (e.g. while the eWeLink launcher restarts); it hands over to the stored original home instead (with
  integration 2.4.1b1, switch once more after updating). ([#15](https://github.com/chochb/HA-Panel/issues/15))