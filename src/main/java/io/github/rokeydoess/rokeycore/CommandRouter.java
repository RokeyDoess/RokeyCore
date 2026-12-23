package io.github.rokeydoess.rokeycore;

import static net.kyori.adventure.text.Component.text;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

final class CommandRouter {
    record Definition(String group, boolean admin, boolean player, String usage, List<String> aliases, List<String> children) {}
    private static final Map<String, String> ECO_USAGE = Map.ofEntries(
            Map.entry("give", "<player> <amount> [reason]"), Map.entry("take", "<player> <amount> [reason]"),
            Map.entry("set", "<player> <amount> [reason]"), Map.entry("reset", "<player>"),
            Map.entry("history", "<player> [page]"), Map.entry("stats", "<player> [period]"),
            Map.entry("overview", "[period]"), Map.entry("transaction", "<id>"), Map.entry("reverse", "<id>"),
            Map.entry("freeze", "<player>"), Map.entry("unfreeze", "<player>"), Map.entry("export", ""),
            Map.entry("backup", ""), Map.entry("import", "essentials [dry-run|apply]"), Map.entry("status", ""));
    static final Map<String, Definition> DEFINITIONS = definitions();
    static final List<String> PERIODS = List.of("today", "7d", "30d", "all");
    private final RokeyCore plugin;

    CommandRouter(RokeyCore plugin) { this.plugin = plugin; }

    private static Map<String, Definition> definitions() {
        var result = new LinkedHashMap<String, Definition>();
        result.put("rokeycore", new Definition("", true, false, "<subcommand>", List.of("rcore"),
                List.of("help", "status", "reload", "validate", "version", "debug", "pending", "resolve", "importspawn", "importtrades")));
        result.put("balance", new Definition("economy", false, false, "[player]", List.of("bal", "money"), List.of()));
        result.put("baltop", new Definition("economy", false, false, "[page]", List.of("balancetop"), List.of()));
        result.put("pay", new Definition("economy", false, true, "<player> <amount>", List.of(), List.of()));
        result.put("paytoggle", new Definition("economy", false, true, "", List.of(), List.of()));
        result.put("transactionhistory", new Definition("economy", false, true, "[page]", List.of("transactions", "history"), List.of()));
        result.put("economystats", new Definition("economy", false, true, "[period]", List.of("ecostats"), List.of()));
        result.put("eco", new Definition("economy", true, false, "<subcommand>", List.of("economy"),
                ECO_USAGE.keySet().stream().sorted().toList()));
        result.put("spawn", new Definition("spawn", false, true, "", List.of(), List.of()));
        result.put("setspawn", new Definition("", true, true, "", List.of(), List.of()));
        result.put("tpa", new Definition("requests", false, true, "<player>", List.of("tpask"), List.of()));
        result.put("tpahere", new Definition("requests", false, true, "<player>", List.of(), List.of()));
        result.put("tpaccept", new Definition("requests", false, true, "[player]", List.of("tpyes"), List.of()));
        result.put("tpdeny", new Definition("requests", false, true, "[player]", List.of("tpno"), List.of()));
        result.put("tpcancel", new Definition("travel", false, true, "", List.of(), List.of()));
        result.put("tptoggle", new Definition("requests", false, true, "", List.of(), List.of()));
        result.put("merchant", new Definition("merchant", true, false, "<subcommand>", List.of("merchants"),
                List.of("editor", "preview", "prices", "inspect", "refresh", "restock", "reload", "validate")));
        result.put("spawnprotection", new Definition("protection", true, false, "<subcommand>", List.of(),
                List.of("status", "visualize", "reload")));
        return java.util.Collections.unmodifiableMap(result);
    }

    private static String permission(String command, String subcommand) {
        return "rokeycore.command." + command + (subcommand == null ? "" : "." + subcommand);
    }

    private void permission(String name, boolean admin) {
        var manager = plugin.getServer().getPluginManager();
        if (manager.getPermission(name) == null)
            manager.addPermission(new Permission(name, admin ? PermissionDefault.OP : PermissionDefault.TRUE));
    }

