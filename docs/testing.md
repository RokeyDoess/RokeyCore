# Verification and playtesting

Run `./mvnw --batch-mode verify` on Java 25. Automated coverage includes parsing and denomination formatting, Vault numeric precision, account initialization and caps, linked transfers and reversals, concurrent writes, idempotency, freezes, persistence, migration conflicts, ledger exports, SQLite snapshots, merchant pricing and bundle math, statistics periods, and region geometry.

## Isolated runtime results

Paper 26.3 build 214 ran on Java 25 with Vault 1.7.3-b131, QuickShop-Hikari 6.3.0.4, JustJobs 1.2.2, and LuckPerms 5.5.71. Two protocol test clients connected through test-only ViaVersion and ViaBackwards 5.12.3. A local fixture also exercised the live Paper and QuickShop APIs.

| Area | Observed behavior |
|---|---|
| Economy and permissions | Vault selected RokeyCore. Two online players transferred 25s 50c, toggled receipt, and viewed transaction history. LuckPerms denied a namespaced payment when its permission was removed. SQLite reconciled balances and reported opening circulation. On Paper, `/baltop` hid the virtual tax account by default and showed it after the exclusion list was cleared. The leaderboard and spawn confirmation used the configured accent on a server with the previous default prefix. |
| Travel | Spawn, normal requests, and reverse requests completed with fees of 5c, 25c, and 10c. The requester paid each fee. Moving during the warmup cancelled travel without retaining the 5c fee. |
| Wandering merchants | A 16-item sand offer opened in-game. A shift-click delivered 64 sand and debited exactly 50s. Test the two-viewer, restart, rare metadata, and interrupted-delivery scenarios below before production. |
| Spawn protection | A hostile spawn inside the radius was blocked. A hostile spawn outside and a passive spawn inside succeeded. The remaining damage-source and explosion cases are in the administrator sequence. |
| QuickShop-Hikari | The live Vault formatter returned all seven denomination examples in the integration guide. The shop sign and information panel showed 25c per item. With tax disabled, a three-item sale debited 75c from the buyer and credited 75c to the owner, including with the owner offline. An insufficient-funds attempt left both balances unchanged. The debit and credit each appeared once in the ledger as unknown external movements. |
| JustJobs | Breaking diamond ore credited exactly 35c once through Vault. A JustJobs build with Vault formatting displayed `35c` in earned and paid amounts and `1g 25s 75c` in a payday message. [JustJobs integration tests](https://github.com/RokeyDoess/JustJobs/pull/9) |
| Imports and storage | A live `/eco import essentials` imported eight accounts, including an unused zero-balance account. It backed up SQLite and skipped a sub-copper record. On Paper, all three imports found source data in the original plugin folders. Spawn import preserved orientation and backed up the replaced spawn. WanderingTrades imported two disabled lists, skipped a malformed file, and kept the imported lists on a repeated run. |
| Paper 26.4 alpha | Build 58 enabled RokeyCore and Vault and passed an administrative credit and balance read. Test third-party integrations and gameplay on the production 26.4 build before upgrading. |

### 0.1.2 merchant playtest

- Paper 26.3 build 241 on Java 25 loaded all 330 items. Across 16 generated traders each had exactly 10 junk, 8 building, and 4 food trades. Tools and armor each varied from 0 to 2. Reopening a trader retained the same offers.
- Two protocol clients and a test plugin exercised the editor. The test plugin submitted responses to Paper's dialog handler. Checked per-list and combined selection, preview navigation, invalid ranges, automatic expansion, preservation of custom slots, and reloading saved counts. Manually check the dialog layout at your preferred GUI scale.
- Tested the unchanged demo upgrade and a custom setup with opt-in installation. QuickShop-Hikari 6.3.0.4 exported a sell price of 125.75 silver for eight cobblestone with stacking enabled. Buying and unlimited shops were skipped.

### 0.1.1 release candidate

The following checks used an isolated Paper 26.3 build 241 server on Java 25 with two protocol clients and a test plugin. No production data was used. The plugin also started with only Vault and processed a credit of 1g 25s 75c.

- QuickShop-Hikari 6.3.0.4 and 6.3.0.5 executed real shop buy and sell calls. The fixture varied tax rates and discounted totals through purchase events. Checked 25c, 1s and 1g 25s 75c trades, both parties paying tax, bulk orders, unlimited stock, insufficient funds and a frozen tax account. The test compared the player, owner and tax balances with both inventories. Also tested offline owners and a full tax account.
- QuickShop-Hikari 6.3.0.4 and 6.3.0.5 retained the denomination colors on stored signs and asynchronously rendered lines. Checks included a stacked price on 6.3.0.5 and a custom copper color after a RokeyCore reload on 6.3.0.4.
- JustJobs 1.2.4-rc.1 displayed colored earnings, reward rates, paycheck history, economy totals and payday hover details. Switching to a test Vault provider restored its dollar formatting.
- JustJobs 1.2.3 paid 1s for three 35c rewards in whole-number mode. Switching to fractional payouts and restarting paid the retained 5c once. Both records matched the ledger.
- Two players exhausted a shared offer. Tested shift purchases, full inventory, an unstackable named sword, restock, refresh, cancelled clicks, drag and alternate clicks. The stock list and offer editor had previously been exercised through inventory buttons and Paper dialogs.
- Forced resolution failures after delivery for a purchase and paid teleport, then terminated the test server. On restart the stock, delivered items, arrival, debits and two pending records persisted. Confirming delivery prevented duplicate refunds. A separate simulated non-delivery test restored balances and merchant stock once.
- Tested travel charges in both directions, cooldown, insufficient balance, cancellation, movement, blocked landing, damage, death, disconnect, request expiry and cross-world denial. Checked wall clearance and a slab landing. Tested direct damage, hostile mobs, arrows, splash and lingering potions, explosion block filtering, passive mobs and ordinary damage across circle and square boundaries.
- Rehearsed a dry run, import and repeat with 2,000 eligible synthetic EssentialsX accounts plus invalid and conflicting records. The import added exactly 1,999,000 copper. Source files were unchanged. A restored snapshot matched the pre-import account count and total. Tested group spawn backup and disabled WanderingTrades stock conversion.
- Six workers made 300 concurrent one-copper deposits into a test account. The account ended at exactly 3s. This checks correctness under contention. Production tick latency depends on storage and server load.

### Final playtest

Use a copy of your server with its actual worlds, permissions, QuickShop configuration and add-ons. Check the player-facing menus, text and stock choices. Run a low-value purchase in each direction and compare both balances, tax and inventory. Test a paid teleport and a cancelled one. After a clean restart, check `/rokeycore status`, `/rokeycore pending` and `/eco overview`. Reconcile your real migration on a copy before switching providers. Follow the [rollback guide](migration.md) if totals differ.

## Administrator playtest sequence

1. Start the isolated stack. Verify Vault reports RokeyCore and the economy currency is silver-based. Exercise permissions with an operator and a regular LuckPerms account. Try disabled commands through an alias and through their Paper namespace.
2. Run `/eco import essentials` for representative accounts and import each relevant spawn group. Include exact decimals, zero, negatives, sub-copper values, missing fields, both unused and active accounts, and a repeated import. Confirm the original files and numeric prices are unchanged, then restore the test snapshot.
3. Test QuickShop with existing and newly created shops at `1`, `0.25`, and `125.75`. Check signs, shop info, trade interfaces, creation and price-change messages, purchase and sale notifications, bulk totals, offline owners, and insufficient funds. Compare both account deltas, stock, and ledger entries. Repeat with every relevant tax, discount, fee, and unlimited-shop rule.
4. Observe JustJobs while earning a whole payout and a payout with known copper precision. Compare the credited value against its payout report and the RokeyCore ledger. Check for a single ledger movement per successful payout and verify current notification formatting.
5. Set spawn on a safe platform. Test successful spawn and both directions of player travel with fees enabled. Cancel with movement, damage, death, disconnect, request expiry, blocked destination, and destination movement. Test denied cross-world travel, cooldowns, bypass permissions, and insufficient funds. Verify that declined travel leaves no retained fee or cooldown.
6. Open the same merchant from two accounts. Test ordinary and bulk buys, unstackable items, sold-out offers, full inventory, changing stock, refresh with open views, restart and chunk unload, restock, and item metadata. Try drag, swaps, shift transfer, double-click, and creative actions in staging. Test the editor and preview mode with regular and admin accounts.
7. At the spawn boundary, compare protected and unprotected affected locations for projectiles, hostile mobs, direct and indirect PvP, harmful potion effects, explosion damage, and block removal. Repeat in another world and with both shapes. Verify survival damage, ordinary building, containers, passive mobs, and wandering traders.
8. Review `/eco overview`, the ledger and CSV, and `/rokeycore pending`. Test interrupted payment recovery on an isolated copy backed up with matching player data.
