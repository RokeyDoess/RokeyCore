# Verification and playtesting

Run `./mvnw --batch-mode verify` on Java 25. Automated coverage includes parsing and denomination formatting, Vault numeric precision, account initialization and caps, linked transfers and reversals, concurrent writes, idempotency, freezes, persistence, migration conflicts, ledger exports, SQLite snapshots, merchant pricing and bundle math, statistics periods, and region geometry.

## Isolated runtime results

Paper 26.3 build 214 ran on Java 25 with Vault 1.7.3-b131, QuickShop-Hikari 6.3.0.4, JustJobs 1.2.2, and LuckPerms 5.5.71. Two protocol test clients connected through test-only ViaVersion and ViaBackwards 5.12.3. A local fixture also exercised the live Paper and QuickShop APIs.

| Area | Observed behavior |
|---|---|
| Economy and permissions | Vault selected RokeyCore. Two online players transferred 25s 50c, toggled receipt, and viewed wallet history. LuckPerms denied a namespaced payment when its permission was removed. SQLite reconciled balances and reported opening circulation. On Paper, `/baltop` hid the virtual tax account by default and showed it after the exclusion list was cleared. The leaderboard and spawn confirmation used the configured accent on a server with the previous default prefix. |
| Travel | Spawn, normal requests, and reverse requests completed with fees of 5c, 25c, and 10c. The requester paid each fee. Moving during the warmup cancelled travel without retaining the 5c fee. |
| Wandering merchants | A 16-item sand offer opened in-game. A shift-click delivered 64 sand and debited exactly 50s. Test the two-viewer, restart, rare metadata, and interrupted-delivery scenarios below before production. |
| Spawn protection | A hostile spawn inside the radius was blocked. A hostile spawn outside and a passive spawn inside succeeded. The remaining damage-source and explosion cases are in the administrator sequence. |
| QuickShop-Hikari | The live Vault formatter returned all seven denomination examples in the integration guide. The shop sign and information panel showed 25c per item. With tax disabled, a three-item sale debited 75c from the buyer and credited 75c to the owner, including with the owner offline. An insufficient-funds attempt left both balances unchanged. The debit and credit each appeared once in the ledger as unknown external movements. |
| JustJobs | Breaking diamond ore credited exactly 35c once through Vault. A JustJobs build with Vault formatting displayed `35c` in earned and paid amounts and `1g 25s 75c` in a payday message. [JustJobs integration tests](https://github.com/RokeyDoess/JustJobs/pull/9) |
| Imports and storage | A live `/eco import essentials` imported eight accounts, including an unused zero-balance account. It backed up SQLite and skipped a sub-copper record. On Paper, all three imports found source data in the original plugin folders. Spawn import preserved orientation and backed up the replaced spawn. WanderingTrades imported two disabled lists, skipped a malformed file, and kept the imported lists on a repeated run. |
| Paper 26.4 alpha | Build 58 enabled RokeyCore and Vault and passed an administrative credit and balance read. Test third-party integrations and gameplay on the production 26.4 build before upgrading. |

The runtime matrix covers the configurations shown here. The taxed QuickShop purchase path, remaining trade interfaces, a whole-unit JustJobs payout, administrator stock editing, crash recovery, and the remaining event matrix need additional staging validation.

## Administrator playtest sequence

1. Start the isolated stack. Verify Vault reports RokeyCore and the economy currency is silver-based. Exercise permissions with an operator and a regular LuckPerms account. Try disabled commands through an alias and through their Paper namespace.
2. Run `/eco import essentials` for representative accounts and import each relevant spawn group. Include exact decimals, zero, negatives, sub-copper values, missing fields, both unused and active accounts, and a repeated import. Confirm the original files and numeric prices are unchanged, then restore the test snapshot.
3. Test QuickShop with existing and newly created shops at `1`, `0.25`, and `125.75`. Check signs, shop info, trade interfaces, creation and price-change messages, purchase and sale notifications, bulk totals, offline owners, and insufficient funds. Compare both account deltas, stock, and ledger entries. Repeat with every relevant tax, discount, fee, and unlimited-shop rule.
4. Observe JustJobs while earning a whole payout and a payout with known copper precision. Compare the credited value against its payout report and the RokeyCore ledger. Check for a single ledger movement per successful payout and verify current notification formatting.
5. Set spawn on a safe platform. Test successful spawn and both directions of player travel with fees enabled. Cancel with movement, damage, death, disconnect, request expiry, blocked destination, and destination movement. Test denied cross-world travel, cooldowns, bypass permissions, and insufficient funds. Verify that declined travel leaves no retained fee or cooldown.
6. Open the same merchant from two accounts. Test ordinary and bulk buys, unstackable items, sold-out offers, full inventory, changing stock, refresh with open views, restart and chunk unload, restock, and item metadata. Try drag, swaps, shift transfer, double-click, and creative actions in staging. Test the editor and preview mode with regular and admin accounts.
7. At the spawn boundary, compare protected and unprotected affected locations for projectiles, hostile mobs, direct and indirect PvP, harmful potion effects, explosion damage, and block removal. Repeat in another world and with both shapes. Verify survival damage, ordinary building, containers, passive mobs, and wandering traders.
8. Review `/eco overview`, the ledger and CSV, and `/rokeycore pending`. Test interrupted payment recovery on an isolated copy backed up with matching player data.
