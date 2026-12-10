# Integrations

## Vault

Vault 1.7.3-b131 exposes RokeyCore's single global economy. UUID accounts support offline balances. The world parameter has no effect. Bank operations return Vault's unsupported response. Registering another provider can change the provider selected by callers. Check `/rokeycore status` after startup and remove competing providers during migration. Plugins that cache a provider during enable should be restarted after changing the provider.

## QuickShop-Hikari 6.3.0.4

The tagged source has a top-level `use-decimal-format` setting, and the Vault selection and price-digit controls are under `shop`. `BuiltInEconomyFormatter` uses the symbol and decimal settings for its own formatting path. `VaultProvider.format` delegates to Vault and falls back to the built-in formatter when delegation fails. [Configuration source](https://github.com/QuickShop-Community/QuickShop-Hikari/blob/6.3.0.4/quickshop-bukkit/src/main/resources/config.yml) · [Vault adapter](https://github.com/QuickShop-Community/QuickShop-Hikari/blob/6.3.0.4/quickshop-bukkit/src/main/java/com/ghostchu/quickshop/economy/provider/VaultProvider.java)

Merge these keys into an existing 6.3.0.4 configuration. Leave prices in the existing database intact.

```yaml
economy-type: 0
use-decimal-format: false
shop:
  disable-vault-format: false
  maximum-digits-in-price: 2
  alternate-currency-symbol: 's'
  currency-symbol-on-right: true
```

QuickShop accepts numeric silver. Enter `0.01`, `0.50`, `1`, `25.50`, `100`, `125.75`, or `1000` for `1c`, `50c`, `1s`, `25s 50c`, `1g`, `1g 25s 75c`, or `10g`. Use denomination input in RokeyCore commands. Vault supplies plain text, so QuickShop controls the colors of labels and any surrounding UI.

QuickShop can perform several Vault calls per trade. The default basic tax rate is 5%. Shop creation, changes, recurring fees, unlimited shops, and tax account rules may introduce extra calls. Test those settings separately. For an isolated no-tax baseline, set `shop-tax.type: basic` and `shop-tax.basic.rate: 0.0`. Review production tax settings before changing them. A true sub-copper multiplier, discount, or fee is declined by the economy provider. The QuickShop transaction events do not add an operation ID or caller identity to standard Vault money movements. RokeyCore therefore records those calls as unknown external transactions. The [test coverage](testing.md) identifies which interfaces and purchase paths were exercised.

## JustJobs 1.2.2

The inspected JustJobs source obtains Vault's economy service, creates a missing account, reads the balance around a payout and calls `depositPlayer(OfflinePlayer, double)`. It uses Vault's fractional digit count to determine payout precision. Set `economy.whole-number-payouts: false` to pay amounts such as `0.05` and `0.25` while retaining the original values of existing payouts. With whole-number payout behavior enabled, fractional earnings can remain pending according to JustJobs' rules.

JustJobs renders its existing currency feedback independently. Setting its display symbol, where available, affects its own presentation. A future JustJobs update can call `Economy.format` for plain payout amounts or use RokeyCore's Java API with a stable payout ID and a `JOBS` category for attribution and idempotent retries. Current Vault payouts are recorded as unknown external deposits.

## LuckPerms

Assign regular commands, operator groups, and individual exemptions with the permission nodes in the [command reference](commands.md). Use a regular test account and an administrator test account. Check both unqualified and namespaced commands when removing EssentialsX aliases or modifying permissions.
