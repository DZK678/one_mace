# Project: Global Item Limiter Mod

## 1. Repository Layout (Multi-Loader, MC 1.21.1, Mojang mappings everywhere)
Before writing any code, inspect `gradle.properties` (all versions live there), the root `build.gradle`, and
`neoforge/src/main/templates/META-INF/neoforge.mods.toml` / `fabric/src/main/resources/fabric.mod.json`.

- `common/` — 90%+ of the code: tracking, ledger, audit, commands, config, advancement, **all mixins**
  (`itemlimiter.mixins.json`, `itemlimiter.create.mixins.json`). Compiled against vanilla via ModDevGradle
  `neoFormVersion`; must never import `net.neoforged.*` or `net.fabricmc.*`.
- `neoforge/` — `ItemLimiterNeoForge` (@Mod, event listeners), `NeoForgePlatformHelper`, GameTests in `src/gametest`.
- `fabric/` — `ItemLimiterFabric` (Fabric API events), `FabricPlatformHelper` (Transfer API), GameTests in `src/gametest`.
- Common sources/resources are compiled into each loader jar (MultiLoader `commonJava`/`commonResources` configurations).
- Loader-specific calls go through `platform/PlatformHelper` (Java `ServiceLoader`, `META-INF/services` in each loader):
  config dir, `isModLoaded`, username cache, item storage of stacks/blocks/entities.
- Loader events are forwarded to plain methods in `tracking/TrackingEvents`. Anything with no event on one loader is a
  common mixin instead (despawn/damage, container close, creative slot edits, Curse of Vanishing, breakage, `/clear`).
- The active `MinecraftServer` is kept in `LimitManager` (set on server starting, cleared on stopped). Fabric's
  `SERVER_STARTING` runs **before** levels exist: do not touch `SavedData` there.
- Mixin selectors must exist on both loaders. NeoForge patches some vanilla signatures (e.g. `ItemStack#hurtAndBreak`
  takes `LivingEntity` instead of `ServerPlayer`): list both selectors with an argument-less handler. Create targets are
  `@Pseudo`, `remap = false`; never put a Minecraft class name in their descriptors (use regex selectors).
  One target class per mixin when the method's intermediary name differs per class (e.g. `assemble` is
  `method_17727` in ShapedRecipe but `method_17729` in ShapelessRecipe): Fabric's dev GameTests run with Mojang names
  and will NOT catch this, so check `remapJar` output for "Conflict mapping" / "Cannot remap" warnings.
- Build: `./gradlew build` → `build/libs/itemlimiter-{neoforge,fabric}-1.21.1-<version>.jar`.
  Tests: `./gradlew test` (headless JUnit 5 in `common/src/test`: pure logic only, e.g. `LimitMath`, config
  `parse`/`toJson`, the ledger; never bootstrap the game), `./gradlew :neoforge:runGameTestServer [-PwithCreate=true]`
  and `./gradlew :fabric:runGametest`. Manual QA checklist: `TESTING.md`.
- Every Minecraft-version-specific value (MC/Java version, mappings, loader/API versions, Gradle plugin versions,
  Create artifacts, publish game versions) lives in `gradle.properties`; build scripts stay version-agnostic.

## 1a. Branching & Releases
- **One branch per Minecraft target** (`main` = newest, plus `1.21.1`, `1.21.4`, ...). A port changes
  `gradle.properties` and the version-specific code only. No preprocessor/Stonecutter macros.
- Fix bugs on the oldest affected branch, then `git cherry-pick -x <sha>` onto each newer branch; resolve API drift
  there in the cherry-pick commit.
- **Release:** bump `mod_version` in `gradle.properties` → add a `## <mod_version> — Minecraft <mc>` section at the
  **top** of `CHANGELOG.md` → commit → `git tag v<mod_version>+<minecraft_version>` (e.g. `v1.0.1+1.21.1`) →
  `git push origin <tag>`. `.github/workflows/release.yml` checks tag/version/changelog match, runs
  `./gradlew test build`, and only then runs `publishMods` with the top changelog section (secrets `MODRINTH_TOKEN`,
  `MODRINTH_PROJECT_ID`, `CURSEFORGE_TOKEN`, `CURSEFORGE_PROJECT_ID`). Release each branch with its own tag.

