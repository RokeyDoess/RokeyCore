package io.github.rokeydoess.rokeycore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;

record Settings(boolean economy, boolean teleportation, boolean merchants, boolean protection,
                Money money, String singular, String plural, long start, long cap, long payment,
                boolean offlinePayments, int backupMinutes, int backups, ZoneId zone, List<String> hiddenBalances,
                Teleport spawnTravel, Teleport playerTravel, long hereCost, int requestExpiry, int requestInterval,
                MerchantStock.Catalog stock, Region region, Map<String, CommandSetting> commands,
                Map<String, String> messages, boolean onlineNotifications, boolean offlineNotifications) {
    record Teleport(boolean enabled, long cost, int warmup, int cooldown, boolean move, boolean damage,
                    boolean dimension, boolean safe) {}
    record Region(int radius, boolean square, boolean spawn, boolean target, boolean hostileDamage, boolean pvp,
                  boolean indirect, boolean blocks, boolean entities, Set<SpawnReason> allowed) {}
    record CommandSetting(boolean enabled, List<String> aliases, Map<String, Boolean> subcommands) {}

    private static final List<String> FILES = List.of("config", "economy", "teleportation", "merchants",
            "spawn-protection", "commands", "messages");
    private static final String LEGACY_PREFIX = "<dark_gray>[<gold>RokeyCore</gold>]</dark_gray> ";

    static Settings load(RokeyCore plugin) throws IOException, InvalidConfigurationException {
        return load(plugin, false);
    }

    static Settings load(RokeyCore plugin, boolean recoverCommands) throws IOException, InvalidConfigurationException {
        Path root = plugin.getDataFolder().toPath();
        Files.createDirectories(root);
        for (String name : FILES) {
            if (!Files.exists(root.resolve(name + ".yml"))) plugin.saveResource(name + ".yml", false);
        }
        if (!Files.exists(root.resolve("stock-lists"))) plugin.saveResource("stock-lists/general.yml", false);
        var general = file(root, "config");
        var eco = file(root, "economy");
        var travel = file(root, "teleportation");
        var protect = file(root, "spawn-protection");
        var messages = file(root, "messages");
        boolean economy = general.flag("modules.economy", true);
        boolean teleportation = general.flag("modules.teleportation", true);
        boolean merchants = general.flag("modules.merchants", true);
        boolean protection = general.flag("modules.spawn-protection", true);
        Money money = new Money(unit(eco, "gold", "g", "#FFAA00"), unit(eco, "silver", "s", "#AAAAAA"),
                unit(eco, "copper", "c", "#C87845"), eco.flag("currency.show-zero", false));
        long start = eco.money("starting-balance", "0", money);
        long cap = eco.money("maximum-balance", "10000g", money);
        long payment = eco.money("maximum-payment", "100g", money);
        if (cap == 0 || start > cap || payment == 0 || payment > cap)
            throw eco.bad("maximum-balance", "Starting balance and payment limit must fit a positive balance cap.");
        var spawn = teleport(travel, "spawn", money, 2, 15);
        var player = teleport(travel, "player", money, 3, 30);
        long here = travel.money("player.here-cost", "0", money);
        if (!economy && teleportation && ((spawn.enabled && spawn.cost > 0) || (player.enabled && (player.cost > 0 || here > 0))))
            throw travel.bad("cost", "Paid travel requires the economy module.");
        var stock = MerchantStock.load(root.resolve("stock-lists"), file(root, "merchants"), money, merchants, economy);
        String shape = protect.string("shape", "circle");
        if (!Set.of("circle", "square").contains(shape)) throw protect.bad("shape", "Use circle or square.");
        Set<SpawnReason> allowed = new java.util.HashSet<>();
        for (String name : protect.strings("allowed-hostile-spawn-reasons")) {
            try { allowed.add(SpawnReason.valueOf(name)); }
            catch (IllegalArgumentException e) { throw protect.bad("allowed-hostile-spawn-reasons", "Unknown reason " + name); }
        }
        var region = new Region(protect.integer("radius", 32, 1, 4096), shape.equals("square"),
                protect.flag("hostile-spawning", true), protect.flag("hostile-targeting", true),
                protect.flag("hostile-damage", true), protect.flag("pvp", true),
                protect.flag("indirect-pvp", true), protect.flag("explosion-blocks", true),
                protect.flag("explosion-entities", true), Set.copyOf(allowed));
        Map<String, String> copy = new LinkedHashMap<>();
        for (String key : messages.yaml.getKeys(true)) {
            if (messages.yaml.isString(key)) {
                String value = messages.yaml.getString(key);
                if (key.equals("prefix") && value.equals(LEGACY_PREFIX)) continue;
                if (!Set.of("normal", "accent", "error").contains(key)) MiniMessage.miniMessage().deserialize(value);
                copy.put(key, value);
            }
        }
        color(messages, "normal", "gray");
        color(messages, "accent", "dark_gray");
        color(messages, "error", "red");
        ZoneId zone;
        try { zone = ZoneId.of(eco.string("statistics-zone", "UTC")); }
        catch (java.time.DateTimeException e) { throw eco.bad("statistics-zone", "Use an IANA time zone."); }
        Map<String, CommandSetting> commandSettings;
        try {
            commandSettings = commands(file(root, "commands"));
        } catch (IllegalArgumentException | InvalidConfigurationException e) {
            if (!recoverCommands) throw e;
            plugin.getLogger().warning("Invalid command configuration. Using recovery defaults: " + e.getMessage());
            var safeCommands = commands(new FileConfig(root.resolve("commands.yml"), new YamlConfiguration()));
            var recovery = new LinkedHashMap<>(safeCommands);
            for (String key : safeCommands.keySet()) {
                if (!key.equals("rokeycore")) recovery.put(key, new CommandSetting(false, safeCommands.get(key).aliases(), Map.of()));
            }
            recovery.put("rokeycore", new CommandSetting(true, List.of("rcore"),
                    Map.of("resolve", false, "importspawn", false, "importtrades", false)));
            commandSettings = Map.copyOf(recovery);
        }
        return new Settings(economy, teleportation, merchants, protection, money,
                eco.string("currency.singular", "silver"), eco.string("currency.plural", "silver"), start, cap,
                payment, eco.flag("allow-offline-payments", true), eco.integer("backup-interval-minutes", 1440, 0, 525600),
                eco.integer("backup-retention", 7, 1, 365), zone, hiddenBalances(eco), spawn, player, here,
                travel.integer("player.request-expiration-seconds", 60, 1, 600),
                travel.integer("player.request-interval-seconds", 5, 1, 600),
                stock, region, commandSettings, Map.copyOf(copy),
                messages.flag("notify-online-recipient", true), messages.flag("notify-offline-recipient", false));
    }

    Settings withStock(MerchantStock.Catalog replacement) {
        return new Settings(economy, teleportation, merchants, protection, money, singular, plural, start, cap,
                payment, offlinePayments, backupMinutes, backups, zone, hiddenBalances, spawnTravel, playerTravel, hereCost,
                requestExpiry, requestInterval, replacement, region, commands, messages, onlineNotifications, offlineNotifications);
    }

    TextColor normalColor() { return readColor(messages.getOrDefault("normal", "gray")); }
    TextColor accentColor() { return readColor(messages.getOrDefault("accent", "dark_gray")); }
    TextColor errorColor() { return readColor(messages.getOrDefault("error", "red")); }

    private static List<String> hiddenBalances(FileConfig eco) {
        String key = "leaderboard.hidden-accounts";
        List<String> accounts = eco.yaml.contains(key) ? eco.strings(key) : List.of("tax");
        if (accounts.stream().anyMatch(String::isBlank)) throw eco.bad(key, "Use nonempty account names or UUIDs.");
        return accounts.stream().map(String::strip).distinct().toList();
    }

    private static Map<String, CommandSetting> commands(FileConfig config) {
        Map<String, CommandSetting> result = new LinkedHashMap<>();
        Set<String> used = new java.util.HashSet<>(CommandRouter.DEFINITIONS.keySet());
        for (var entry : CommandRouter.DEFINITIONS.entrySet()) {
            String command = entry.getKey();
            List<String> aliases = config.yaml.contains(command + ".aliases")
                    ? config.strings(command + ".aliases") : entry.getValue().aliases();
            for (String alias : aliases) {
                if (!alias.matches("[a-z][a-z0-9_-]{0,31}") || !used.add(alias))
                    throw config.bad(command + ".aliases", "Invalid or conflicting alias " + alias);
            }
            Map<String, Boolean> subcommands = new LinkedHashMap<>();
            ConfigurationSection children = config.yaml.getConfigurationSection(command + ".subcommands");
            if (children != null) {
                for (String child : children.getKeys(false)) {
                    boolean editorAction = command.equals("merchant") && child.startsWith("editor-")
                            && StockEditor.OPERATIONS.contains(child.substring("editor-".length()));
                    if (!entry.getValue().children().contains(child) && !editorAction)
                        throw config.bad(command + ".subcommands." + child, "Unknown subcommand.");
                    subcommands.put(child, config.flag(command + ".subcommands." + child, true));
                }
            }
            boolean enabled = config.flag(command + ".enabled", true);
            if (command.equals("rokeycore") && (!enabled || !subcommands.getOrDefault("reload", true)))
                throw config.bad(command, "Keep /rokeycore reload enabled for configuration recovery.");
            result.put(command, new CommandSetting(enabled, List.copyOf(aliases), Map.copyOf(subcommands)));
        }
        return Map.copyOf(result);
    }

    static FileConfig file(Path root, String name) throws IOException, InvalidConfigurationException {
        Path path = root.resolve(name + ".yml");
        var config = new FileConfig(path, yaml(path));
        int version = config.integer("schema-version", 1, 1, Integer.MAX_VALUE);
        if (version > 1) throw config.bad("schema-version", "Unsupported newer configuration schema " + version);
        return config;
    }

    static YamlConfiguration yaml(Path path) throws IOException, InvalidConfigurationException {
        var yaml = new YamlConfiguration();
        try { yaml.load(path.toFile()); }
        catch (InvalidConfigurationException e) {
            throw new InvalidConfigurationException("Invalid YAML in " + path.getFileName(), e);
        }
        return yaml;
    }

    static void save(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Path staging = Files.createTempFile(path.getParent(), ".rokeycore-", ".tmp");
        try {
            Files.writeString(staging, content);
            Files.move(staging, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static Teleport teleport(FileConfig data, String key, Money money, int warmup, int cooldown) {
        String base = key + ".";
        return new Teleport(data.flag(base + "enabled", true), data.money(base + "cost", "0", money),
                data.integer(base + "warmup-seconds", warmup, 0, 120),
                data.integer(base + "cooldown-seconds", cooldown, 0, 86400),
                data.flag(base + "cancel-on-move", true), data.flag(base + "cancel-on-damage", true),
                data.flag(base + "cross-dimension", true), data.flag(base + "safe-destination", true));
    }

    private static Money.Unit unit(FileConfig data, String unit, String abbreviation, String defaultColor) {
        String path = "currency." + unit + ".";
        return new Money.Unit(data.string(path + "abbreviation", abbreviation), color(data, path + "color", defaultColor));
    }

    static TextColor readColor(String name) {
        return name.startsWith("#") ? TextColor.fromHexString(name) : NamedTextColor.NAMES.value(name);
    }

    private static TextColor color(FileConfig data, String key, String alternative) {
        TextColor color = readColor(data.string(key, alternative));
        if (color == null) throw data.bad(key, "Use a Minecraft color name or #RRGGBB.");
        return color;
    }

    record FileConfig(Path path, YamlConfiguration yaml) {
        IllegalArgumentException bad(String key, String detail) {
            return new IllegalArgumentException(path.getFileName() + " " + key + " — " + detail);
        }

        String string(String key, String fallback) {
            Object value = yaml.get(key);
            if (value == null) return fallback;
            if (value instanceof String string && !string.isBlank()) return string;
            throw bad(key, "Expected nonempty text.");
        }

        boolean flag(String key, boolean fallback) {
            Object value = yaml.get(key);
            if (value == null) return fallback;
            if (value instanceof Boolean flag) return flag;
            throw bad(key, "Expected true or false.");
        }

        int integer(String key, int fallback, int min, int max) {
            Object value = yaml.get(key);
            if (value == null) return fallback;
            if (value instanceof Integer integer && integer >= min && integer <= max) return integer;
            throw bad(key, "Expected an integer between " + min + " and " + max + ".");
        }

        long money(String key, String fallback, Money format) {
            Object value = yaml.get(key, fallback);
            if (value instanceof String || value instanceof Number) {
                try { return format.parse(value.toString()); }
                catch (IllegalArgumentException e) { throw bad(key, e.getMessage()); }
            }
            throw bad(key, "Expected a monetary amount.");
        }

        List<String> strings(String key) {
            Object value = yaml.get(key);
            if (value == null) return List.of();
            if (value instanceof List<?> list && list.stream().allMatch(String.class::isInstance))
                return list.stream().map(String.class::cast).toList();
            throw bad(key, "Expected a list of names.");
        }

        Material material(String key, String fallback) {
            String name = string(key, fallback);
            Material material = Material.matchMaterial(name);
            if (material == null || !material.isItem() || material.isAir()) throw bad(key, "Expected an item material.");
            return material;
        }
    }
}
