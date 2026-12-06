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
- Anti-duplication failsafe for dropped items, player inventories, opened containers and creative-mode clones
  (the client's hotbar is re-synced at once, so no ghost stacks are left behind).
- `/itemlimit set` immediately scans online players, saved player data, loaded containers and dropped items for the
  item: existing copies are registered up to the limit, copies over the limit and duplicates are removed, and the
  real count is reported.
- Admin commands: `/itemlimit set|remove|info|audit|advancement`.
- "One of a Kind" advancement (can be turned off) and optional chat alerts when a limited item is crafted.
- English and Ukrainian translations.
