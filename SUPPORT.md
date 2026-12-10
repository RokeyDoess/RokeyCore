# Getting help

Start with the [README](README.md) for installation, [configuration](docs/configuration.md) for modules and merchant stock, or [commands and permissions](docs/commands.md) for access and usage.

Use the [issue forms](https://github.com/RokeyDoess/RokeyCore/issues/new/choose) for setup questions, reproducible problems, and feature requests. Include your RokeyCore, Paper, and Java versions, the affected module, and any relevant integration versions. Share only the relevant settings or log lines and remove private information.

- If another plugin cannot find the economy, run `/rokeycore status` and check that the economy module is enabled and Vault selects RokeyCore as its provider. See the [integration guide](docs/integrations.md) for QuickShop-Hikari, JustJobs, and LuckPerms.
- If a purchase or teleport was interrupted, use `/rokeycore pending` to review the operation. See the [migration and recovery guide](docs/migration.md) for backup, import, and recovery instructions.
- If a command resolves to another plugin, check startup logs for overlapping aliases and see the [commands guide](docs/commands.md).

Use the [security policy](SECURITY.md) if the report involves a security problem.
