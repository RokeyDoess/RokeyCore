# Contributing

Bug reports, documentation fixes, and focused pull requests are welcome. Check [existing issues](https://github.com/RokeyDoess/RokeyCore/issues) and discuss larger changes before implementing them.

## Reporting a problem

Use the [issue forms](https://github.com/RokeyDoess/RokeyCore/issues/new/choose). Include your RokeyCore, Paper, and Java versions, the affected module, and versions of any integrations involved. Follow the [security policy](SECURITY.md) for security reports.

## Pull requests

Explain what changes for players or server owners and how you checked it. Update the relevant docs or configuration examples when commands, settings, or behavior change.

Test affected modules on an isolated Paper server. For changes to economy or trading, check balances, ledger entries, and interrupted delivery or refunds where applicable. For travel or spawn protection changes, test permissions and cancellation or boundary behavior. Use the [playtest guide](docs/testing.md) for scenarios involving Vault and other plugins. Leave databases, worlds, player data, and logs out of commits.

## Build checks

Use Java 25 and run `./mvnw --batch-mode verify` from the project root (`mvnw.cmd --batch-mode verify` on Windows). This runs the tests and produces the shaded plugin JAR under `target/`.

Contributions use the project's [GPL-3.0 license](LICENSE).
