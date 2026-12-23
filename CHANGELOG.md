# Changelog

## 0.1.2-rc.1

- Expand the wandering merchant defaults to 330 items across junk, building blocks, tools, armor, and food. The default roll contains 22–26 trades. Prices are provisional.
- Set fixed counts or inclusive ranges per list in `/merchant editor`, switch to a combined pool, or preview offers and return to the same page. Offer icons show bundle prices and stock.
- Preserve custom catalogs and offer an in-game option to add missing lists. Upgrade the untouched starter catalog automatically.
- Export anonymous QuickShop-Hikari sell prices with `/merchant prices` to help tune merchant prices.

## 0.1.1

- Apply the colors in `economy.yml` to QuickShop-Hikari sign prices when QuickShop uses RokeyCore through Vault. Preserve the sign layout and stack labels.
- Add an Adventure currency formatter for JustJobs 1.2.4 and other plugins. Vault's standard formatter still returns plain text.
- Round QuickShop-Hikari order totals and taxes to whole copper before checkout. Decline trades when the tax account is frozen or lacks room for the deposit. Other Vault operations keep their existing precision requirements.
- Check the full standing space at teleport destinations, including walls across chunk boundaries and partial blocks. Record the destination in paid travel details for recovery.
- Ignore cancelled merchant clicks and discard queued purchases and edits after death or disconnect.

## 0.1.0

- Hide the default tax account from `/baltop` with configurable exclusions. Use a white leaderboard title and rank numbers, with gold for first place. Use a dark gray accent in short notifications, omit zero teleport fees, and retire the default chat prefix.
- Discover EssentialsX spawn and WanderingTrades data from their plugin folders. The import commands apply by default and support a dry run.
- `/eco import essentials` discovers EssentialsX userdata, backs up RokeyCore, and imports new or unused zero-balance accounts. The report lists skipped accounts and invalid records.
- Put stock list and offer editing controls in the merchant inventory. Open dialogs for text inputs and deletion confirmations.
- Format fractional copper amounts through Vault and remove `/wallet`.
- Integer-copper SQLite economy, Vault adapter, transaction ledger, player payments, and reporting.
- Spawn and player teleportation with configurable costs, warmups, cooldowns, and interruption recovery.
- Wandering trader shops with generated persistent stock and prices, digital checkout, and stock editor.
- World-scoped spawn safety rules, command configuration, and administrative diagnostics.
