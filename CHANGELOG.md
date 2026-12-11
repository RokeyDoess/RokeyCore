# Changelog

## Unreleased

- Hide the default tax account from `/baltop` with configurable exclusions. Use a white leaderboard title and rank numbers, with gold for first place. Use a dark gray accent in short notifications, omit zero teleport fees, and retire the default chat prefix.
- Discover EssentialsX spawn and WanderingTrades data from their plugin folders. The import commands apply by default and support a dry run.
- `/eco import essentials` discovers EssentialsX userdata, backs up RokeyCore, and imports new or unused zero-balance accounts. The report lists skipped accounts and invalid records.

- Put stock list and offer editing controls in the merchant inventory. Open dialogs for text inputs and deletion confirmations.
- Format fractional copper amounts through Vault and remove `/wallet`.

## 0.1.0

- Integer-copper SQLite economy, Vault adapter, transaction ledger, player payments, reporting, and wallet.
- Spawn and player teleportation with configurable costs, warmups, cooldowns, and interruption recovery.
- Wandering trader shops with generated persistent stock and prices, digital checkout, and stock editor.
- World-scoped spawn safety rules, command configuration, and administrative diagnostics.
- Staged EssentialsX economy and spawn imports and WanderingTrades stock conversion.
