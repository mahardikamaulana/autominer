# Changelog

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
