# Changelog

## Unreleased

- Hide the default tax account from `/baltop` with configurable exclusions. Use a dark gray accent in the leaderboard and short notifications, and omit the default chat prefix.
- Discover EssentialsX spawn and WanderingTrades data from their plugin folders. The import commands apply by default and support a dry run.
- `/eco import essentials` discovers EssentialsX userdata, backs up RokeyCore, and imports new or unused zero-balance accounts. The report lists skipped accounts and invalid records.

## 0.1.0

- Integer-copper SQLite economy, Vault adapter, transaction ledger, player payments, reporting, and wallet.
- Spawn and player teleportation with configurable costs, warmups, cooldowns, and interruption recovery.
- Wandering trader shops with generated persistent stock and prices, digital checkout, and stock editor.
- World-scoped spawn safety rules, command configuration, and administrative diagnostics.
- Staged EssentialsX economy and spawn imports and WanderingTrades stock conversion.
