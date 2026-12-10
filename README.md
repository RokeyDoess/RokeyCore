# RokeyCore

[![Paper 26.3](https://img.shields.io/badge/Paper-26.3-21b8b6)](https://papermc.io/downloads/paper)
[![Java 25](https://img.shields.io/badge/Java-25-orange)](https://docs.papermc.io/paper/getting-started/)
[![Build](https://img.shields.io/github/actions/workflow/status/RokeyDoess/RokeyCore/build.yml?branch=main)](https://github.com/RokeyDoess/RokeyCore/actions/workflows/build.yml)
[![GPLv3](https://img.shields.io/badge/License-GPLv3-blue)](LICENSE)

RokeyCore is a Paper plugin with a Vault economy, spawn and player teleportation, digital wandering traders, and a spawn safety zone. Choose which modules to run in `config.yml`.

## Requirements

- Java 25 and Paper 26.3. The project builds against Paper API `26.3.build.214-stable`.
- Vault for the economy module. QuickShop-Hikari, JustJobs, and LuckPerms run independently.
- Paper 26.4 build 58 (alpha) passed a Vault and economy startup smoke test. Full gameplay validation targets Paper 26.3.

## Install

1. Stop the server, back up its worlds and plugin data, and copy the shaded `RokeyCore-<version>.jar` to `plugins/`. Use the [migration guide](docs/migration.md) when replacing an existing economy.
2. Start the server with Vault and one economy provider. Check `/rokeycore status` and confirm the Vault provider is RokeyCore.
3. Set canonical spawn with `/setspawn` or explicitly import the EssentialsX spawn. Load and review the example merchant stock, prices, payment limits, and spawn protection radius.
4. Run the [playtest sequence](docs/testing.md) in a staging copy before production.

All balances and ledger movements are stored as integer copper. Vault exposes numeric silver to two decimal places. One existing Vault unit remains one silver. A price of `125.75` remains `125.75` through Vault and displays as `1g 25s 75c`. RokeyCore accepts both `125.75` and `1g 25s 75c`. QuickShop price commands take numeric silver values.

- [Configuration and stock editor](docs/configuration.md)
- [Commands and permissions](docs/commands.md)
- [Vault, QuickShop, JustJobs, and LuckPerms](docs/integrations.md)
- [Migration, recovery, and rollback](docs/migration.md)
- [Economy and developer API](docs/economy.md)
- [Build and playtesting](docs/testing.md)
- [Changelog](CHANGELOG.md)

## Build

Run `./mvnw --batch-mode verify` on Java 25. On Windows use `mvnw.cmd --batch-mode verify`. The Maven wrapper pins Maven 3.10.1 and verifies its distribution checksum. Get the plugin from `target/RokeyCore-<version>.jar`. The GitHub workflow builds, runs the test suite, and uploads the shaded JAR and SHA-256 checksum.

## Project links

[Getting help](SUPPORT.md) · [Contributing](CONTRIBUTING.md) · [Community guidelines](CODE_OF_CONDUCT.md) · [Security](SECURITY.md) · [License](LICENSE)
