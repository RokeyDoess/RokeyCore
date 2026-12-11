package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.CommandRouter.*;
import static net.kyori.adventure.text.Component.text;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class EconomyCommands implements Listener {
    private static final int PAGE = 10;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm z");
    private final RokeyCore plugin;

    EconomyCommands(RokeyCore plugin) { this.plugin = plugin; }

    private Money money() { return plugin.settings().money(); }
    private Ledger ledger() { return plugin.ledger(); }

    void playerCommand(CommandSender sender, String command, String[] args) {
        switch (command) {
            case "balance" -> {
                length(args, 0, 1, "/balance [player]");
                if (args.length > 0 && !sender.hasPermission("rokeycore.balance.others"))
                    throw new IllegalArgumentException("You do not have permission to inspect other balances.");
                var account = args.length == 0 ? RokeyCore.account(player(sender)) : resolve(args[0], false);
                var profile = ledger().profile(account.id());
                if (profile == null) throw new IllegalArgumentException("Economy account does not exist.");
                plugin.say(sender, text(display(account) + " balance: ").append(money().component(profile.balance())));
            }
            case "baltop" -> {
                length(args, 0, 1, "/baltop [page]");
                leaderboard(sender, page(args, 0));
            }
            case "pay" -> {
                length(args, 2, 10, "/pay <player> <amount>");
                pay(player(sender), args[0], String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            case "paytoggle" -> {
                length(args, 0, 0, "/paytoggle");
                plugin.notice(sender, ledger().togglePayments(RokeyCore.account(player(sender)))
                        ? "Incoming payments enabled." : "Incoming payments disabled.");
            }
            case "transactionhistory" -> {
                length(args, 0, 1, "/transactionhistory [page]");
                history(sender, RokeyCore.account(player(sender)), page(args, 0), "/rokeycore:transactionhistory");
            }
            case "economystats" -> {
                length(args, 0, 1, "/economystats [period]");
                statistics(sender, RokeyCore.account(player(sender)), period(args, 0));
            }
            case "wallet" -> {
                length(args, 0, 0, "/wallet");
                wallet(player(sender));
            }
        }
    }

    private EconomyApi.Account resolve(String name, boolean allowNew) {
        Player player = plugin.getServer().getPlayerExact(name);
        if (player != null) return RokeyCore.account(player);
        var existing = ledger().account(name);
        if (existing != null) return existing;
        if (allowNew) {
            var known = plugin.getServer().getOfflinePlayerIfCached(name);
            if (known != null) return RokeyCore.account(known);
            try { return new EconomyApi.Account(UUID.fromString(name), ""); }
            catch (IllegalArgumentException ignored) {
                throw new IllegalArgumentException("Unknown account. Use a known player name or explicit UUID.");
            }
        }
        throw new IllegalArgumentException("Economy account does not exist.");
    }

    private static String display(EconomyApi.Account account) { return account.name().isBlank() ? account.id().toString() : account.name(); }

    private void pay(Player sender, String recipient, String input) {
        var account = resolve(recipient, false);
        Player online = plugin.getServer().getPlayer(account.id());
        if (online == null && !plugin.settings().offlinePayments()) throw new IllegalArgumentException("Offline payments are disabled.");
        long amount = money().parse(input);
        if (amount <= 0 || amount > plugin.settings().payment())
            throw new IllegalArgumentException("Payments must be positive and at most " + money().plain(plugin.settings().payment()) + ".");
        ledger().transfer(RokeyCore.account(sender), account, amount, online == null && plugin.settings().offlineNotifications());
        plugin.notice(sender, text("Paid " + display(account) + " ").append(money().component(amount)).append(text(".")));
        if (online != null && plugin.settings().onlineNotifications()) notifyPayment(online, sender.getName(), amount);
    }

    private void notifyPayment(Player player, String sender, long amount) {
        plugin.notice(player, text(sender + " paid you ").append(money().component(amount)).append(text(".")));
    }

    void notifyPayments(Player player) {
        if (!plugin.settings().offlineNotifications()) return;
        for (var notice : ledger().notices(player.getUniqueId())) notifyPayment(player, notice.from(), notice.copper());
    }

    private static int page(String[] args, int index) {
        if (args.length <= index) return 1;
        try {
            int value = Integer.parseInt(args[index]);
            if (value >= 1 && value <= 100_000) return value;
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("Page must be a positive integer.");
        }
        throw new IllegalArgumentException("Page must be between 1 and 100000.");
    }

    private static String period(String[] args, int index) {
        String period = args.length <= index ? "all" : args[index].toLowerCase(Locale.ROOT);
        if (!PERIODS.contains(period)) throw new IllegalArgumentException("Choose today, 7d, 30d, or all.");
        return period;
    }

    static long since(String period, java.time.ZoneId zone, Instant now) {
        LocalDate today = now.atZone(zone).toLocalDate();
        return switch (period) {
            case "today" -> today.atStartOfDay(zone).toInstant().toEpochMilli();
            case "7d" -> today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
            case "30d" -> today.minusDays(29).atStartOfDay(zone).toInstant().toEpochMilli();
            default -> 0;
        };
    }

    private void leaderboard(CommandSender sender, int page) {
        int offset = (page - 1) * PAGE;
        var hidden = plugin.settings().hiddenBalances();
        plugin.async(sender, () -> ledger().leaderboard(offset, PAGE + 1, hidden), rows -> {
            var accent = plugin.settings().accentColor();
            plugin.notice(sender, "Top Balances - Page " + page);
            for (int i = 0; i < Math.min(PAGE, rows.size()); i++) {
                var entry = rows.get(i);
                sender.sendMessage(text((offset + i + 1) + ". " + display(entry.account()) + " — ", accent)
                        .append(money().component(entry.balance())));
            }
            if (rows.isEmpty()) sender.sendMessage(text("No accounts on this page."));
            pagination(sender, "/rokeycore:baltop", page, rows.size() > PAGE);
        });
    }

    private void history(CommandSender sender, EconomyApi.Account account, int page, String command) {
        plugin.async(sender, () -> ledger().history(account.id(), (page - 1) * PAGE, PAGE + 1), rows -> {
            plugin.say(sender, display(account) + " transaction history • page " + page);
            for (var entry : rows.subList(0, Math.min(PAGE, rows.size()))) entry(sender, entry, false);
            if (rows.isEmpty()) sender.sendMessage(text("No transactions on this page."));
            pagination(sender, command, page, rows.size() > PAGE);
        });
    }

    private void entry(CommandSender sender, Ledger.Entry entry, boolean detail) {
        var time = TIMESTAMP.withZone(plugin.settings().zone()).format(Instant.ofEpochMilli(entry.time()));
        String direction = entry.delta() > 0 ? "+" : "";
        String other = entry.counterpart() == null ? "" : " with " + entry.counterpart();
        sender.sendMessage(text(time + " • " + direction).append(money().component(entry.delta()))
                .append(text(" • " + label(entry.category()) + other + " • " + readableDetail(entry))));
        if (detail) sender.sendMessage(text(entry.id() + " • " + entry.account() + " • ")
                .append(money().component(entry.before())).append(text(" → ")).append(money().component(entry.after()))
                .append(text(" • " + entry.source() + " • actor " + (entry.actor() == null ? "console/system" : entry.actor())
                        + (entry.related() == null ? "" : " • reverses " + entry.related()) + " • " + entry.metadata())));
    }

    private static String readableDetail(Ledger.Entry entry) {
        if (entry.category() != EconomyApi.Category.MERCHANT) return entry.description();
        String[] fields = entry.description().split("\\|", 7);
        return fields.length == 7 ? "Purchased " + fields[3] + " × " + fields[6] : "Merchant purchase";
    }

    private static void pagination(CommandSender sender, String command, int page, boolean next) {
        Component buttons = Component.empty();
        if (page > 1) buttons = buttons.append(text("[Previous]", NamedTextColor.YELLOW)
                .clickEvent(ClickEvent.runCommand(command + " " + (page - 1))));
        if (next) buttons = buttons.append(text(" [Next]", NamedTextColor.YELLOW)
                .clickEvent(ClickEvent.runCommand(command + " " + (page + 1))));
        if (page > 1 || next) sender.sendMessage(buttons);
    }

    private void statistics(CommandSender sender, EconomyApi.Account account, String period) {
        long start = since(period, plugin.settings().zone(), Instant.now());
        plugin.async(sender, () -> account == null ? ledger().overview(start)
                : new Ledger.Overview(ledger().totals(account.id(), start), null, null), result -> {
            var income = result.totals().income();
            var expenses = result.totals().expense();
            plugin.say(sender, (account == null ? "Server economy" : display(account) + " economy") + " • " + period
                    + " • " + plugin.settings().zone());
            amount(sender, "Income", sum(income));
            amount(sender, "Expenses", sum(expenses));
            amount(sender, "Net recorded movement", sum(income).subtract(sum(expenses)));
            if (result.supply() != null) {
                amount(sender, "Circulation at period start", result.openingBalance());
                overview(sender, result.supply(), income, expenses);
            }
            for (var category : EconomyApi.Category.values()) {
                if (income.containsKey(category)) amount(sender, "Income · " + label(category), income.get(category));
                if (expenses.containsKey(category)) amount(sender, "Spending · " + label(category), expenses.get(category));
            }
        });
    }

    private void overview(CommandSender sender, Ledger.Supply supply, Map<EconomyApi.Category, BigInteger> income,
                          Map<EconomyApi.Category, BigInteger> expenses) {
        Set<EconomyApi.Category> classified = Set.of(EconomyApi.Category.STARTING, EconomyApi.Category.MIGRATION,
                EconomyApi.Category.ADMIN, EconomyApi.Category.MERCHANT, EconomyApi.Category.TELEPORT, EconomyApi.Category.JOBS);
        BigInteger created = classified.stream().map(category -> get(income, category)).reduce(BigInteger.ZERO, BigInteger::add);
        BigInteger destroyed = classified.stream().map(category -> get(expenses, category)).reduce(BigInteger.ZERO, BigInteger::add);
        amount(sender, "Current circulation", supply.balance());
        sender.sendMessage(text("Accounts: " + supply.accounts() + " • reconciliation discrepancies: " + supply.discrepancies()));
        amount(sender, "Average balance", supply.accounts() == 0 ? BigInteger.ZERO : supply.balance().divide(BigInteger.valueOf(supply.accounts())));
        amount(sender, "Median balance", supply.median());
        amount(sender, "Known money created", created);
        amount(sender, "Known money destroyed", destroyed);
        amount(sender, "Known net supply change", created.subtract(destroyed));
        amount(sender, "Player payment volume", get(income, EconomyApi.Category.PLAYER_PAYMENT));
        amount(sender, "Unknown external volume",
                get(income, EconomyApi.Category.UNKNOWN_EXTERNAL).add(get(expenses, EconomyApi.Category.UNKNOWN_EXTERNAL)));
        amount(sender, "Merchant net revenue", get(expenses, EconomyApi.Category.MERCHANT).subtract(get(income, EconomyApi.Category.MERCHANT)));
        amount(sender, "Teleport net revenue", get(expenses, EconomyApi.Category.TELEPORT).subtract(get(income, EconomyApi.Category.TELEPORT)));
        amount(sender, "Administrative net adjustments", get(income, EconomyApi.Category.ADMIN).subtract(get(expenses, EconomyApi.Category.ADMIN)));
    }

    private static BigInteger get(Map<EconomyApi.Category, BigInteger> values, EconomyApi.Category category) {
        return values.getOrDefault(category, BigInteger.ZERO);
    }

    private static BigInteger sum(Map<EconomyApi.Category, BigInteger> values) {
        return values.values().stream().reduce(BigInteger.ZERO, BigInteger::add);
    }

    private void amount(CommandSender sender, String label, BigInteger value) {
        sender.sendMessage(text(label + ": ").append(money().component(value)));
    }

    private static String label(EconomyApi.Category category) {
        return switch (category) {
            case STARTING -> "Starting balance";
            case MIGRATION -> "Migration";
            case PLAYER_PAYMENT -> "Player payments";
            case MERCHANT -> "Wandering merchants";
            case TELEPORT -> "Teleportation";
            case ADMIN -> "Administrative adjustments";
            case REVERSAL -> "Reversal";
            case UNKNOWN_EXTERNAL -> "Unknown external transaction";
            case JOBS -> "Job earnings";
            case SHOP_PURCHASE -> "Shop purchases";
            case SHOP_SALE -> "Shop sales";
            case EXTERNAL -> "External transaction";
        };
    }

    void admin(CommandSender sender, String child, String[] args) throws IOException {
        UUID actor = RokeyCore.actor(sender);
        switch (child) {
            case "give", "take", "set", "reset" -> {
                boolean reset = child.equals("reset");
                length(args, reset ? 1 : 2, reset ? 1 : 80, "/eco " + child + " <player>" + (reset ? "" : " <amount> [reason]"));
                var account = resolve(args[0], child.equals("give") || child.equals("set"));
                int next = reset ? 1 : 2;
                while (next < args.length && args[next].matches("[0-9]+[a-zA-Z]+")) next++;
                long amount = reset ? 0 : money().parse(String.join(" ", Arrays.copyOfRange(args, 1, next)));
                if (amount == 0 && (child.equals("give") || child.equals("take"))) throw new IllegalArgumentException("Enter a positive amount.");
                if (next < args.length && args[next].equals("--")) next++;
                String reason = next == args.length ? "Administrative " + child : String.join(" ", Arrays.copyOfRange(args, next, args.length));
                var result = ledger().adjust(account, child, amount, reason, actor);
                plugin.say(sender, text(display(account) + " balance: ").append(money().component(result.resultingBalances().getFirst()))
                        .append(text(" • transaction " + result.transaction())));
            }
            case "history" -> {
                length(args, 1, 2, "/eco history <player> [page]");
                var account = resolve(args[0], false);
                history(sender, account, page(args, 1), "/rokeycore:eco history " + account.id());
            }
            case "stats" -> {
                length(args, 1, 2, "/eco stats <player> [period]");
                statistics(sender, resolve(args[0], false), period(args, 1));
            }
            case "overview" -> {
                length(args, 0, 1, "/eco overview [period]");
                statistics(sender, null, period(args, 0));
            }
            case "transaction" -> {
                length(args, 1, 1, "/eco transaction <id>");
                var entries = ledger().entries(id(args[0]));
                if (entries.isEmpty()) throw new IllegalArgumentException("Transaction does not exist.");
                for (var item : entries) entry(sender, item, true);
            }
            case "reverse" -> {
                length(args, 1, 1, "/eco reverse <id>");
                var reversal = ledger().reverse(id(args[0]), actor);
                plugin.say(sender, "Reversal committed. Transaction " + reversal.transaction() + ".");
            }
            case "freeze", "unfreeze" -> {
                length(args, 1, 1, "/eco " + child + " <player>");
                var account = resolve(args[0], false);
                ledger().freeze(account, child.equals("freeze"), actor);
                plugin.say(sender, display(account) + (child.equals("freeze") ? " frozen." : " unfrozen."));
            }
            case "export" -> {
                length(args, 0, 0, "/eco export");
                Money format = money();
                plugin.background(sender, () -> {
                    var directory = plugin.root().resolve("exports");
                    Files.createDirectories(directory);
                    var file = directory.resolve("ledger-" + UUID.randomUUID() + ".csv");
                    ledger().export(file, format);
                    return "Export created in exports/" + file.getFileName() + ".";
                });
            }
            case "backup" -> {
                length(args, 0, 0, "/eco backup");
                plugin.background(sender, () -> "Snapshot created in backups/manual/"
                        + ledger().backup(plugin.root().resolve("backups/manual"), 0).path().getFileName() + ".");
            }
            case "import" -> {
                length(args, 1, 2, "/eco import essentials [dry-run|apply]");
                if (!args[0].equals("essentials") || (args.length == 2 && !Set.of("dry-run", "apply").contains(args[1])))
                    throw new IllegalArgumentException("Usage: /eco import essentials [dry-run|apply]");
                boolean explicitMode = args.length == 2;
                plugin.migrations().essentials(sender, !explicitMode || args[1].equals("apply"), explicitMode);
            }
            case "status" -> {
                length(args, 0, 0, "/eco status");
                plugin.say(sender, "Vault economy: " + plugin.provider());
                plugin.background(sender, () -> "SQLite health: " + ledger().health() + ". Balance discrepancies: "
                        + ledger().supply().discrepancies() + ".");
            }
        }
    }

    static final class Wallet implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private void wallet(Player player) {
        var holder = new Wallet();
        holder.inventory = plugin.getServer().createInventory(holder, 27, plugin.message("wallet-title", "<dark_green>Wallet"));
        long balance = ledger().balance(player.getUniqueId());
        holder.inventory.setItem(4, Merchants.button(new ItemStack(Material.SUNFLOWER), text("Balance"), List.of(money().component(balance),
                text(balance / 10_000 + " " + money().gold().abbreviation() + " • " + balance / 100 % 100 + " "
                        + money().silver().abbreviation() + " • " + balance % 100 + " " + money().copper().abbreviation()))));
        if (plugin.commands().available(player, "transactionhistory", null))
            holder.inventory.setItem(11, Merchants.button(new ItemStack(Material.BOOK), text("Transaction history"), List.of()));
        if (plugin.commands().available(player, "economystats", null))
            holder.inventory.setItem(13, Merchants.button(new ItemStack(Material.PAPER), text("Economy statistics"), List.of()));
        if (plugin.commands().available(player, "baltop", null))
            holder.inventory.setItem(15, Merchants.button(new ItemStack(Material.GOLD_INGOT), text("Top Balances"), List.of()));
        player.openInventory(holder.inventory);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    void walletClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Wallet)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClick() != ClickType.LEFT) return;
        String command = switch (event.getRawSlot()) {
            case 11 -> "transactionhistory";
            case 13 -> "economystats";
            case 15 -> "baltop";
            default -> null;
        };
        if (command != null && plugin.commands().available(player, command, null))
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.getOpenInventory().getTopInventory().getHolder() instanceof Wallet) {
                    player.closeInventory();
                    plugin.commands().run(player, command, new String[0]);
                }
            });
    }
}
