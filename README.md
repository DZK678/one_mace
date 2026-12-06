# Global Item Limiter

Set world-wide quantity limits for any item. By default, only **one Mace** can exist per world.

**Minecraft 1.21.1 · NeoForge and Fabric** · Server-side logic · Works with or without **Create 6**

One codebase, two jars: use `itemlimiter-neoforge-1.21.1-<version>.jar` on NeoForge (21.1.1+) and
`itemlimiter-fabric-1.21.1-<version>.jar` on Fabric (Loader 0.16+ with [Fabric API](https://modrinth.com/mod/fabric-api)).
No other library mods are needed.

## Features

- **Global limits for any item:** limit any item ID, vanilla or modded, to a maximum number of copies per world.
- **Crafting is blocked at the limit:** crafting table and 2x2 inventory grid (the result preview is hidden),
  the vanilla Crafter, other machines that assemble shaped/shapeless recipes, and Create Mechanical Crafters
  and basin recipes.
- **Lightweight tracking:** each limited item gets a unique ID that is recorded in a per-world ledger.
  Checks are constant-time; the mod never scans the world every tick.
- **Slots free up automatically** when a tracked item is destroyed: lava, fire, cactus, explosions, despawning,
  the void, `/kill`, tool breakage, Curse of Vanishing, `/clear` and deleting it in the creative inventory.
  This includes items inside shulker boxes, bundles and backpacks.
- **Anti-duplication failsafe:** dropped items, player inventories and opened containers are checked.
  Untracked copies over the limit and duplicated copies are removed.
- **Admin tools:** commands to set limits, see where every tracked copy was last seen, and run a full audit.
- **"One of a Kind" advancement** for obtaining a limited item (can be turned off).
- **Optional craft alerts:** announce in chat when a limited item is crafted.

## Commands

All commands require permission level 2 (operator).

| Command | Description |
|---|---|
| `/itemlimit set <item> <max_count>` | Add or change a limit (saved to the config) |
| `/itemlimit remove <item>` | Remove a limit and its tracking data |
| `/itemlimit info <item>` | Show the active count and limit, and where each tracked copy was last seen |
| `/itemlimit audit` | Full scan of online players, saved player data, loaded containers and entities |
| `/itemlimit advancement <true\|false>` | Turn the "One of a Kind" advancement on or off |

## Configuration

The config file is `config/itemlimiter.json` (same format on both loaders). It is created the first time the server starts.

```json
{
  "enableAdvancement": true,
  "allowCreativeBypass": false,
  "broadcastCraftAlert": true,
  "limits": {
    "minecraft:mace": 1,
    "minecraft:elytra": 2
  },
  "_examples": {
    "create:wand_of_symmetry": 1,
    "minecraft:totem_of_undying": 3
  }
}
```

| Option | Default | Description |
|---|---|---|
| `enableAdvancement` | `true` | Grant the "One of a Kind" advancement when a player obtains a limited item |
| `allowCreativeBypass` | `false` | Let creative-mode players ignore limits |
| `broadcastCraftAlert` | `true` | Announce in chat when a limited item is crafted |
| `limits` | `{"minecraft:mace": 1}` | Item ID → maximum number allowed in the world (`0` bans the item) |

Keys that start with `_` are ignored, so `_examples` is only a template. Move an entry into `limits` to enable it,
or use `/itemlimit set`.

## How it works

- Every limited item gets a UUID stored in its custom data (`itemlimiter:tracking_id`). The UUIDs are recorded
  in the world's saved data (`data/itemlimiter_ledger.dat`).
- Dropped items are checked when they spawn, player inventories once per second, and containers when a player
  closes them. Splitting a stack of a tracked item is allowed.
- In singleplayer, a `playerdata/*.dat` file that has the host's name but a different UUID (for example one copied
  from a multiplayer backup) is ignored by audits, so it cannot collide with the host's own items.
- Items lost in ways the mod cannot detect (for example `/setblock` over a chest) are found by the next
  `/itemlimit audit`. The audit only frees items whose last-seen location it actually inspected, so items in
  unloaded chunks are never freed by mistake.

## Building from source

Requires JDK 21. The project is a multi-loader Gradle build with Mojang mappings everywhere:

| Directory | Contents |
|---|---|
| `common/` | All loader-independent code (tracking, ledger, audit, commands, config, mixins), compiled against vanilla Minecraft |
| `neoforge/` | NeoForge entry point, event wiring, `IItemHandler` capability access, NeoForge GameTests |
| `fabric/` | Fabric entry point, Fabric API event wiring, Transfer API (`ItemStorage`) access, Fabric GameTests |

```bash
./gradlew build
# -> build/libs/itemlimiter-neoforge-1.21.1-1.0.0.jar
# -> build/libs/itemlimiter-fabric-1.21.1-1.0.0.jar
#    (also in neoforge/build/libs/ and fabric/build/libs/; the fabric *-dev.jar there is not a release jar)

./gradlew :neoforge:runGameTestServer                   # NeoForge GameTests
./gradlew :neoforge:runGameTestServer -PwithCreate=true # same, with Create 6 installed
./gradlew :fabric:runGametest                           # Fabric GameTests
./gradlew :neoforge:runClient                           # or :fabric:runClient
```

## Publishing to Modrinth and CurseForge

Releases are uploaded with [mod-publish-plugin](https://modmuss50.github.io/mod-publish-plugin/). One command
publishes both jars (NeoForge and Fabric, Minecraft 1.21.1, release channel), with the top section of `CHANGELOG.md` as
the changelog. Pushing a `v<mod_version>+<minecraft_version>` tag does this in CI (`.github/workflows/release.yml`):

```bash
./gradlew build publishMods                          # upload both jars
./gradlew build publishMods -PpublishDryRun=true     # validate everything, upload nothing
```

| Variable | Description |
|---|---|
| `MODRINTH_TOKEN` | Modrinth personal access token (scope: create versions) |
| `MODRINTH_PROJECT_ID` | Modrinth project ID or slug |
| `CURSEFORGE_TOKEN` | CurseForge API token |
| `CURSEFORGE_PROJECT_ID` | Numeric CurseForge project ID |

Each value is read from a Gradle property (`-PMODRINTH_TOKEN=…` or `~/.gradle/gradle.properties`), then an
environment variable, then a `.env` file in the repository root (`KEY=value` per line; `.env` is git-ignored, never
commit tokens). None are needed for `./gradlew build`; only the publish tasks fail when one is missing.

Declared dependencies: Fabric API is **required** on Fabric; Create is **optional** on both loaders
(`create` on NeoForge, `create-fabric` on Fabric).

## License

[MIT](LICENSE) © DZK678
