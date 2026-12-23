# Commands and permissions

Every command checks `rokeycore.command.<command>`. Each administrative subcommand also checks `rokeycore.command.<command>.<subcommand>`. Aliases use the canonical command's permissions. Commands listed as Player default to all players. Admin permissions default to operators. LuckPerms can override either default. Disable a command or action in `commands.yml` to remove access through its aliases and Paper namespace.

| Command | Default aliases | Default | Usage |
|---|---|---|---|
| `/balance` | `/bal`, `/money` | Player | `[player]`. Inspecting another account requires `rokeycore.balance.others`, default Admin. |
| `/baltop` | `/balancetop` | Player | `[page]` |
| `/pay` | | Player | `<player> <amount>` |
| `/paytoggle` | | Player | Toggle incoming payments. |
| `/transactionhistory` | `/transactions`, `/history` | Player | `[page]` |
| `/economystats` | `/ecostats` | Player | `[today\|7d\|30d\|all]` |
| `/spawn` | | Player | Travel to canonical spawn. |
| `/setspawn` | | Admin | Save the current location and orientation as canonical spawn. |
| `/tpa` | `/tpask` | Player | `<player>` |
| `/tpahere` | | Player | `<player>` |
| `/tpaccept` | `/tpyes` | Player | `[player]` |
| `/tpdeny` | `/tpno` | Player | `[player]` |
| `/tpcancel` | | Player | Cancel an outgoing request or active teleport. |
| `/tptoggle` | | Player | Toggle incoming requests. |
| `/eco` | `/economy` | Admin | Economy administration. |
| `/merchant` | `/merchants` | Admin | Merchant administration. Purchasing uses `rokeycore.merchant.purchase`, default Player. |
| `/spawnprotection` | | Admin | `status`, `visualize`, or `reload`. Visualization is personal and rate-limited. |
| `/rokeycore` | `/rcore` | Admin | Configuration, diagnostics, and recovery. |

## Economy administration

- `give <player> <amount> [reason]`, `take <player> <amount> [reason]`, `set <player> <amount> [reason]`, and `reset <player>`. Add `--` before a reason beginning with a denomination-like token.
- `history <player> [page]`, `stats <player> [period]`, `overview [period]`, and `transaction <id>`.
- `reverse <id>`, `freeze <player>`, and `unfreeze <player>`.
- `export`, `backup`, `import essentials [dry-run|apply]`, and `status`.

Use `/eco import essentials` to discover and import balances in one step. See the [migration guide](migration.md#balance-import) for staged copies and skipped records.

Known offline names and UUIDs work for existing accounts. Authorized `give` and `set` can initialize a known player or an explicit UUID. Frozen accounts cannot send or receive ordinary monetary transactions. Administrators can adjust and reverse balances within account constraints.

## Merchant and root administration

- `/merchant editor [operation]`, `preview [list]`, `inspect`, `refresh`, `restock`, `reload`, and `validate`. Target a nearby wandering trader for inspect, refresh, and restock.
- `/rokeycore help`, `status`, `version`, `debug`, `validate`, and `reload [module]`.
- `/rokeycore pending` and `resolve <id> <delivered|refund>` review interrupted payments.
- `/rokeycore importspawn [group] [dry-run|apply]` and `importtrades [list] [dry-run|apply]` discover the original plugin data automatically. With no list specified, `importtrades` scans the entire trade folder.

Use `/merchant prices` as an admin with QuickShop-Hikari using RokeyCore through Vault. The command writes `plugins/RokeyCore/exports/shop-prices-<uuid>.csv` with material, quantity, and price per bundle in silver. It excludes buying, unlimited, frozen, free, and custom item listings and includes no owner or location data. It does not change prices. The permission is `rokeycore.command.merchant.prices`.

Stock editor actions additionally check `rokeycore.command.merchant.editor.<action>`, default Admin. See the [action list](configuration.md#in-game-stock-editor).

## Teleport exemptions

These permissions default to false for every player. Grant individually with LuckPerms. Each uses the prefix `rokeycore.teleport.bypass.`.

| Suffix | Effect |
|---|---|
| `cost`, `warmup`, `cooldown` | Bypass the applicable requirement for the requester. |
| `dimension`, `safety` | Permit cross-world travel or skip destination safety checks for the requester. |
| `move`, `damage` | Exempt the participant from that event's cancellation. A player destination still has to remain in place. |
| `toggle`, `rate` | Allow sending to someone who disabled requests, or bypass the interval between requests. |

To troubleshoot overlapping names, use Paper's `/rokeycore:<command>` for registered RokeyCore commands. Startup logs report labels that were already occupied when RokeyCore registered.
