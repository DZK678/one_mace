# Changelog

## 1.0.0 — Minecraft 1.21.1 (NeoForge and Fabric)

Initial release.

- World-wide quantity limits for any item, vanilla or modded. By default only one Mace can exist per world.
- Crafting is blocked at the limit: crafting table, 2x2 inventory grid, the vanilla Crafter, other machines that
  assemble shaped/shapeless recipes, and Create Mechanical Crafters and basin recipes (Create is optional).
- Every limited item carries a unique ID recorded in a per-world ledger; checks are constant-time.
- Slots free up automatically when a tracked item is destroyed (lava, fire, cactus, explosions, despawning, the void,
  `/kill`, tool breakage, Curse of Vanishing, `/clear`, creative-mode deletion), including items nested in shulker
  boxes, bundles and backpacks.
- Anti-duplication failsafe for dropped items, player inventories and opened containers.
- Creative mode: a middle-click clone of a tracked item is kept, under its own ID, while the world is below the
  limit, and removed once the limit is reached (the client's hotbar is re-synced at once, so no ghost stacks are
  left behind).
- `/itemlimit set` immediately scans online players, saved player data, loaded containers and dropped items for the
  item: existing copies are registered up to the limit, copies over the limit and duplicates are removed, and the
  real count is reported.
- `/itemlimit remove` also strips the tracking ID from loaded copies, so setting a limit again later does not flag
  them as duplicates.
- Admin commands: `/itemlimit set|remove|info|audit|advancement`.
- "One of a Kind" advancement (can be turned off) and optional chat alerts when a limited item is crafted.
- English and Ukrainian translations.
