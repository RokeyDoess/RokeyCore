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

    void essentials(CommandSender sender, boolean apply) {
        Path root = plugin.root();
        long maximum = plugin.settings().cap();
        Money format = plugin.settings().money();
        UUID actor = RokeyCore.actor(sender);
        plugin.background(sender, () -> {
            Path directory = root.resolve("migration/essentials/userdata");
            if (!Files.isDirectory(directory)) throw new IllegalArgumentException("Stage EssentialsX data in migration/essentials/userdata.");
            var report = new StringBuilder("EssentialsX balance validation at ").append(Instant.now()).append('\n');
            var records = new ArrayList<Ledger.Legacy>();
            int invalid = 0;
            int missing = 0;
            BigInteger total = BigInteger.ZERO;
            try (var paths = Files.list(directory)) {
                for (Path file : paths.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList()) {
                    String filename = file.getFileName().toString();
                    try {
                        UUID id = UUID.fromString(filename.substring(0, filename.length() - 4));
                        if (!filename.equals(id + ".yml") || Files.isSymbolicLink(file)) throw new IllegalArgumentException("Invalid UUID filename or symbolic link.");
                        var yaml = Settings.yaml(file);
                        String value = balanceScalar(file);
                        if (value == null) {
                            report.append(id).append(" SKIP no explicit stored balance\n");
                            missing++;
                            continue;
                        }
                        long copper = Money.exactSilver(new BigDecimal(value));
                        if (copper > maximum) throw new IllegalArgumentException("Balance exceeds the configured cap.");
                        if (plugin.ledger().hasAccount(id)) throw new IllegalArgumentException("Existing or previously imported RokeyCore account.");
                        String name = yaml.getString("last-account-name", "");
                        if (!name.isEmpty() && !name.matches("[A-Za-z0-9_]{1,16}"))
                            throw new IllegalArgumentException("Invalid last account name.");
                        records.add(new Ledger.Legacy(new EconomyApi.Account(id, name), copper));
                        total = total.add(BigInteger.valueOf(copper));
                        report.append(id).append(" VALID ").append(copper).append(" copper (")
                                .append(format.plain(copper)).append(")\n");
                    } catch (IllegalArgumentException | IOException | InvalidConfigurationException e) {
                        report.append(filename.replaceAll("\\p{Cntrl}", " ")).append(" INVALID ")
                                .append(e.getMessage()).append('\n');
                        invalid++;
                    }
                }
            }
            String summary = records.size() + " valid, " + invalid + " invalid or conflicting, " + missing
                    + " without explicit balances. Total " + total + " copper (" + format.plain(total) + ").";
            report.append(summary).append('\n');
            Path target = root.resolve("exports/essentials-" + UUID.randomUUID() + ".txt");
            Settings.save(target, report.toString());
            if (!apply || invalid > 0 || records.isEmpty()) {
                return "EssentialsX dry validation. " + summary + " Report: " + target.getFileName();
            }
            var backup = plugin.ledger().backup(root.resolve("backups/manual"), 0);
            int count = plugin.ledger().importLegacy(records, actor);
            long unmatched = records.stream().filter(r -> plugin.ledger().balance(r.account().id()) != r.balance()).count();
            String result = "Imported " + count + " accounts. " + summary + " Current balance differences: " + unmatched
                    + ". Backup: " + backup.path().getFileName() + ".";
            Settings.save(target, report.append(result).append('\n').toString());
            return result + " Report: " + target.getFileName();
        });
    }

    private static String balanceScalar(Path file) throws IOException {
        // Preserve the original decimal digits, including precision a YAML double would discard.
        try (var reader = Files.newBufferedReader(file)) {
            var node = new org.yaml.snakeyaml.Yaml().compose(reader);
            if (!(node instanceof org.yaml.snakeyaml.nodes.MappingNode root))
                throw new IllegalArgumentException("Expected an EssentialsX userdata mapping.");
            String value = null;
            for (var tuple : root.getValue()) {
                if (tuple.getKeyNode() instanceof org.yaml.snakeyaml.nodes.ScalarNode key && key.getValue().equals("money")) {
                    if (value != null || !(tuple.getValueNode() instanceof org.yaml.snakeyaml.nodes.ScalarNode scalar))
                        throw new IllegalArgumentException("Invalid or duplicate money field.");
                    value = scalar.getValue();
                }
            }
            return value;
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
