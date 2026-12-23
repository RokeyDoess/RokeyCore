# Configuration

Paper creates these files under `plugins/RokeyCore/` at first boot. Keep copies of customized files and edit alongside a staging test server. `/rokeycore validate` checks the read configuration. Reload validates the configuration as a bundle before applying it, and a failed reload leaves the running settings in place. Reload cancels active requests and closes RokeyCore inventory interfaces. Changing a command's registered alias names requires restart. An invalid command file at startup leaves administrative recovery commands available. Schema 1 uses defaults for missing keys and preserves the existing files. Files with newer schema versions are rejected.

| File | Settings and defaults |
|---|---|
| `config.yml` | `modules.economy`, `modules.teleportation`, `modules.merchants`, and `modules.spawn-protection` are enabled. Merchants require the RokeyCore economy. A travel branch with zero fees can run with economy disabled. Spawn protection uses the canonical spawn independently. |
| `economy.yml` | `starting-balance: '0c'`, `maximum-balance: '10000g'`, `maximum-payment: '100g'`, `allow-offline-payments: true`. Caps must accommodate existing balances and pending refunds. `backup-interval-minutes: 1440`, `backup-retention: 7`. Zero disables the schedule. `statistics-zone: UTC` sets calendar boundaries. |
| `economy.yml` → `currency` | `singular` and `plural` set Vault names, both defaulting to silver. `show-zero: false` hides empty denominations. Each of `gold`, `silver`, and `copper` has an ASCII `abbreviation` and a Minecraft named or hex `color`. Defaults are `g` gold, `s` gray, and `c` copper. |
| `economy.yml` → `leaderboard.hidden-accounts` | Defaults to `[tax]` to hide QuickShop's default tax account, including a virtual `[tax]` account. List other account names or UUIDs to hide from `/baltop`. Use `[]` to show all accounts. |
| `teleportation.yml` | `spawn` and `player` each have `enabled`, `cost`, `warmup-seconds`, `cooldown-seconds`, `cancel-on-move`, `cancel-on-damage`, `cross-dimension`, and `safe-destination`. Defaults are free, warmups of 2 and 3 seconds, cooldowns of 15 and 30 seconds, with the flags enabled. `player.here-cost` separately prices reverse requests. `player.request-expiration-seconds: 60` and `player.request-interval-seconds: 5` limit requests. |
| `merchants.yml` | `selection: quotas` draws distinct offers per list. `combined` draws `offer-count` from one pool. `price-swing-percent` accepts 0–100. `refresh-minutes: 0` disables automatic refresh. Configure `inventory.size`, `title`, `header`, `decoration`, and optional zero-based `offer-slots` below the header row. |
| `spawn-protection.yml` | `radius: 32` and `shape: circle` or `square`. `hostile-spawning`, `hostile-targeting`, `hostile-damage`, `pvp`, `indirect-pvp`, `explosion-blocks`, and `explosion-entities` are independently enabled. `allowed-hostile-spawn-reasons` accepts Bukkit spawn reason names, for example `SPAWNER` and `SPAWNER_EGG`. |
| `commands.yml` | Each command accepts `enabled`, `aliases` as a list, and `subcommands` as a map of action names to booleans. Use `aliases: []` to remove all aliases. `/rokeycore reload` remains available for recovery. Use keys such as `merchant.subcommands.editor-delete-list: false` to disable an editor action. |
| `messages.yml` | `normal`, `accent`, and `error` default to gray, dark gray, and red. The accent colors `/baltop` account names and short notifications. The leaderboard title and ranks are white, with gold for first place. Monetary amounts use their denomination colors. The optional MiniMessage `prefix` defaults to empty and the previous built-in `[RokeyCore]` prefix is retired on upgrade. Other MiniMessage keys include `merchant-header`, `merchant-instructions`, `merchant-sold-out`, and `merchant-preview-title`. Optional `error-template` accepts `<detail>`. `notify-online-recipient` defaults to true and `notify-offline-recipient` defaults to false. |

The canonical spawn location is in `data/spawn.yml` and stores world UUID, world name, position, and orientation. Travel checks the exact destination and fails when the world is unavailable. Destination checks cover world border, standing and head clearance, solid ground, liquids, and common hazardous blocks. A player destination that moves during the warmup invalidates the request. The requester pays and receives the cooldown for either direction. Fee exemptions and other exemptions are independent permissions.

