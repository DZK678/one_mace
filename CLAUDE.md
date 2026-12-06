# Project: Global Item Limiter Mod

## 1. Repository Discovery (First Step)
Before writing any code, inspect `gradle.properties`, `build.gradle` (or `build.gradle.kts`), and `fabric.mod.json` / `neoforge.mods.toml` to determine:
- Minecraft version (target 1.21+ where `minecraft:mace` and `DataComponents` exist).
- Mod loader (Fabric or NeoForge) and mapping set.
- Existing dependencies (e.g., Create, JEI/REI, Cloth Config).

## 2. Core Architecture & Constraints
Do NOT scan all loaded chunks or offline player files on every server tick—this causes severe TPS drops. Use a **Hybrid Ledger + Deep Audit** architecture:

1. **UUID Stamping & `SavedData` Ledger (O(1) Runtime Checks):**
   - When a limited item is crafted, looted, or spawned, stamp a unique `UUID` into its `DataComponents.CUSTOM_DATA` (e.g., `itemlimiter:tracking_id`).
   - Store active item counts and tracked UUIDs in a world-level `SavedData` (`ItemLimitSavedData`), mapping `ResourceLocation` -> `{ limit: int, activeUuids: Set<UUID> }`.
   - All crafting and acquisition checks query this `SavedData` ledger in O(1) time.

2. **Destruction & Removal Tracking:**
   - Unregister UUIDs from `ItemLimitSavedData` whenever a tracked item is permanently destroyed: `ItemEntity` removal via lava, fire, cactus, void, explosion, despawn (`RemovalReason.DISCARDED` / `KILLED`), item breakage, or `/clear`.
   - **Nested Container Destruction:** When a container item (Shulker Box, Bundle, or modded backpack) is destroyed as an entity or block, recursively inspect its `DataComponents.CONTAINER` and `CUSTOM_DATA` / NBT before removal and unregister any tracked UUIDs inside it.

3. **Offline Players & Deep Container Reconciliation:**
   - Implement a recursive NBT/DataComponent scanner (`DeepItemScanner`) capable of traversing nested inventories (Shulker Boxes, Ender Chests, Create packages/vaults, Sophisticated Backpacks, etc.).
   - Run an offline player scan over `world/playerdata/*.dat` (using `NbtIo.readCompressed`) on server startup, player login/logout, and on-demand via `/itemlimit audit` to keep the ledger synchronized even if items were altered offline or by external mods.

4. **Blocking All Crafting & Autocrafters (Vanilla + Create + Modded):**
   - Hiding the output slot in `CraftingMenu` is NOT enough—it does not stop Vanilla `CrafterBlock`, Create `MechanicalCrafterBlockEntity`, or modded autocrafters.
   - Block crafting at the server recipe/execution level using Mixins:
     - Vanilla `ResultSlot` & `CraftingMenu` (prevent taking/shift-clicking when limit is reached; notify player).
     - Vanilla `CrafterBlock` (`dispenseFrom` / recipe assembly).
     - Create mod compatibility (soft-check `ModList` / `FabricLoader`): Mixin or event hook into Create's mechanical crafting / basin assembly so limited items cannot be assembled when `activeCount >= limit`.
   - **Failsafe Guard:** On `EntityJoinLevelEvent` (for `ItemEntity`) and player inventory change, if a limited item exists *without* a registered UUID in `SavedData` and `activeCount >= limit`, immediately delete/void the excess stack (unless spawned by an OP in Creative mode, configurable).

5. **Toggleable Advancement:**
   - Implement a custom `SimpleCriterionTrigger` (`ObtainedLimitedItemTrigger`) rather than a raw `inventory_changed` JSON trigger.
   - Check the config boolean `enableAdvancement` before awarding the advancement so server admins can toggle it dynamically.

## 3. Coding & Output Standards
- Include both `en_us.json` and `uk_ua.json` localization files for commands, warnings, and the advancement.
- Keep responses concise: output architectural plans as bullet points and modify files surgically without dumping unchanged code.