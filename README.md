# DisabledEnchants

A standalone Java 25 plugin for **Paper 26.2 and 26.3**. Disable enchantments by registry key, control where they can be obtained, and choose how existing items and anvil operations are handled. No NMS, reflection, external identity lookups, database, or required third-party plugin.

The default configuration disables **Mending** and **Frost Walker**. It removes those enchantments from recognized books and equipment, filters acquisition sources, and strips them from anvil results. Operators follow the same gameplay restrictions as everyone else.

Paper 26.3 is currently a **beta** release. The pinned compatibility targets are Paper **26.2 build 129 stable** and **26.3 build 140 beta**, checked on September 30, 2026. Future Paper builds should be verified before use.

## Installation

1. Use Paper 26.2 or 26.3 with Java 25 or newer.
2. Download `DisabledEnchants-1.0.0.jar` from [GitHub Releases](https://github.com/mrfloris/DisabledEnchants/releases), or compile it below.
3. Stop the server, place the JAR in `plugins/`, and start the server normally.
4. Wait for `Policy ready. Disabled enchantments: ...` in the console.
5. Edit `plugins/DisabledEnchants/config.yml` and `messages.yml`, then run `/disabledenchants reload`.

CMI and CMILib are optional. Their normal virtual anvil inventories are covered through Paper's inventory events. CMI API libraries are not required, and nothing is dispatched to CMI or LuckPerms. This plugin targets Paper, not Folia; use a complete restart for plugin installation or upgrades, not hot-loading or the server's `/reload`.

**Back up your world and inventories before enabling removal.** `STRIP` permanently removes the actual enchantment, including its gameplay effect and standard tooltip entry. Enabling it again does not restore previously removed enchantments or deleted villager offers.

## Players

Use `/disabledenchants` or `/denchants` to read the server's restrictions. Without the admin permission, all command arguments return the same disclosure-aware response and administrative tab suggestions are hidden:

```text
certain enchants are disabled on this server (frost_walker, mending)
```

With `disclose-to-players: false`, the response is:

```text
certain enchants are disabled on this server
```

Messages have a configurable prefix. There is no bypass permission. Depending on server settings, a contaminated anvil operation either produces a result without the forbidden enchantment or is blocked with:

```text
cannot merge this item, it has a disabled enchant on it
```

Allowed enchantments remain on mixed books and equipment. For example, a book with Mending and Sharpness IV keeps Sharpness IV. An enchanted book with no remaining enchantments keeps its item type, amount, custom name, lore and metadata; it is not deleted or converted to another material. Cosmetic text added by other plugins is preserved and is not treated as authoritative enchantment data.

## Administration

Permission: **`disabledenchants.admin`**, default `op`. The console can administer the plugin. The base command remains accessible so ordinary players receive the custom message; every admin route performs its own permission check.

| Command | Behavior |
| --- | --- |
| `/disabledenchants` | Admin status, first page of all enchantments, and help. Click an enchantment row to enable or disable it. |
| `/disabledenchants list [page]` | Paginated list of disabled enchantments. |
| `/disabledenchants list all [page]` | Paginated list of registered enchantments, including datapack entries. |
| `/disabledenchants disable <enchant>` | Disable an enchantment and save the policy. |
| `/disabledenchants enable <enchant>` | Enable an enchantment and save the policy. |
| `/disabledenchants status` | Disabled list, physical/virtual anvil modes and existing-item mode. |
| `/disabledenchants reload` | Validate and reload both YAML files. A failed reload keeps the current policy. |
| `/disabledenchants clean [player]` | Permanently clean an exact, locally online player's recognized item stacks. Defaults to the executing player; console must name a player. Works with `KEEP` too. |
| `/denchants ...` | Alias for every command above. |

Examples:

```text
/disabledenchants disable mending
/disabledenchants disable frost_walker
/disabledenchants disable looting
/disabledenchants enable minecraft:mending
/disabledenchants clean .BedrockPlayer
```

Names are case-insensitive. Vanilla names can omit `minecraft:`; custom enchantments use their exact namespaced key, such as `my_datapack:custom-enchantment`. Invalid and unknown enchantments are rejected. Player cleanup matches the real online username without remote lookups, preserves Floodgate prefixes, and does not use nicknames. The plugin performs no LuckPerms user operations.

Policy writes run on one background worker, use an atomic replacement, and are acknowledged only after saving. Concurrent changes receive a busy response. If `config.yml` was edited externally, commands refuse to overwrite it until it is reloaded. On a policy change, open anvil, merchant, enchanting, smithing and grindstone menus close to discard stale previews; online inventories are queued for checking. Item state remains on the server thread.

Invalid configuration at startup blocks player logins until a valid policy loads. Correct the YAML and run `disabledenchants reload` from the console. The console log includes the validation error.

## Configuration

The shipped [config.yml](src/main/resources/config.yml) contains comments for every setting. The [messages.yml](src/main/resources/messages.yml) controls chat text. Missing settings use the packaged defaults; invalid types, unsupported modes, unknown registry keys and out-of-range limits reject the complete reload.

```yaml
disabled-enchantments:
  - minecraft:mending
  - minecraft:frost_walker
disclose-to-players: true
anvil:
  mode: STRIP
  virtual-mode: STRIP
existing-items:
  mode: STRIP
```

Set `disabled-enchantments: []` to allow every enchantment.

### Anvils

Both `anvil.mode` and `anvil.virtual-mode` support:

| Mode | Behavior |
| --- | --- |
| `STRIP` | Keep vanilla's merge, repair and rename transaction, but remove all disabled enchantments from the result, including enchantments already on the first input. |
| `BLOCK` | Reject the complete operation if either input or the output contains a disabled enchantment. No custom ingredient consumption or XP charging occurs. |
| `ALLOW` | Exempt that anvil source. Global existing-item removal can still clean the result afterward. |

`virtual-mode` applies to locationless `ANVIL` inventories, including normal `/cmi anvil` inventories and aliases. Paper exposes the inventory's location, not the identity of the plugin that opened it, so the same setting applies to other locationless anvils. An implementation that supplies a physical location follows `anvil.mode`. A plugin with a completely custom GUI or its own delivery code needs separate integration.

In `STRIP`, vanilla still calculates the original anvil cost; this plugin does not recalculate XP costs or incompatibility rules. Result previews are filtered and extraction is rechecked for normal clicks, shift-click, number keys, offhand, drop, creative and cursor collection. A stale forbidden output is cancelled and refreshed before retry. Anvil input slots are excluded from general container sweeps so `BLOCK` can inspect their real contents. Existing inventory removal may already have cleaned the item before it was put in the anvil; use `existing-items.mode: KEEP` when retaining legacy items for rejection matters.

### Acquisition sources

All `sources.allow-*` settings default to **false**. False means the source cannot deliver disabled enchantments; true exempts it from source filtering, not from the existing-item policy.

| Setting | Coverage |
| --- | --- |
| `sources.allow-villager-trading` | Villagers, wandering traders and supported Paper merchants: newly acquired/restocked offers, existing offers on opening, and final purchase validation. |
| `sources.villager-trade-mode` | `REMOVE` hides contaminated offers. `STRIP` cleans outputs while preserving prices, ingredients, uses, demand, discounts and experience. |
| `sources.allow-loot-table-rewards` | Container loot through `LootGenerateEvent`, including supported plugin-generated container loot. |
| `sources.allow-enchanting-books` | Enchanting-table books: remove forbidden visible offers and filter the complete applied enchantment map. |
| `sources.allow-enchanting-items` | Enchanting-table equipment, with the same preview and completion enforcement. |
| `sources.allow-fishing-rewards` | Caught item rewards. |
| `sources.allow-mob-drops` | Non-player entity death drops; player-death inventories use the existing-item policy. |
| `sources.allow-crafting` | Crafting, smithing and grindstone output filtering and result checks. |

Filtering does not reroll rewards or villager offers. Loot keeps the original stack count and removes only forbidden enchantments. A blocked table operation that would grant no permitted enchantments is cancelled before lapis and XP consumption. Removing a visible forbidden offer can reduce the available table choices. An enchanting-table hint shows one enchantment; completion filtering also removes forbidden enchantments that were not in that hint.

A contaminated merchant purchase that appeared after the menu opened is cancelled without accepting payment, then the menu closes after the transaction unwinds. Reopen it to receive updated offers. Removed offers stay removed and are not reconstructed when an enchantment is enabled later. Custom recipes carrying forbidden enchantments can have shift-crafting blocked because vanilla can generate additional results beyond the displayed preview.

To intentionally allow Mending books from villagers while blocking anvils and enchanting tables, for example, use `sources.allow-villager-trading: true` **and** `existing-items.mode: KEEP`. `KEEP` also allows existing equipment's enchantment effects; it is a retention policy, not just a cosmetic option. For a complete default ban, retain `STRIP` and false acquisition settings.

### Existing items and performance

| Setting | Default | Behavior |
| --- | --- | --- |
| `existing-items.mode` | `STRIP` | `STRIP` removes recognized forbidden enchantments. `KEEP` preserves existing items and their effects. Explicit `/clean` still removes them. |
| `existing-items.scan-open-containers` | `true` | Include open physical storage inventories. Excludes merchant menus, workstation transactions, anvil inputs and other plugins' locationless GUI icons. |
| `existing-items.scan-interval-ticks` | `100` | Queue online-player sweeps approximately every five seconds at 20 TPS; valid range 1–72000. |
| `existing-items.players-per-tick` | `10` | Limit queued player scans per tick; valid range 1–1000. |
| `existing-items.max-nested-depth` | `16` | Recursion into bundle and block-container contents; valid range 1–32. Deeper contents are skipped until recognized separately. |

Checks include player storage, armor, both hands, ender chest, cursor, join, held-slot changes, swaps, pickups, drops, inventory changes, equipment changes, movement and use. Special guards prevent recognized Mending repairs and Frost Walker formation under `STRIP`; attack, mining and bow use check relevant equipment before proceeding. Command rewards and third-party inventory grants trigger queued checks through Paper's inventory slot events. Queued checks are deduplicated by UUID and inventory-session identity is revalidated before deferred changes.

This plugin cleans recognized live state. It does **not** scan offline player files or unloaded chunks, rewrite loot table JSON, unregister enchantments, hide cosmetic lore, or sanitize arbitrary private storage inside other plugins. Those items are handled when exposed through supported inventories/events. Other plugins that deliberately overwrite results after these handlers, bypass supported events, or implement enchantment effects independently need coordinated integration. Built-in Paper item size and exploit protections should remain enabled.

### Locale, colors and placeholders

Messages support [Adventure MiniMessage](https://docs.papermc.io/adventure/minimessage/format/) and CMI-style six-digit hex color shorthand:

```yaml
prefix: '{#33ccff}DisabledEnchants <dark_gray>» <reset>'
merge-blocked: '<red>cannot merge this item, it has a disabled enchant on it'
```

You can use MiniMessage decorations, gradients and colors. Legacy `&` colors and arbitrary CMILib color names are not parsed. Dynamic replacement values are inserted as literal text so player names, errors and enchantment keys cannot inject MiniMessage tags.

| Placeholder | Applicable messages |
| --- | --- |
| `{disabled}` | `player-disabled`, `status`, `reload-success`; disclosure is enforced for ordinary players. |
| `{enchant}` | `saved`, `unchanged`, `unknown-enchant`, `row-disabled`, `row-enabled`, `row-hover`. |
| `{state}` | `saved`, `unchanged` (`enabled` or `disabled`). |
| `{action}` | `row-hover` (`enable` or `disable`). |
| `{anvil}`, `{virtual}`, `{existing}` | `policy`. |
| `{page}`, `{pages}` | `page`. |
| `{player}` | `player-not-found`, `cleaned`. |
| `{count}` | `cleaned`, number of changed root item stacks, including nested contents. |
| `{error}` | `save-failed`, `reload-failed`. |

`none` and `hidden` are configurable plain replacement labels; `prefix` is prepended to chat messages. These are local message placeholders, not a PlaceholderAPI expansion. The plugin does not depend on PlaceholderAPI.

## Compile and verify

Requirements: **JDK 25+**, **Maven 3.9+**, and network access to Maven Central and Paper's Maven repository.

```sh
git clone https://github.com/mrfloris/DisabledEnchants.git
cd DisabledEnchants
mvn --batch-mode --no-transfer-progress clean verify
```

Install `target/DisabledEnchants-1.0.0.jar`. Paper and Adventure are provided by the server and are not bundled into the plugin. Tests and runtime probes are excluded from the production JAR.

Compile and test against the second pinned API:

```sh
mvn --batch-mode --no-transfer-progress -Dpaper.version=26.3.build.140-beta clean verify
```

The GitHub Actions matrix verifies both pinned APIs and uploads JAR artifacts. The release JAR is compiled against the older 26.2 API so the same artifact can load on both server versions. Review current docs, deprecations and server defaults whenever changing the pinned builds.

Release verification on September 30, 2026: **11 unit tests passed against each pinned API**, and the **same 26.2-built JAR passed 122 runtime assertions on each isolated server**, including clean startup and shutdown. Runtime checks use real server items, registries and event dispatch with player/inventory fixtures; they cover metadata preservation, nested containers, source filtering, permission and disclosure behavior, persistence/reload, alternate anvil extraction paths, stale results and unchanged transaction resources. CMI itself and connected-client interactions were not installed in these fixtures.

For repeatable isolated runtime verification, use the included runner after reviewing and accepting the [Minecraft EULA](https://aka.ms/MinecraftEULA):

```sh
python3 scripts/download-paper.py 26.2 129
python3 scripts/download-paper.py 26.3 140 --allow-beta
ACCEPT_MINECRAFT_EULA=true ./scripts/smoke-test.sh .scratch/paper/paper-26.2-129.jar
ACCEPT_MINECRAFT_EULA=true ./scripts/smoke-test.sh .scratch/paper/paper-26.3-140.jar
```

The download helper verifies official Paper builds against their SHA-256 checksums. The runner starts temporary localhost servers under ignored `.scratch/`, packages a separate test-only probe to exercise real Paper items, metadata, containers and event fixtures, then stops each server. It requires Python 3 and a completed `mvn verify` build, and does not use an existing server or world. The optional second argument selects a different plugin JAR. Passing automated probes does not replace testing your installed CMI build, client actions and third-party plugin stack on a staging server.

Before live deployment, exercise normal/shift/number-key/offhand/double-click/drop/creative anvil paths, full inventories, rapid clicks, reconnects, death and world changes, plugin shutdown, restart, mixed enchantments, component-heavy items, bundles/shulkers and the intended CMI anvil command. Verify allowed-source exemptions with both `KEEP` and `STRIP`, then confirm disclosure settings with a non-operator account.

Development discovery starts with the live [PaperMC documentation index](https://docs.papermc.io/llms.txt); exact APIs are checked against [Paper 26.2 Javadocs](https://jd.papermc.io/paper/26.2/) and [Paper 26.3 Javadocs](https://jd.papermc.io/paper/26.3/). The index is not copied into this repository.

## License

[MIT](LICENSE), copyright mrfloris.
