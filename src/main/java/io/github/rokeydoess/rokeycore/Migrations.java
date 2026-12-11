package io.github.rokeydoess.rokeycore;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.ConfigurationSection;

final class Migrations {
    private final RokeyCore plugin;

    Migrations(RokeyCore plugin) { this.plugin = plugin; }

    void essentials(CommandSender sender, boolean apply, boolean preferStaged) {
        Path root = plugin.root();
        var settings = plugin.settings();
        var ledger = plugin.ledger();
        UUID actor = RokeyCore.actor(sender);
        if (plugin.background(sender, () -> importEssentials(root, ledger, settings.money(), settings.cap(),
                actor, apply, preferStaged))) {
            plugin.say(sender, apply ? "Importing EssentialsX balances…" : "Checking EssentialsX balances…");
        }
    }

    static String importEssentials(Path root, Ledger ledger, Money format, long maximum, UUID actor,
                                   boolean apply, boolean preferStaged) throws IOException {
        Path staged = root.resolve("migration/essentials/userdata");
        Path original = root.toAbsolutePath().getParent().resolve("Essentials/userdata");
        Path first = preferStaged ? staged : original;
        Path fallback = preferStaged ? original : staged;
        Path source = Files.isDirectory(first) ? first : fallback;
        if (!Files.isDirectory(source))
            throw new IllegalArgumentException("EssentialsX userdata was not found in plugins/Essentials/userdata "
                    + "or migration/essentials/userdata under RokeyCore.");

        var report = new StringBuilder("EssentialsX balance import at ").append(Instant.now())
                .append("\nSource: ").append(source).append('\n');
        var records = new ArrayList<Ledger.Legacy>();
        int invalid = 0;
        int missing = 0;
        try (var paths = Files.list(source)) {
            for (Path file : paths.filter(path -> path.getFileName().toString().endsWith(".yml")).sorted().toList()) {
                String filename = file.getFileName().toString();
                try {
                    Ledger.Legacy record = readLegacy(file);
                    if (record == null) {
                        report.append(filename).append(" SKIPPED: No explicit stored balance.\n");
                        missing++;
                    } else {
                        records.add(record);
                    }
                } catch (IllegalArgumentException | IOException e) {
                    report.append(filename.replaceAll("\\p{Cntrl}", " ")).append(" INVALID: ")
                            .append(e.getMessage()).append('\n');
                    invalid++;
                }
            }
        }

        Path target = root.resolve("exports/essentials-" + UUID.randomUUID() + ".txt");
        List<Ledger.LegacyResult> results = ledger.previewLegacy(records, maximum);
        Ledger.FileBackup backup = null;
        if (apply && results.stream().anyMatch(result -> result.status().eligible())) {
            Settings.save(target, report.toString());
            backup = ledger.backup(root.resolve("backups/manual"), 0);
            results = ledger.importLegacy(records, actor);
        }

        var counts = new java.util.EnumMap<Ledger.LegacyStatus, Integer>(Ledger.LegacyStatus.class);
        BigInteger total = BigInteger.ZERO;
        for (var result : results) {
            Ledger.LegacyStatus status = result.status();
            Ledger.Legacy record = result.record();
            counts.merge(status, 1, Integer::sum);
            String detail = switch (status) {
                case NEW -> apply ? "IMPORTED new account" : "READY new account";
                case EMPTY -> apply ? "IMPORTED unused zero-balance account" : "READY unused zero-balance account";
                case ALREADY_IMPORTED -> "SKIPPED already imported";
                case CONFLICT -> "SKIPPED existing RokeyCore balance or account activity";
                case OVER_CAP -> "SKIPPED exceeds the configured balance cap";
            };
            if (status.eligible()) total = total.add(BigInteger.valueOf(record.balance()));
            report.append(record.account().id()).append(' ').append(detail).append(" (")
                    .append(record.balance()).append(" copper, ").append(format.plain(record.balance())).append(")\n");
        }

        int empty = counts.getOrDefault(Ledger.LegacyStatus.EMPTY, 0);
        int eligible = counts.getOrDefault(Ledger.LegacyStatus.NEW, 0) + empty;
        int alreadyImported = counts.getOrDefault(Ledger.LegacyStatus.ALREADY_IMPORTED, 0);
        int conflicts = counts.getOrDefault(Ledger.LegacyStatus.CONFLICT, 0);
        int badRecords = invalid + counts.getOrDefault(Ledger.LegacyStatus.OVER_CAP, 0);
        String summary = (apply ? "Imported " : "Dry run: ready to import ") + eligible + " EssentialsX accounts"
                + " (" + empty + " unused RokeyCore accounts), totaling " + format.plain(total) + ". "
                + "Skipped " + alreadyImported + " already imported, " + conflicts + " with existing activity, "
                + badRecords + " invalid, and " + missing + " without stored balances.";
        if (backup != null) summary += " Backup: backups/manual/" + backup.path().getFileName() + ".";
        Settings.save(target, report.append(summary).append('\n').toString());
        return summary + " Report: exports/" + target.getFileName() + ".";
    }

