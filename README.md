# Global Item Limiter

Set world-wide quantity limits for any item. By default, only **one Mace** can exist per world.

**Minecraft 1.21.1 · NeoForge** · Server-side logic · Works with or without **Create 6**

## Features

- **Global limits for any item:** limit any item ID, vanilla or modded, to a maximum number of copies per world.
- **Crafting is blocked at the limit:** crafting table and 2x2 inventory grid (the result preview is hidden),
  the vanilla Crafter, other machines that assemble shaped/shapeless recipes, and Create Mechanical Crafters
  and basin recipes.
- **Lightweight tracking:** each limited item gets a unique ID that is recorded in a per-world ledger.
  Checks are constant-time; the mod never scans the world every tick.
- **Slots free up automatically** when a tracked item is destroyed: lava, fire, cactus, explosions, despawning,
  the void, `/kill`, tool breakage and `/clear`. This includes items inside shulker boxes, bundles and backpacks.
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

The config file is `config/itemlimiter.json`. It is created the first time the server starts.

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
- Items lost in ways the mod cannot detect (for example `/setblock` over a chest) are found by the next
  `/itemlimit audit`. The audit only frees items whose last-seen location it actually inspected, so items in
  unloaded chunks are never freed by mistake.

## Building from source

Requires JDK 21.

```bash
./gradlew build                                   # build/libs/itemlimiter-1.0.0.jar
./gradlew runGameTestServer                       # in-world GameTests
./gradlew runGameTestServer -PwithCreate=true     # same, with Create 6 installed
./gradlew runClient -PwithCreate=true
```

## License

[MIT](LICENSE) © DZK678