## 2. Core Architecture & Constraints
Do NOT scan all loaded chunks or offline player files on every server tick—this causes severe TPS drops. Use a **Hybrid Ledger + Deep Audit** architecture:

1. **UUID Stamping & `SavedData` Ledger (O(1) Runtime Checks):**
   - When a limited item is crafted, looted, or spawned, stamp a unique `UUID` into its `DataComponents.CUSTOM_DATA` (e.g., `itemlimiter:tracking_id`).
   - Store active item counts and tracked UUIDs in a world-level `SavedData` (`ItemLimitSavedData`), mapping `ResourceLocation` -> `{ limit: int, activeUuids: Set<UUID> }`.
   - All crafting and acquisition checks query this `SavedData` ledger in O(1) time.

2. **Destruction & Removal Tracking:**
   - Unregister UUIDs from `ItemLimitSavedData` whenever a tracked item is permanently destroyed: `ItemEntity` removal via lava, fire, cactus, void, explosion, despawn (`RemovalReason.DISCARDED` / `KILLED`), item breakage, Curse of Vanishing, `/clear`, or a creative-mode slot overwrite (`handleSetCreativeModeSlot`, diffed deep before the slot is replaced).
   - **Nested Container Destruction:** When a container item (Shulker Box, Bundle, or modded backpack) is destroyed as an entity or block, recursively inspect its `DataComponents.CONTAINER` and `CUSTOM_DATA` / NBT before removal and unregister any tracked UUIDs inside it.

3. **Offline Players & Deep Container Reconciliation:**
   - Implement a recursive NBT/DataComponent scanner (`DeepItemScanner`) capable of traversing nested inventories (Shulker Boxes, Ender Chests, Create packages/vaults, Sophisticated Backpacks, etc.).
   - In singleplayer, skip `playerdata/*.dat` files whose stored name matches the host but whose UUID differs (stale backups).
   - Run an offline player scan over `world/playerdata/*.dat` (using `NbtIo.readCompressed`) on server startup, player login/logout, and on-demand via `/itemlimit audit` to keep the ledger synchronized even if items were altered offline or by external mods.

4. **Blocking All Crafting & Autocrafters (Vanilla + Create + Modded):**
   - Hiding the output slot in `CraftingMenu` is NOT enough—it does not stop Vanilla `CrafterBlock`, Create `MechanicalCrafterBlockEntity`, or modded autocrafters.
   - Block crafting at the server recipe/execution level using Mixins:
     - Vanilla `ResultSlot` & `CraftingMenu` (prevent taking/shift-clicking when limit is reached; notify player).
     - Vanilla `CrafterBlock`: `dispenseFrom` assembly only checks the strict threshold (`active + count > limit`) and
       stamps an unregistered UUID; the UUID is registered in `dispenseItem` for that exact stack. Never register
       during preview/assembly.
     - Create mod compatibility (soft-check `LoadingModList` / `FabricLoader`, reflectively in `CreateMixinPlugin`): Mixin or event hook into Create's mechanical crafting / basin assembly so limited items cannot be assembled when `activeCount >= limit`.
   - **Failsafe Guard:** On `EntityJoinLevelEvent` (for `ItemEntity`) and player inventory change, if a limited item exists *without* a registered UUID in `SavedData` and `activeCount >= limit`, immediately delete/void the excess stack (unless spawned by an OP in Creative mode, configurable).

5. **Toggleable Advancement:**
   - Implement a custom `SimpleCriterionTrigger` (`ObtainedLimitedItemTrigger`) rather than a raw `inventory_changed` JSON trigger.
   - Check the config boolean `enableAdvancement` before awarding the advancement so server admins can toggle it dynamically.

## 3. Coding & Output Standards
- Include both `en_us.json` and `uk_ua.json` localization files for commands, warnings, and the advancement.
- Keep responses concise: output architectural plans as bullet points and modify files surgically without dumping unchanged code.