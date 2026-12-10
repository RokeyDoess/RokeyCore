# Production migration and rollback

Run the full procedure on an isolated copy before the maintenance window. Maintain a frozen snapshot of the old economy while staging and reconciling balances.

1. Announce the physical coin redemption deadline. Finish any coin redemption using your existing process before removing Coins.
2. Back up the complete server, including worlds, player data, EssentialsX data, QuickShop data, LuckPerms, JustJobs, Coins, and merchant configurations. Export or independently total the current balances.
3. Stop the production server through its normal administrative controls. Keep players out during the migration.
4. Install RokeyCore and Vault. Remove or disable the old economy functionality, spawn and teleportation features being replaced, standalone spawn protection, Coins, and Wandering Trades. If unrelated EssentialsX features remain, verify its provider and command configuration before starting the server.
5. Start in maintenance mode. Before any player logs in or external plugin creates accounts, import EssentialsX balances and spawn from copies as described below.
6. Review stock lists and the spawn safety region. Configure QuickShop formatter delegation and verify JustJobs pay behavior. Preserve existing numeric QuickShop prices and JustJobs rewards.
7. Check the selected Vault provider, LuckPerms permissions, and overlapping command names. Reconcile import counts and copper totals, then take a RokeyCore snapshot.
8. Run the [administrator playtest sequence](testing.md) before reopening.

## Balance import

Copy EssentialsX `userdata/*.yml` to `plugins/RokeyCore/migration/essentials/userdata/`. Run `/eco import essentials dry-run` and read the report in `exports/`. Zero balances import as zero. Records without an explicit `money` field are reported and skipped. Review whether those accounts had a legacy implicit starting balance and prepare explicit records in the staged copy where necessary.

UUID filenames are preserved. The import checks the exact stored decimal and refuses negative balances, true sub-copper values, malformed data, excessive balances, and existing accounts. The apply stage refuses the entire import when any staged record is invalid or conflicts. Resolve differences in the staged data, document the decision, and run dry-run again. Run `/eco import essentials apply` to take a SQLite snapshot and import all valid balances atomically. Existing or previously imported accounts cause rejection. Each imported account receives its exact starting ledger entry. Keep the report, reconcile imported records and total circulation, and investigate any discrepancy before onboarding players.

## Spawn import

Copy the EssentialsX spawn file to `plugins/RokeyCore/migration/essentials/spawn.yml`. Run `/rokeycore importspawn` to see the eligible groups when the file contains several. Run `/rokeycore importspawn <group> dry-run`, then `/rokeycore importspawn <group> apply`. The selected world must load, and yaw and pitch are preserved.

## Wandering Trades

For the jpenilla WanderingTrades 1.9.6 trade-set format, copy a `trades/<list>.yml` file to `plugins/RokeyCore/migration/wandering-trades/`. Run `/rokeycore importtrades <list> dry-run`, inspect the report in `exports/`, and use `apply` to write a new disabled stock list. Result items, supported metadata, quantities, max-use stock, and legacy ingredient descriptions are preserved for compatible entries. Assign digital prices and enable offers explicitly.

Textured `head-…` items, unknown formats, oversized bundles, and unrecognized result materials need individual review. Use the editor's held item copy for complex items you can obtain in staging. Review chance, randomized counts, invincibility, and custom behavior manually. Physical coin or item costs have no automatic digital conversion. [WanderingTrades example](https://github.com/jpenilla/WanderingTrades/blob/v1.9.6/src/main/resources/trades/example.yml)

## Rollback

1. Block logins and stop the server. Save the complete post-migration state separately for reconciliation.
2. Restore the matching pre-migration world/player and plugin data snapshots. Restore the prior plugin set and settings. Roll back both inventories and financial state to the same point.
3. Start in maintenance mode. Confirm the prior Vault provider, balances, shops, and spawn. Resolve trades or payments that occurred after the snapshot before reopening.
4. To restore RokeyCore itself, use a verified snapshot in `backups/` with the server stopped. Preserve the existing database and its WAL/SHM files together in a recovery directory before placing the snapshot at `data/economy.sqlite`. Reconcile pending purchases and teleports from the restored snapshot. A SQLite snapshot does not roll back Minecraft inventory or world files.