    private static Ledger.Legacy readLegacy(Path file) throws IOException {
        String filename = file.getFileName().toString();
        UUID id = UUID.fromString(filename.substring(0, filename.length() - 4));
        if (!filename.equals(id + ".yml") || !Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("Expected a regular file named after the account UUID.");
        // Read the original decimal text so YAML floating point conversion cannot discard digits.
        try (var reader = Files.newBufferedReader(file)) {
            var node = new org.yaml.snakeyaml.Yaml().compose(reader);
            if (!(node instanceof org.yaml.snakeyaml.nodes.MappingNode root))
                throw new IllegalArgumentException("Expected an EssentialsX userdata mapping.");
            String value = null;
            String name = "";
            for (var tuple : root.getValue()) {
                if (!(tuple.getKeyNode() instanceof org.yaml.snakeyaml.nodes.ScalarNode key)) continue;
                if (key.getValue().equals("money")) {
                    if (value != null || !(tuple.getValueNode() instanceof org.yaml.snakeyaml.nodes.ScalarNode scalar))
                        throw new IllegalArgumentException("Invalid or duplicate money field.");
                    value = scalar.getValue();
                } else if (key.getValue().equals("last-account-name")
                        && tuple.getValueNode() instanceof org.yaml.snakeyaml.nodes.ScalarNode scalar
                        && scalar.getValue().matches("[A-Za-z0-9_]{1,16}")) {
                    name = scalar.getValue();
                }
            }
            return value == null ? null : new Ledger.Legacy(new EconomyApi.Account(id, name),
                    Money.exactSilver(new BigDecimal(value)));
        } catch (org.yaml.snakeyaml.error.YAMLException e) {
            throw new IllegalArgumentException("Invalid source YAML.", e);
        }
    }

    void wanderingTrades(CommandSender sender, String list, boolean apply) throws IOException, InvalidConfigurationException {
        MerchantStock.identifier(list);
        Path source = plugin.root().resolve("migration/wandering-trades").resolve(list + ".yml");
        if (!Files.isRegularFile(source) || Files.isSymbolicLink(source))
            throw new IllegalArgumentException("Stage the WanderingTrades trade set in migration/wandering-trades/.");
        var trades = Settings.yaml(source).getConfigurationSection("trades");
        if (trades == null) throw new IllegalArgumentException("Expected a WanderingTrades trades mapping.");
        var output = new org.bukkit.configuration.file.YamlConfiguration();
        output.options().setHeader(List.of("Converted WanderingTrades items. Review legacy costs and set each digital price.",
                "Enable reviewed offers and this list after choosing RokeyCore stock selection settings."));
        output.set("enabled", false);
        output.createSection("offers");
        var report = new StringBuilder("WanderingTrades list ").append(list).append('\n');
        int converted = 0;
        int skipped = 0;
        for (String id : trades.getKeys(false)) {
            var trade = trades.getConfigurationSection(id);
            try {
                String stockId = MerchantStock.identifier(id.toLowerCase(java.util.Locale.ROOT));
                if (output.contains("offers." + stockId))
                    throw new IllegalArgumentException("The normalized offer identifier collides with another result.");
                if (trade == null || trade.getConfigurationSection("result") == null)
                    throw new IllegalArgumentException("Missing result.");
                var stack = legacyStack(trade.getConfigurationSection("result"));
                int bundle = stack.getAmount();
                int uses = trade.getInt("maxUses", 1);
                if (uses == 0) uses = 1;
                long stock = (long) bundle * uses;
                if (bundle < 1 || bundle > stack.getMaxStackSize() || uses < 1 || stock > 1_000_000)
                    throw new IllegalArgumentException("Result bundle or maxUses exceeds the supported stock limits.");
                stack.setAmount(1);
                String key = "offers." + stockId;
                output.set(key + ".legacy-id", id);
                output.set(key + ".enabled", false);
                output.set(key + ".item", java.util.Base64.getEncoder().encodeToString(stack.serializeAsBytes()));
                output.set(key + ".quantity", bundle);
                output.set(key + ".stock", (int) stock);
                var ingredients = trade.getConfigurationSection("ingredients");
                if (ingredients != null) for (String ingredient : ingredients.getKeys(false)) {
                    var description = ingredients.getConfigurationSection(ingredient);
                    if (description != null) output.set(key + ".legacy-ingredients." + ingredient, description.getValues(false));
                }
                report.append(id).append(" converted as disabled stock. Set a digital price manually.\n");
                converted++;
            } catch (RuntimeException e) {
                report.append(id).append(" skipped: ").append(e.getMessage()).append('\n');
                skipped++;
            }
        }
        report.append("Review source list selection, trader behavior, and item-cost replacements manually.\n");
        Path reportPath = plugin.root().resolve("exports/wandering-trades-" + list + "-" + UUID.randomUUID() + ".txt");
        Settings.save(reportPath, report.toString());
        if (apply && converted > 0) {
            Path destination = plugin.root().resolve("stock-lists").resolve(list + ".yml");
            if (Files.exists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                throw new IllegalArgumentException("A stock list with that name already exists. Rename the staged copy and try again.");
            Files.writeString(destination, output.saveToString(), java.nio.file.StandardOpenOption.CREATE_NEW);
        }
        plugin.say(sender, converted + " convertible, " + skipped + " need manual work. " + (apply && converted > 0
                ? "Wrote disabled stock. Set prices and reload after review. " : "") + "Report: " + reportPath.getFileName());
    }

    private static org.bukkit.inventory.ItemStack legacyStack(ConfigurationSection result) {
        Object bytes = result.get("itemStackAsBytes");
        if (bytes instanceof byte[] binary) return org.bukkit.inventory.ItemStack.deserializeBytes(binary);
        Object serialized = result.get("itemStack");
        if (serialized instanceof org.bukkit.inventory.ItemStack item) return item.clone();
        if (serialized instanceof ConfigurationSection section)
            return org.bukkit.inventory.ItemStack.deserialize(section.getValues(true));
        String material = result.getString("material", "");
        if (material.startsWith("head-")) throw new IllegalArgumentException("Import textured heads from a held item in the editor.");
        var type = org.bukkit.Material.matchMaterial(material);
        if (type == null || !type.isItem() || type.isAir()) throw new IllegalArgumentException("Invalid result material.");
        var item = new org.bukkit.inventory.ItemStack(type);
        item.setAmount(result.getInt("amount", 1));
        var mini = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        item.editMeta(meta -> {
            String name = result.getString("customname");
            if (name != null && !name.equals("NONE")) meta.displayName(mini.deserialize(name));
            var lore = result.getStringList("lore");
            if (!lore.isEmpty()) meta.lore(lore.stream().map(mini::deserialize).toList());
            var enchantments = io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT);
            for (String value : result.getStringList("enchantments")) {
                int split = value.lastIndexOf(':');
                if (split < 1) throw new IllegalArgumentException("Invalid enchantment " + value);
                var key = org.bukkit.NamespacedKey.fromString(value.substring(0, split).toLowerCase(java.util.Locale.ROOT));
                var enchantment = key == null ? null : enchantments.get(key);
                if (enchantment == null) throw new IllegalArgumentException("Unknown enchantment " + value);
                int level = Integer.parseInt(value.substring(split + 1));
                if (meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book)
                    book.addStoredEnchant(enchantment, level, true);
                else meta.addEnchant(enchantment, level, true);
            }
        });
        return item;
    }

    void spawn(CommandSender sender, String key, boolean apply) throws IOException, InvalidConfigurationException {
        Path file = plugin.root().resolve("migration/essentials/spawn.yml");
        if (!Files.isRegularFile(file) || Files.isSymbolicLink(file))
            throw new IllegalArgumentException("Stage a copy of EssentialsX spawn.yml in migration/essentials/.");
        ConfigurationSection roots = Settings.yaml(file).getConfigurationSection("spawns");
        if (roots == null || roots.getKeys(false).isEmpty()) throw new IllegalArgumentException("No EssentialsX spawn groups found.");
        List<String> names = roots.getKeys(false).stream().sorted().toList();
        if (key == null) {
            if (names.size() > 1) {
                plugin.say(sender, "Specify one of these EssentialsX spawn groups: " + String.join(", ", names));
                return;
            }
            key = names.getFirst();
        }
        var node = roots.getConfigurationSection(key);
        if (node == null || !names.contains(key)) throw new IllegalArgumentException("Unknown EssentialsX spawn group.");
        String worldName = node.getString("world-name", node.getString("world", ""));
        String worldUuid = node.getString("world-uuid");
        if (worldUuid == null && node.getString("world", "").length() == 36) worldUuid = node.getString("world");
        var world = worldUuid == null ? plugin.getServer().getWorld(worldName) : plugin.getServer().getWorld(UUID.fromString(worldUuid));
        if (world == null) throw new IllegalArgumentException("The selected spawn world is unavailable.");
        var spawn = SpawnPoint.of(new Location(world, SpawnPoint.number(node, "x"), SpawnPoint.number(node, "y"),
                SpawnPoint.number(node, "z"), (float) SpawnPoint.number(node, "yaw"), (float) SpawnPoint.number(node, "pitch")));
        if (apply) plugin.setSpawn(spawn);
        plugin.say(sender, (apply ? "Imported" : "Validated") + " EssentialsX spawn group " + key + " in " + world.getName() + ".");
    }
}
