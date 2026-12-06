# Testing

## Automated

| Command | What it covers |
|---|---|
| `./gradlew test` | Headless JUnit 5 tests in `common/src/test` (no game bootstrap, seconds): limit math, split vs duplicate detection, config parsing/ID filtering, ledger aggregation and persistence. Run by CI on every push/PR and before every release. |
| `./gradlew :neoforge:runGameTestServer [-PwithCreate=true]` | In-world GameTests (crafting, Crafter, creative, destruction, nested containers, audits; Create 6 with the flag). |
| `./gradlew :fabric:runGametest` | Same GameTests on Fabric. Uses Mojang names at runtime, so also check `remapJar` output for new "Conflict mapping" / "Cannot remap" warnings (the `hurtAndBreak` one is expected). |

Logic that needs no world (arithmetic, parsing, bookkeeping) belongs in a unit test; anything touching `ItemStack`,
registries or a level belongs in a GameTest.

## Manual in-game QA checklist

Run before each release, on **both loaders**, on a dedicated server **and** in singleplayer, with the default config
(`minecraft:mace` limit 1) plus `/itemlimit set minecraft:enchanted_golden_apple 16` for a stackable item. Watch the
server log: every register/void/free is logged with `[itemlimiter]`. After each section, `/itemlimit info <item>` must
show the real number of copies in the world.

### 1. Stack splitting (stackable items)
- [ ] Split a tracked stack of 16 (right-click half, drag-split, number keys) into several slots and a chest: nothing is
      removed, `info` stays at 16.
- [ ] Drop part of a split stack and pick it back up: still 16, no duplicate message.
- [ ] Eat some apples: `/itemlimit audit` lowers the count (adjusted) instead of flagging the remaining halves.
- [ ] Obtain a real duplicate of a split stack (e.g. creative middle-click copy as a survival player via a second
      client, or a dupe from a test mod): only the excess over 16 is removed, from the copy, never the original.

### 2. Crafting & Create 6.x contraptions / mixins
- [ ] Crafting table and 2x2 grid: the first mace can be taken (including shift-click); at 1/1 the result slot stays
      empty and the player gets a message. The recipe book / JEI / EMI preview does not register anything.
- [ ] Vanilla Crafter (redstone-powered) at 0/1 dispenses exactly one mace and registers it once; at 1/1 it dispenses
      nothing.
- [ ] With Create 6.x installed: Mechanical Crafters and basin recipes producing a limited item stop at the limit; the
      contraption does not jam into a broken state and resumes once a slot is freed.
- [ ] Without Create installed both loaders start without mixin errors (Create mixins are skipped).

### 3. Container destruction scanning
- [ ] A tracked mace inside a shulker box: blow up / burn / void the shulker box (as an item and as a placed block):
      the slot is freed (`info` 0/1, log says "destroyed by ...").
- [ ] Break a chest holding the mace: it drops normally and stays tracked (nothing freed, nothing voided).
- [ ] Lava, fire, cactus, explosion, despawn (5 min), `/kill @e[type=item]`, tool breakage, Curse of Vanishing on death,
      `/clear`: each frees the slot.
- [ ] Offline player: log out with the mace, `/itemlimit audit` from another account still counts it; edit the player
      file to hold a second untracked mace: the next audit/login voids it.

### 4. Creative cloning & deletion
- [ ] Middle-click clone of a tracked mace while the world is below its limit: the clone is kept under a new ID.
- [ ] Middle-click clone at the limit: the clone disappears at once and no ghost item stays in the hotbar.
- [ ] Trash slot, "Destroy All Items", picking up and closing the inventory: each frees the slot (also for a mace inside
      a shulker box or bundle).
- [ ] Moving a tracked item between creative tabs/slots keeps it tracked (same count, no message).
- [ ] With `allowCreativeBypass: true`, creative players are never voided or deduplicated.

### 5. Advancement toggle
- [ ] Obtaining a limited item grants "One of a Kind" (crafting, pickup, Crafter output collected).
- [ ] `/itemlimit advancement false`, revoke it with `/advancement revoke @s only itemlimiter:obtained_limited_item`,
      obtain the item again: not granted. Turn it back on: granted on the next pickup. The setting survives a restart.

### 6. Nested containers (Bundles & Shulker Boxes)
On 1.21.1 bundles need the `bundle` experimental data pack; from 1.21.2 they are standard and have the selection UI.
- [ ] A mace inside a bundle inside a shulker box, in a player inventory and in a chest: `/itemlimit audit` finds it
      (`info` shows "in Bundle" / "in Shulker Box").
- [ ] An untracked second mace hidden in a bundle (player inventory) and in a shulker box (chest) at 1/1: the audit
      voids it from inside the container without destroying the container or its other contents.
- [ ] 1.21.2+: scroll the bundle selection UI to the mace and take it out / put it back; insert into a full bundle.
      The count stays 1/1, no duplicate message, no client/server desync (reopen the inventory to confirm).

### 7. Crafter & hoppers at the limit boundary
- [ ] Crafter at 0/1 outputting into a **full** container or hopper: the mace is dropped/held as vanilla does and is
      registered exactly once (1/1), never lost and never counted twice.
- [ ] Crafter at 1/1: pulsing it repeatedly produces nothing and consumes no ingredients.
- [ ] Hopper chain moving a tracked mace into a full chest and through a hopper minecart: stays 1/1, nothing voided.
- [ ] Hopper picking up an untracked mace dropped at 1/1: it is voided (logged), the hopper keeps working.

### 8. Ground item pickup at the limit boundary
- [ ] At 1/1, drop the tracked mace and walk over it with a full inventory, then with a free slot: it is never voided,
      it stays on the ground until there is room and is then picked up still tracked.
- [ ] Two players at the item at once: exactly one gets it, `info` stays 1/1.
- [ ] A **stackable** tracked item (16/16) split on the ground into two entities: both halves can be picked up, merged
      and re-dropped without anything disappearing.
- [ ] An untracked copy spawned at the limit (`/summon item ...`) is voided **when it appears** (log line + count
      unchanged), not silently when a player walks over it.

### 9. Live limit change (`/itemlimit set`, `/reload`)
- [ ] Hold 16 tracked apples on the cursor in an open chest GUI, then from the console `/itemlimit set
      minecraft:enchanted_golden_apple 8`: the excess is removed and the cursor/slots are re-synced at once (close and
      reopen: no ghost items, no item returns).
- [ ] Same while dragging the stack across slots of an open container, and with the stack inside a shulker box in that
      container.
- [ ] Lower the mace limit to 0 while a player holds it: it is removed and `info` shows 0/0; raise it back to 1: a new
      mace can be crafted.
- [ ] `/reload` does not re-read `config/itemlimiter.json` (limits change through `/itemlimit set` or a restart):
      after `/reload` limits, ledger counts and the advancement setting are unchanged, and nothing is voided.
