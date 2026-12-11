# Production migration and rollback

Run the full procedure on an isolated copy before the maintenance window. Maintain a frozen snapshot of the old economy while staging and reconciling balances.

1. Announce the physical coin redemption deadline. Finish any coin redemption using your existing process before removing Coins.
2. Back up the complete server, including worlds, player data, EssentialsX data, QuickShop data, LuckPerms, JustJobs, Coins, and merchant configurations. Export or independently total the current balances.
3. Stop the production server through its normal administrative controls. Keep players out during the migration.
4. Install RokeyCore and Vault. Remove or disable the old economy functionality, spawn and teleportation features being replaced, standalone spawn protection, Coins, and Wandering Trades. If unrelated EssentialsX features remain, verify its provider and command configuration before starting the server.
5. Start in maintenance mode and run `/eco import essentials`. Import spawn separately if needed.
6. Review stock lists and the spawn safety region. Configure QuickShop formatter delegation and verify JustJobs pay behavior. Preserve existing numeric QuickShop prices and JustJobs rewards.
7. Check the selected Vault provider, LuckPerms permissions, and overlapping command names. Reconcile import counts and copper totals, then take a RokeyCore snapshot.
8. Run the [administrator playtest sequence](testing.md) before reopening.

## Balance import

Run `/eco import essentials` in maintenance mode. The command reads `plugins/Essentials/userdata/`, takes a RokeyCore SQLite snapshot, and imports the eligible balances. If the original folder is absent, it looks for `migration/essentials/userdata/` inside the RokeyCore data folder. The source files are read-only. When eligible accounts exist, their balances and import markers commit together.

New UUIDs and unused zero-balance RokeyCore accounts qualify. Accounts with an existing balance, ledger activity beyond a zero starting balance, or a previous import are skipped. Each record uses the exact stored decimal in silver. Negative, sub-copper, malformed, and over-cap values are reported and skipped individually. Explicit zero balances import as zero. The report lists records without a `money` field separately for review of any implicit legacy starting balances.

`/eco import essentials dry-run` previews the import. To restrict the import to a set of copied files, place them in `plugins/RokeyCore/migration/essentials/userdata/` and run `/eco import essentials apply`. These explicit `dry-run` and `apply` modes prefer the staged folder when it exists. The command reports the source, totals, individual skips, and snapshot in `plugins/RokeyCore/exports/`. Review the report and reconcile balances before reopening.

## Spawn import

Run `/rokeycore importspawn` to import the spawn from `plugins/Essentials/spawn.yml`. If the file contains multiple groups, the command lists them so you can run `/rokeycore importspawn <group>`. Add `dry-run` to preview the selection. The selected world must be loaded. RokeyCore preserves yaw and pitch and backs up any spawn that it replaces in `backups/manual/`.

## Wandering Trades

Run `/rokeycore importtrades` to find jpenilla WanderingTrades 1.9.6 trade sets in `plugins/WanderingTrades/trades/` and create disabled stock lists. Specify a list name to import just that list, or add `dry-run` to preview. The importer skips existing RokeyCore stock lists. Compatible entries retain result items, supported metadata, quantities, stock, and ingredient descriptions. Review the report in `exports/`, assign digital prices, and enable the reviewed offers.

Textured `head-…` items, unknown formats, oversized bundles, and unrecognized result materials need individual review. Use the editor's held item copy for complex items you can obtain in staging. Review chance, randomized counts, invincibility, and custom behavior manually. Physical coin or item costs have no automatic digital conversion. [WanderingTrades example](https://github.com/jpenilla/WanderingTrades/blob/v1.9.6/src/main/resources/trades/example.yml)

## Rollback

1. Block logins and stop the server. Save the complete post-migration state separately for reconciliation.
2. Restore the matching pre-migration world/player and plugin data snapshots. Restore the prior plugin set and settings. Roll back both inventories and financial state to the same point.
3. Start in maintenance mode. Confirm the prior Vault provider, balances, shops, and spawn. Resolve trades or payments that occurred after the snapshot before reopening.
4. To restore RokeyCore itself, use a verified snapshot in `backups/` with the server stopped. Preserve the existing database and its WAL/SHM files together in a recovery directory before placing the snapshot at `data/economy.sqlite`. Reconcile pending purchases and teleports from the restored snapshot. A SQLite snapshot does not roll back Minecraft inventory or world files.
