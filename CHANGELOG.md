# Changelog

## v1.2.4 — 2026-12-26

### Added
- **Simplified Chinese.**
- **Translating the mod now takes only 14 short lines.** See [TRANSLATING.md](TRANSLATING.md) to add your language.
- **The help text and replies of `/autominer` can be translated,** and each player on a server sees them in their own language.

### Fixed
- **`/autominer` no longer turns off achievements.** The game treated it as a cheat, even for just viewing the settings.

### Changed
- **Miner names now use the game's own item names.** In languages without a translation, the item part of the name is no longer in English.
- Ten English miner names changed to match the game, for example Diamond Auto Miner is now Pearlescent Diamond Auto Miner.

## v1.2.3 — 2026-12-26

Works with both Necesse 1.4.1 builds: the normal one and the "new-renderer" beta.

### Fixed
- **The game no longer crashes on the loading screen with the normal version of Necesse 1.4.1.** v1.2.2 only worked on the "new-renderer" beta.
- **Miners assigned to a settlement no longer crash the normal version of the game or its dedicated server.**
- **The mod list no longer shows a dependency warning for this mod when Mod Settings Lib is installed and enabled.**

## v1.2.2 — 2026-12-25

Targets Necesse 1.4.1. Older game versions should stay on v1.2.1.

### Fixed
- **The game no longer crashes on startup with Necesse 1.4.1.**
- **Turning Require Fuel back on now stops miners that were running on free fuel.** Before, they kept mining until the free fuel ran out, up to 10 minutes at 10x fuel duration, even after a reload.
- **Selling miners no longer makes free coins.** Every miner used to sell for 100 coins, even one made from 25 stone. The value now follows the recipe cost.
- **Command suggestions keep the whole command.** `/autominer fuel t` now completes to `/autominer fuel true`.
- **Multiplayer clients now see the server's fuel setting on miners,** also without the settings library.
- Miners show cracks while being mined, can be clicked on their upper half, play a sound when opened and no longer block light.
- Recipe tooltips show the miner's name instead of text like `tech.AUTOMINERSTONETECH`.
- **"Do until" no longer overshoots after a world loads.** Chests counted as empty for the first seconds, so a miner could make a full batch although the settlement already had enough.
- Miners that ran out of fuel no longer send network updates all the time, which helps servers with many miners.
- The settings library link in the README now points to the right mod.

### Performance
- **"Do until" recipes no longer slow down settlements with many miners.** All miners in a settlement now share one stock count instead of each checking every chest and miner.
- **Less stutter when many miners catch up after you were away.** Missed production is worked out in one go and spread over several moments when needed.
- Miners with full output no longer retry on every game tick.

### Changed
- **Fuel Skull miners always make 5 skulls per skull burned when fuel is required,** whatever the speed and fuel duration settings, like wood miners. Output at default settings is the same as before.
- Miners are now listed under crafting stations.
- Removed the "keep fuel running" button from miners. It only burned logs while the miner was idle.

## v1.2.1 — 2026-11-10

### Fixed
- **Settlement recipe limits now stop auto miners.** Before, a miner added to a settlement kept mining for as long as it had fuel, whatever its settlement recipe said. Miners now follow the recipe:
  - **Do X times**: makes exactly X crafts. Each finished craft lowers the count by one.
  - **Do until N**: stops once the settlement holds N of the item, counting storage and items waiting in workstations. Starts again when the stock drops below N.
  - **Do forever**: keeps mining, as before.
- **Settlers stop delivering logs to a miner once its limit is met.** Deliveries start again when the miner has work to do.
- **Settlers no longer make empty crafting trips to miners.**
- **"Do until" counts each miner's real output.** The game was counting each miner as holding about 1,000 crafts it hadn't made, so a "do until" recipe for that item counted as already done.

### Changed
- **Settlement miners with no recipes now stay idle,** like vanilla workstations. Add a recipe (for example **Do forever**) to keep one running. Miners that are not part of a settlement still run whenever they have fuel.
- **Settlers keep 5–10 logs in each miner, down from 5–50,** the same as the vanilla forge. Fewer logs are left sitting in a stopped miner.
- Raising a recipe count restarts an idle miner within about a second. A craft that has already started always finishes, so no fuel is wasted when a limit is reached.

## v1.2.0 — 2026-11-07
- Added 9 wood auto miners:
  - Oak, Birch, Maple, Spruce, Pine, Palm and Willow, made at the Workstation.
  - Dryad and Deadwood, made at the Demonic Workstation.
- Wood miners are crafted only from their own sapling: 40 each, or 90 for Deadwood.
- With fuel required, wood miners always make 5 logs per log burned, whatever the speed and fuel duration settings.

## v1.1.2 — 2026-11-07
- Settings changed through CustomSettingsLib now apply right away. Multiplayer clients follow the server's settings.
- A free-fuel burn can no longer carry over through a reload once fuel is required again.
- Fuel Skull now burns for 2x a log's duration (was 5x).
- Removed the unused endgame-miner toggle.

## v1.1.1 — 2026-10-31
- Added the Leather auto miner.

## v1.1.0 — 2026-10-31
- Updated for Necesse 1.3.3.
- Added 5 Fallen Workstation endgame miners: Crystal Essence, Radiated Essence, Pristine Gear, Fuel Skull and Ascended Crystal (Shard).
- Fuel Skull can be burned as high-density fuel.
- The mining speed multiplier now goes up to 10x.
- Added an item tooltip for auto miners.

## v1.0.1 — 2026-08-27
- Fixed an infinite tick loop when fuel is not required.

## v1.0.0 — 2026-08-23
- First release of Autominer Fix.
