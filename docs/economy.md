# Economy and developer API

Copper is the unit of record. One hundred copper makes one silver. One hundred silver makes one gold. Vault prices and balances use silver, with two fractional digits. Examples include `0.01` → `1c`, `1` → `1s`, `100` → `1g`, and `1247.83` → `12g 47s 83c`.

RokeyCore accepts an unsigned decimal silver value or a string with up to one token per configured denomination. Whitespace is optional between tokens. Zero is valid for setting a balance and for explicitly free fees. Payments and ordinary give and take adjustments require a positive amount. The hard limit is 1,000,000,000,000 copper for a balance or single movement. The configurable balance and payment caps can be lower.

A Vault amount must equal a whole copper value. The adapter accepts up to two units in the last place of binary representational noise, capped at 0.00001 silver around a copper value. Positive inputs that round to zero, true sub-copper values, non-finite values, negatives, and amounts outside the hard limit fail. Migration uses exact decimal parsing and rejects every sub-copper value. Plain Vault formatting contains only denomination text. RokeyCore uses Adventure colors.

## Persistence and accounting

SQLite uses WAL mode, synchronous full durability, foreign keys, and versioned migrations. The writer is serialized and commits all balance and ledger movements atomically before returning success to synchronous Vault callers. Hot balance reads are indexed. Leaderboards, history pages, aggregate reports, exports, and consistent `VACUUM INTO` snapshots use separate connections and asynchronous workers. Synchronous operations still wait for SQLite and local disk. Use fast, local persistent storage and monitor tick latency before a large deployment.

The ledger includes operation UUID, timestamp, signed copper movement, before and after balances, account, source, category, counterparty, actor, related operation, description, and metadata. Player payments commit two linked movements. Audit text rotates in `logs/`. A reversal creates new compensating entries and leaves the original transaction available. Irreversible side effects such as completed purchases, travel, or an unknown Vault transaction are outside the ordinary reversal command.

The SQLite page index orders ties by UUID. Statistics use calendar periods in `statistics-zone`. Seven-day and thirty-day queries include the current calendar day. Average and median balances truncate fractional copper. Overview reports current and historical opening circulation, classified flows, and unknown Vault volume from one SQLite snapshot. An unqualified Vault debit or credit can belong to commerce or a genuine supply change. Preserve that uncertainty when interpreting a report.

## Side-effect recovery

A merchant checkout commits a stock decrement, fee debit, and durable pending record together. It then delivers and saves the item before clearing the record. Travel reserves its fee before the teleport. A known cancellation or redirection is compensated without a cooldown. The reservation preserves room under the balance cap for an exact refund. Paid teleports save the traveler's data before finalizing. Failed storage or player saves can leave an interrupted operation visible in `/rokeycore pending`.

Minecraft player data and SQLite have separate persistence boundaries. After an interruption, verify inventory or arrival from staging records and available player data. Use `/rokeycore resolve <id> delivered` for confirmed delivery, or `refund` when the item or transport was not delivered. Merchant refunds restore stock for the original generation when it still exists. Neither startup nor the resolver automatically redelivers merchandise. Keep a backup before resolving ambiguous cases.

## Java API

Declare RokeyCore as a dependency of the consuming plugin and compile against its JAR. Look up the `io.github.rokeydoess.rokeycore.EconomyApi` Bukkit service when you need it. The service is registered only while economy is enabled.

```java
EconomyApi economy = Bukkit.getServicesManager().load(EconomyApi.class);
if (economy == null) {
    throw new IllegalStateException("RokeyCore economy unavailable");
}
var account = new EconomyApi.Account(player.getUniqueId(), player.getName());
economy.createAccount(account);
var transaction = new EconomyApi.Transaction(
    payoutId, "ExampleJobs", EconomyApi.Category.JOBS,
    "Mining payout", null, "job=mining",
    java.util.List.of(new EconomyApi.Movement(account, 25, null)));
EconomyApi.Receipt receipt = economy.transact(transaction);
```

Amounts are signed copper and every account in a transaction must already exist. Pass a stable UUID from your durable operation record when you intend to retry. The same ID with the same content returns the earlier receipt with `replayed=true`. Changing a request under the same ID is rejected. The API accepts up to 32 movements with counterparties and commits the batch as a unit. Operation descriptions and metadata are retained permanently. An amount, frozen account, or balance-cap rejection throws `IllegalArgumentException`. Storage failures surface as runtime exceptions. Leave vault calls and plugin access within their documented threading constraints.