Spawn protection covers the full height of the configured world. Combat and explosion rules apply to the affected location, including projectiles and explosions that cross the boundary. For potion effects, protections apply to harmful splash and lingering effects when the player source is known. Survival damage, ordinary building, containers, redstone, passive spawns, and wandering trader spawns continue under normal rules.

## Stock lists

A new trader draws 22–26 offers from 330 ordinary items. Each list is shuffled independently and sampled without replacement. The bundled prices are estimates in silver per bundle. Check them against your economy before opening the shop to players.

| List | Items | Trades per merchant |
|---|---:|---:|
| `junk` | 56 | 10 |
| `building_blocks` | 182 | 8 |
| `tools` | 36 | 0–2 |
| `armor` | 20 | 0–2 |
| `food` | 36 | 4 |

On upgrade, the unchanged three-offer demo switches to these defaults and keeps the original `general.yml` without a quota. Customized setups keep their existing files. Choose **Add missing defaults** in `/merchant editor` to install only missing lists. Combined mode includes them immediately. Choose **Trades per list** to set separate counts.

Every file in `stock-lists/` contains a single list. Use lowercase IDs made of letters, numbers, underscores, and hyphens. Each offer key is unique inside its list. These prices are illustrative.

```yaml
enabled: true
offers:
  sand:
    enabled: true
    material: SAND
    quantity: 16
    price: '12s50c'
    stock: 128
  lantern:
    material: SEA_LANTERN
    quantity: 8
    price: '40s'
    stock: 64
```

`item` can hold a Bukkit-serialized item or base64 Paper item bytes and preserves the full item, including enchantments, potion data, lore, and item components. `name` optionally supplies an offer label. Quantity must fit in one native stack. Stock must be a whole number of bundles. Every enabled offer needs an explicit price, including `0c` for a free offer. The price range endpoints are rounded half-up to copper before uniformly drawing an integer in that range.

Merchants retain generated offers, prices, and stock by entity UUID. Right-click opens the shop. Left-click buys one bundle, and shift-left-click buys whole bundles up to one native stack. Stock updates for other viewers. An inventory with inadequate space declines the whole purchase. Restock restores inventory quantities. Refresh replaces offer selection, prices, and quantities. Interval-based refresh takes place on the next interaction. Generated offers retain their previous configuration until refreshed.

## In-game stock editor

Open `/merchant editor` to browse stock lists. Click a list, then an offer, to open its editing controls. Use the inventory buttons to edit values, preview stock, and manage lists and offers. Hold an item before opening the editor to add a new offer or replace its item. New lists, added offers, and duplicates start disabled.

Choose **Trades per list** to edit the counts on the current page together, or **Trades per merchant** inside a list. For example, `/merchant editor quota junk 10` activates per-list selection and draws ten distinct junk offers. Enter `0-2` in a count field or use `/merchant editor quota tools 0-2` to give each trader an equal chance of zero, one, or two tools. Each list rolls independently on generation or refresh. In `merchants.yml`, use `tools: '0-2'` under `quotas`. A fixed zero excludes the list. Disabling a list pauses its quota. At least one enabled list must have a positive maximum. If every minimum is zero, a trader can roll no offers. **Combined pool** draws one total across all enabled lists, retaining the individual counts for later.

The editor sizes the inventory to fit the sum of all active maximums, up to 45 trades plus the header. If you use custom slots, the editor keeps them unless you check **Replace custom slots with automatic layout**. Preview a sample from the editor, then use `/merchant refresh` while targeting an existing trader to apply the new selection to it. A single-list preview samples that list even if it is excluded from the live roll.

| Editor action | Arguments |
|---|---|
| `browse` | `[list] [page]`. Use `-` to page through lists. |
| `quota` | `<list> <count>` or `<list> <min-max>` |
| `combined` | `<total>` |
| `defaults` | Confirm in the dialog. |
| `create-list` | `<list>` |
| `rename-list` | `<old> <new>` |
| `enable-list` | `<list> <true\|false>` |
| `delete-list` | `<list>`, then the confirmation link |
| `add`, `item`, `delete` | `<list> <offer>` |
| `duplicate` | `<list> <offer> <copy>` |
| `quantity` | `<list> <offer> <quantity> [new-stock]` |
| `price`, `stock`, `enabled` | `<list> <offer> <value>` |
| `preview` | `[list]` |

The editor validates prospective selection capacity and checks for changes to the affected file before writing. In quota mode, adjust quota references before renaming or deleting a required list. Preview uses sample offers and accepts no purchases. Normal game traders retain vanilla movement, spawning, and despawning.
