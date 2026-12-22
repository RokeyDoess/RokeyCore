# Integrations

## Vault

Vault 1.7.3-b131 exposes RokeyCore's single global economy. UUID accounts support offline balances. The world parameter has no effect. Bank operations return Vault's unsupported response. Registering another provider can change the provider selected by callers. Check `/rokeycore status` after startup and remove competing providers during migration. Plugins that cache a provider during enable should be restarted after changing the provider.

## QuickShop-Hikari 6.3.0.4 and 6.3.0.5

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

QuickShop accepts numeric silver. Enter `0.01`, `0.50`, `1`, `25.50`, `100`, `125.75`, or `1000` for `1c`, `50c`, `1s`, `25s 50c`, `1g`, `1g 25s 75c`, or `10g`. Use denomination input in RokeyCore commands. When QuickShop uses RokeyCore through Vault, RokeyCore colors prices as QuickShop renders the signs. The `price`, `<price_alone>`, and `<price_amount>` layouts use the colors from `economy.yml`. Existing signs pick up changes the next time QuickShop refreshes them. QuickShop controls the surrounding labels, information panels, and trade messages. With `shop.disable-vault-format: true`, QuickShop handles the entire price display.

### Checkout and tax

QuickShop is optional. With the built-in Vault bridge and RokeyCore selected, check the startup log for `QuickShop whole-copper trade checks enabled.` At checkout, RokeyCore rounds the final order total after discounts to the nearest copper. It then rounds each side's tax once on the entire order. Half a copper rounds up. A positive order that would round to zero is declined.

For example, with a 5% tax on the buyer, a 25c item costs 26c. The seller receives 25c and the tax account gets 1c. Three items cost 79c together, including 4c tax. If the seller pays the tax instead, a single sale gives the seller 24c and the buyer pays 25c.

A frozen or full tax account blocks taxed orders. A deliberately empty QuickShop tax account setting still means tax is deducted without a deposit. QuickShop calculates with seven significant digits. An order whose tax split cannot be expressed exactly at that precision is declined. Try a smaller quantity.

This check applies to synchronous QuickShop purchase events. Independent shop fees, rent and other Vault payments still require whole copper. QuickShop issues separate calls for the buyer, seller and optional tax account. They cannot be committed as one SQLite transaction through Vault. An interruption or a balance change between calls can require manual reconciliation. Review the shop record, inventory and ledger together. Vault reports those entries as unknown external movements. Test any add-ons that change prices, split proceeds or override tax accounts on your own staging server.

## JustJobs

JustJobs 1.2.4-rc.1 and later can use `RokeyCore.formatCurrency(BigDecimal silver)` to display configured colors in menus, reports, payment messages and hover text. The result is an Adventure component. JustJobs 1.2.3 and other plugins that use Vault's `format(double)` receive plain text.

JustJobs uses the active Vault economy's formatter. RokeyCore displays rates such as `0.6c` and progress such as `43.2c / 50s`. Balances remain in whole copper. Set `economy.whole-number-payouts: false` in JustJobs to pay whole copper as it accrues at payday. With the option enabled, JustJobs pays whole silver and carries smaller amounts forward. Keep the existing numeric rates. Payments appear in the ledger as unknown external deposits.

## LuckPerms

Assign regular commands, operator groups, and individual exemptions with the permission nodes in the [command reference](commands.md). Use a regular test account and an administrator test account. Check both unqualified and namespaced commands when removing EssentialsX aliases or modifying permissions.