    void register() {
        for (var entry : DEFINITIONS.entrySet()) {
            String command = entry.getKey();
            var spec = entry.getValue();
            permission(permission(command, null), spec.admin);
            for (String sub : spec.children) permission(permission(command, sub), spec.admin);
        }
        for (String action : StockEditor.OPERATIONS) permission(permission("merchant", "editor." + action), true);
        permission("rokeycore.balance.others", true);
        permission("rokeycore.merchant.purchase", false);
        // Bypasses are opt-in, including for operators, so server playtesting uses ordinary rules.
        var manager = plugin.getServer().getPluginManager();
        for (String bypass : List.of("cost", "cooldown", "warmup", "dimension", "safety", "move", "damage", "toggle", "rate")) {
            String name = "rokeycore.teleport.bypass." + bypass;
            if (manager.getPermission(name) == null) manager.addPermission(new Permission(name, PermissionDefault.FALSE));
        }
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            for (var entry : DEFINITIONS.entrySet()) {
                String command = entry.getKey();
                register(event.registrar(), command, command);
                for (String alias : plugin.settings().commands().get(command).aliases())
                    register(event.registrar(), command, alias);
            }
        });
    }

    private void register(io.papermc.paper.command.brigadier.Commands commands, String command, String label) {
        if (commands.getDispatcher().getRoot().getChild(label) != null) {
            plugin.getLogger().warning("Command /" + label + " is already registered. Skipping RokeyCore registration.");
            return;
        }
        commands.register(label, "RokeyCore " + command, new BasicCommand() {
            @Override public boolean canUse(CommandSender sender) {
                return (label.equals(command) || plugin.settings().commands().get(command).aliases().contains(label))
                        && available(sender, command, null);
            }

            @Override public void execute(CommandSourceStack source, String[] args) {
                if (canUse(source.getSender())) run(source.getSender(), command, args);
            }

            @Override public Collection<String> suggest(CommandSourceStack source, String[] args) {
                return canUse(source.getSender()) ? suggestions(source.getSender(), command, args) : List.of();
            }
        });
    }

    boolean available(CommandSender sender, String command, String child) {
        Definition spec = DEFINITIONS.get(command);
        Settings settings = plugin.settings();
        var state = settings.commands().get(command);
        return state.enabled() && sender.hasPermission(permission(command, null))
                && (child == null || (spec.children.contains(child) && state.subcommands().getOrDefault(child, true)
                && sender.hasPermission(permission(command, child))))
                && (!spec.player || sender instanceof Player)
                && switch (spec.group) {
                    case "economy" -> settings.economy();
                    case "spawn" -> settings.teleportation() && settings.spawnTravel().enabled();
                    case "requests" -> settings.teleportation() && settings.playerTravel().enabled();
                    case "travel" -> settings.teleportation();
                    case "merchant" -> settings.merchants();
                    case "protection" -> settings.protection();
                    default -> true;
                };
    }

    boolean editorAvailable(CommandSender sender, String action) {
        return available(sender, "merchant", "editor") && StockEditor.OPERATIONS.contains(action)
                && plugin.settings().commands().get("merchant").subcommands().getOrDefault("editor-" + action, true)
                && sender.hasPermission(permission("merchant", "editor." + action));
    }

    void run(CommandSender sender, String command, String[] arguments) {
        try {
            if (!available(sender, command, null)) throw new IllegalArgumentException("Command is unavailable.");
            Definition definition = DEFINITIONS.get(command);
            String[] args = Arrays.stream(arguments).filter(arg -> !arg.isEmpty()).toArray(String[]::new);
            if (!definition.children.isEmpty()) {
                if (args.length == 0 && command.equals("rokeycore") && available(sender, "rokeycore", "help")) {
                    help(sender, null);
                    return;
                }
                if (args.length == 0) { help(sender, command); return; }
                String sub = args[0].toLowerCase(Locale.ROOT);
                if (!available(sender, command, sub)) throw new IllegalArgumentException("Subcommand is unavailable. Run /" + command + " for options.");
                args = Arrays.copyOfRange(args, 1, args.length);
                switch (command) {
                    case "rokeycore" -> root(sender, sub, args);
                    case "eco" -> plugin.economy().admin(sender, sub, args);
                    case "merchant" -> merchant(sender, sub, args);
                    case "spawnprotection" -> protection(sender, sub, args);
                    default -> throw new IllegalArgumentException("Unknown command.");
                }
                return;
            }
            if (args.length == 1 && args[0].equals("?")) { help(sender, command); return; }
            switch (command) {
                case "balance", "baltop", "pay", "paytoggle", "transactionhistory", "economystats" ->
                        plugin.economy().playerCommand(sender, command, args);
                case "spawn" -> { length(args, 0, 0, "/spawn"); plugin.travel().spawn(player(sender)); }
                case "setspawn" -> {
                    length(args, 0, 0, "/setspawn");
                    plugin.setSpawn(SpawnPoint.of(player(sender).getLocation()));
                    plugin.notice(sender, "Spawn set.");
                }
                case "tpa", "tpahere" -> {
                    length(args, 1, 1, "/" + command + " <player>");
                    Player target = plugin.getServer().getPlayerExact(args[0]);
                    if (target == null) throw new IllegalArgumentException("That player is offline.");
                    plugin.travel().request(player(sender), target, command.equals("tpahere"));
                }
                case "tpaccept", "tpdeny" -> {
                    length(args, 0, 1, "/" + command + " [player]");
                    plugin.travel().respond(player(sender), args.length == 0 ? null : args[0], command.equals("tpaccept"));
                }
                case "tptoggle" -> { length(args, 0, 0, "/tptoggle"); plugin.travel().toggle(player(sender)); }
                case "tpcancel" -> { length(args, 0, 0, "/tpcancel"); plugin.travel().cancel(player(sender)); }
                default -> throw new IllegalArgumentException("Unknown command.");
            }
        } catch (Exception e) { plugin.report(sender, e); }
    }

    private void help(CommandSender sender, String only) {
        for (var entry : DEFINITIONS.entrySet()) {
            String command = entry.getKey();
            if ((only != null && !only.equals(command)) || !available(sender, command, null)) continue;
            var definition = entry.getValue();
            if (definition.children.isEmpty()) plugin.say(sender, ("/" + command + " " + definition.usage).strip());
            else for (String child : definition.children) {
                if (!available(sender, command, child)) continue;
                String usage = switch (command) {
                    case "eco" -> ECO_USAGE.getOrDefault(child, "");
                    case "merchant" -> child.equals("preview") ? "[list]" : child.equals("editor") ? "[operation]" : "";
                    case "rokeycore" -> switch (child) {
                        case "reload" -> "[module]";
                        case "resolve" -> "<id> <delivered|refund>";
                        case "importspawn" -> "[group] [dry-run|apply]";
                        case "importtrades" -> "[list] [dry-run|apply]";
                        default -> "";
                    };
                    default -> "";
                };
                plugin.say(sender, ("/" + command + " " + child + " " + usage).strip());
            }
        }
    }

    private void root(CommandSender sender, String child, String[] args) throws Exception {
        switch (child) {
            case "help" -> { length(args, 0, 0, "/rokeycore help"); help(sender, null); }
            case "version" -> { length(args, 0, 0, "/rokeycore version"); plugin.say(sender, plugin.getPluginMeta().getVersion()); }
            case "validate" -> {
                length(args, 0, 0, "/rokeycore validate");
                Settings.load(plugin);
                SpawnPoint.load(plugin.root().resolve("data/spawn.yml"));
                plugin.say(sender, "Configuration files validated.");
            }
            case "reload" -> {
                length(args, 0, 1, "/rokeycore reload [module]");
                plugin.reload(args.length == 0 ? null : args[0]);
                plugin.say(sender, "Configuration reloaded. New alias registrations require a restart.");
            }
            case "status", "debug" -> {
                length(args, 0, 0, "/rokeycore " + child);
                var settings = plugin.settings();
                plugin.say(sender, "RokeyCore " + plugin.getPluginMeta().getVersion() + " • economy " + settings.economy()
                        + " • travel " + settings.teleportation() + " • merchants " + settings.merchants() + " • protection " + settings.protection());
                plugin.say(sender, "Vault economy: " + plugin.provider() + " • QuickShop: " + dependency("QuickShop-Hikari")
                        + " • JustJobs: " + dependency("JustJobs") + " • LuckPerms: " + dependency("LuckPerms"));
                plugin.background(sender, () -> "SQLite health: " + plugin.ledger().health() + " • pending operations shown: " + plugin.ledger().pending().size());
                if (child.equals("debug")) plugin.say(sender, "Recent operational error types: " + plugin.errors());
            }
            case "pending" -> {
                length(args, 0, 0, "/rokeycore pending");
                var entries = plugin.ledger().pending();
                if (entries.isEmpty()) plugin.say(sender, "No interrupted purchases or teleports.");
                for (var pending : entries)
                    plugin.say(sender, text(pending.id() + " " + pending.type() + " " + pending.account() + " ")
                            .append(plugin.settings().money().component(pending.copper())).append(text(" " + pending.details())));
            }
            case "resolve" -> {
                length(args, 2, 2, "/rokeycore resolve <id> <delivered|refund>");
                UUID id = id(args[0]);
                boolean delivered = args[1].equals("delivered");
                if (!delivered && !args[1].equals("refund")) throw new IllegalArgumentException("Use delivered or refund.");
                String type = plugin.ledger().read(c -> {
                    try (var statement = Ledger.sql(c, "SELECT type FROM pending WHERE uuid=?", id);
                         var rows = statement.executeQuery()) { return rows.next() ? rows.getString(1) : ""; }
                });
                if (type.equals("MERCHANT")) plugin.merchants().finish(id, delivered, RokeyCore.actor(sender));
                else plugin.ledger().write(c -> { plugin.ledger().resolve(c, id, delivered, RokeyCore.actor(sender)); return null; });
                plugin.say(sender, "Resolved transaction " + id + ".");
            }
            case "importspawn", "importtrades" -> {
                boolean spawn = child.equals("importspawn");
                String usage = "/rokeycore " + child + (spawn ? " [group]" : " [list]") + " [dry-run|apply]";
                length(args, 0, 2, usage);
                var modes = Set.of("dry-run", "apply");
                String name = args.length == 0 || modes.contains(args[0]) ? null : args[0];
                String mode = args.length > (name == null ? 0 : 1) ? args[args.length - 1] : "apply";
                if ((name == null && args.length > 1) || !modes.contains(mode))
                    throw new IllegalArgumentException("Usage: " + usage);
                if (spawn) plugin.migrations().spawn(sender, name, mode.equals("apply"));
                else plugin.migrations().wanderingTrades(sender, name, mode.equals("apply"));
            }
            default -> throw new IllegalArgumentException("Unknown administrative command.");
        }
    }

    private String dependency(String name) {
        var dependency = plugin.getServer().getPluginManager().getPlugin(name);
        return dependency == null ? "missing" : dependency.isEnabled() ? dependency.getPluginMeta().getVersion() : "disabled";
    }

    private void merchant(CommandSender sender, String child, String[] args) throws Exception {
        switch (child) {
            case "prices" -> {
                length(args, 0, 0, "/merchant prices");
                if (!plugin.getServer().getPluginManager().isPluginEnabled("QuickShop-Hikari"))
                    throw new IllegalArgumentException("QuickShop-Hikari is required for a price export.");
                QuickShopBridge.exportPrices(plugin, sender);
            }
            case "editor" -> plugin.stockEditor().command(player(sender), args);
            case "preview" -> {
                length(args, 0, 1, "/merchant preview [list]");
                plugin.merchants().preview(player(sender), args.length == 0 ? null : args[0]);
            }
            case "validate" -> {
                length(args, 0, 0, "/merchant validate");
                Settings.load(plugin);
                plugin.say(sender, "Merchant configuration validated.");
            }
            case "reload" -> {
                length(args, 0, 0, "/merchant reload");
                plugin.reload("merchants");
                plugin.say(sender, "Merchant settings reloaded.");
            }
            case "inspect", "refresh", "restock" -> {
                length(args, 0, 0, "/merchant " + child);
                if (!(player(sender).getTargetEntity(8) instanceof WanderingTrader trader))
                    throw new IllegalArgumentException("Look at a nearby wandering trader.");
                switch (child) {
                    case "inspect" -> plugin.merchants().inspect(sender, trader);
                    case "refresh" -> { plugin.merchants().refresh(trader); plugin.say(sender, "Merchant offers refreshed."); }
                    case "restock" -> { plugin.merchants().restock(trader); plugin.say(sender, "Merchant stock restored."); }
                }
            }
            default -> throw new IllegalArgumentException("Unknown merchant command.");
        }
    }

    private void protection(CommandSender sender, String child, String[] args) throws Exception {
        length(args, 0, 0, "/spawnprotection " + child);
        switch (child) {
            case "status" -> plugin.protection().status(sender);
            case "visualize" -> plugin.protection().visualize(player(sender));
            case "reload" -> { plugin.reload("spawn-protection"); plugin.say(sender, "Spawn protection reloaded."); }
        }
    }

    private Collection<String> suggestions(CommandSender sender, String command, String[] args) {
        int index = Math.max(0, args.length - 1);
        String prefix = args.length == 0 ? "" : args[index].toLowerCase(Locale.ROOT);
        var children = DEFINITIONS.get(command).children;
        List<String> options = List.of();
        if (!children.isEmpty() && index == 0) {
            options = children.stream().filter(child -> available(sender, command, child)).toList();
        } else if (!children.isEmpty() && !available(sender, command, args[0])) return List.of();
        else if (index == 0 && Set.of("pay", "balance", "tpa", "tpahere").contains(command)
                && (!command.equals("balance") || sender.hasPermission("rokeycore.balance.others"))) options = online();
        else if (index == 0 && Set.of("tpaccept", "tpdeny").contains(command) && sender instanceof Player player)
            options = plugin.travel().incoming(player);
        else if (index == 0 && command.equals("economystats")) options = PERIODS;
        else if (index == 1 && command.equals("eco")) {
            options = switch (args[0]) {
                case "give", "take", "set", "reset", "history", "stats", "freeze", "unfreeze" -> online();
                case "overview" -> PERIODS;
                case "import" -> List.of("essentials");
                default -> List.of();
            };
        } else if (index == 2 && command.equals("eco") && args[0].equals("stats")) options = PERIODS;
        else if (index == 2 && command.equals("eco") && args[0].equals("import")) options = List.of("dry-run", "apply");
        else if (index == 1 && command.equals("rokeycore") && args[0].equals("reload"))
            options = List.of("economy", "teleportation", "merchants", "spawn-protection", "commands", "messages");
        else if (index == 2 && command.equals("rokeycore") && args[0].equals("resolve")) options = List.of("delivered", "refund");
        else if (index == 1 && command.equals("merchant") && args[0].equals("preview"))
            options = List.copyOf(plugin.settings().stock().lists().keySet());
        else if (command.equals("merchant") && args[0].equals("editor")) options = plugin.stockEditor().suggest(sender, args, index);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).sorted().toList();
    }

    private List<String> online() { return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList(); }

    static void length(String[] args, int minimum, int maximum, String usage) {
        if (args.length < minimum || args.length > maximum) throw new IllegalArgumentException("Usage: " + usage);
    }

    static Player player(CommandSender sender) {
        if (sender instanceof Player player) return player;
        throw new IllegalArgumentException("This operation requires an in-game player.");
    }

    static UUID id(String id) {
        try { return UUID.fromString(id); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Enter a valid transaction UUID."); }
    }
}
