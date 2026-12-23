package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.CommandRouter.length;
import static net.kyori.adventure.text.Component.text;

import io.github.rokeydoess.rokeycore.MerchantStock.TradeCount;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class StockEditor implements Listener {
    static final List<String> OPERATIONS = List.of("browse", "create-list", "rename-list", "enable-list",
            "delete-list", "quota", "combined", "defaults", "add", "duplicate", "delete", "item", "quantity", "price", "stock", "enabled", "preview");
    private final RokeyCore plugin;
    private final Map<UUID, Deletion> confirmations = new LinkedHashMap<>();
    private final Map<UUID, Object> dialogs = new LinkedHashMap<>();
    private record Deletion(String list, String snapshot, String token, long expires) {}

    @FunctionalInterface
    private interface Selection { void open(Player player) throws Exception; }

    @FunctionalInterface
    private interface Submission { void apply(Player player, DialogResponseView response) throws Exception; }

    static final class EditorView implements InventoryHolder {
        private final Map<Integer, Selection> selections = new LinkedHashMap<>();
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    StockEditor(RokeyCore plugin) { this.plugin = plugin; }

    private Path directory() { return plugin.root().resolve("stock-lists"); }

    private Path file(String id) { return directory().resolve(MerchantStock.identifier(id) + ".yml"); }

    List<String> suggest(org.bukkit.command.CommandSender sender, String[] args, int index) {
        if (index == 1) return OPERATIONS.stream().filter(op -> plugin.commands().editorAvailable(sender, op)).toList();
        if (index == 2 && !List.of("create-list", "defaults", "combined").contains(args[1])) return List.copyOf(plugin.settings().stock().lists().keySet());
        if (index == 3 && args[1].equals("enable-list") || index == 4 && args[1].equals("enabled")) return List.of("true", "false");
        return List.of();
    }

    void command(Player player, String[] args) throws Exception {
        String operation = args.length == 0 ? "browse" : args[0];
        requireOperation(player, operation);
        if (operation.equals("browse")) {
            length(args, 0, 3, "/merchant editor browse [list] [page]");
            int page = args.length == 3 ? integer(args[2], 1, 10_000) : 1;
            show(player, args.length >= 2 && !args[1].equals("-") ? args[1] : null, page);
            return;
        }
        if (operation.equals("preview")) {
            length(args, 1, 2, "/merchant editor preview [list]");
            plugin.merchants().preview(player, args.length == 2 ? args[1] : null);
            return;
        }
        if (operation.equals("defaults")) {
            length(args, 1, 1, "/merchant editor defaults");
            requireOperation(player, "browse");
            defaultsForm(player, browse(player, null, 1));
            return;
        }
        if (operation.equals("quota")) {
            length(args, 3, 3, "/merchant editor quota <list> <count|min-max>");
            saveCounts(player, Files.readString(settingsPath()), Map.of(args[1], TradeCount.parse(args[2])), null, false);
            return;
        }
        if (operation.equals("combined")) {
            length(args, 2, 2, "/merchant editor combined <count>");
            saveCounts(player, Files.readString(settingsPath()), Map.of(), integer(args[1], 1, 45), false);
            return;
        }
        length(args, 2, 12, "/merchant editor <operation> <list> [arguments]");
        if (!OPERATIONS.contains(operation)) throw new IllegalArgumentException("Unknown editor operation. Open /merchant editor.");
        String list = args[1];
        Path path = file(list);
        if (Files.isSymbolicLink(path)) throw new IllegalArgumentException("Stock editor requires an ordinary stock-list file.");
        boolean exists = Files.isRegularFile(path);
        String snapshot = exists ? Files.readString(path) : null;
        var yaml = new YamlConfiguration();
        if (snapshot != null) yaml.loadFromString(snapshot);
        if (operation.equals("create-list")) {
            length(args, 2, 2, "/merchant editor create-list <list>");
            if (exists) throw new IllegalArgumentException("Stock list already exists.");
            yaml.set("enabled", false);
            yaml.createSection("offers");
            save(list, path, snapshot, yaml);
        } else {
            if (!exists) throw new IllegalArgumentException("Unknown stock list " + list);
            switch (operation) {
                case "rename-list" -> {
                    length(args, 3, 3, "/merchant editor rename-list <old> <new>");
                    String newId = args[2];
                    Path destination = file(newId);
                    if (Files.exists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                        throw new IllegalArgumentException("Destination stock list already exists.");
                    var catalog = validate(list, null, Map.of(newId, MerchantStock.parse(destination, newId, yaml, plugin.settings().money())));
                    unchanged(path, snapshot);
                    // A same-directory move keeps the original document, including its comments.
                    Files.move(path, destination);
                    plugin.applyStock(catalog);
                }
                case "delete-list" -> {
                    length(args, 2, 3, "/merchant editor delete-list <list> [confirmation]");
                    if (args.length == 2) {
                        String token = UUID.randomUUID().toString().substring(0, 8);
                        confirmations.put(player.getUniqueId(), new Deletion(list, snapshot, token, System.currentTimeMillis() + 30_000));
                        player.sendMessage(text("[Confirm deletion of " + list + "]", NamedTextColor.RED)
                                .clickEvent(ClickEvent.runCommand("/rokeycore:merchant editor delete-list " + list + " " + token)));
                        return;
                    }
                    Deletion approved = confirmations.remove(player.getUniqueId());
                    if (approved == null || !approved.list.equals(list) || !approved.snapshot.equals(snapshot)
                            || !approved.token.equals(args[2]) || approved.expires < System.currentTimeMillis())
                        throw new IllegalArgumentException("Deletion confirmation expired or the list changed.");
                    deleteList(list, path, snapshot);
                }
                case "enable-list" -> {
                    length(args, 3, 3, "/merchant editor enable-list <list> <true|false>");
                    yaml.set("enabled", flag(args[2]));
                    save(list, path, snapshot, yaml);
                }
                default -> {
                    editOffer(player, operation, args, yaml);
                    save(list, path, snapshot, yaml);
                }
            }
        }
        plugin.say(player, "Stock list changes saved.");
    }

    private Path settingsPath() { return plugin.root().resolve("merchants.yml"); }

    private void saveCounts(Player player, String snapshot, Map<String, TradeCount> changes, Integer combined, boolean auto)
            throws Exception {
        requireOperation(player, combined == null ? "quota" : "combined");
        var path = settingsPath();
        unchanged(path, snapshot);
        var config = Settings.file(plugin.root(), "merchants");
        var yaml = config.yaml();
        yaml.set("selection", combined == null ? "quotas" : "combined");
        if (combined != null) yaml.set("offer-count", combined);
        else if (!plugin.settings().stock().quotasMode()) {
            // In combined mode a previously counted list could have been removed.
            for (String id : plugin.settings().stock().quotas().keySet())
                if (!plugin.settings().stock().lists().containsKey(id)) yaml.set("quotas." + id, null);
        }
        for (var entry : changes.entrySet()) {
            String id = MerchantStock.identifier(entry.getKey());
            if (!plugin.settings().stock().lists().containsKey(id))
                throw new IllegalArgumentException("Unknown stock list " + id);
            yaml.set("quotas." + id, entry.getValue().max() == 0 ? null : entry.getValue().setting());
        }
        if (auto) yaml.set("inventory.offer-slots", null);
        var settings = plugin.settings();
        var catalog = MerchantStock.configure(settings.stock().lists(), config);
        int total = catalog.tradeCount().max();
        if (total > 45) throw new IllegalArgumentException("A merchant can show at most 45 trades. Selected " + total + ".");
        if (!yaml.contains("inventory.offer-slots") && total > catalog.slots().size()) {
            yaml.set("inventory.size", 9 * (1 + (total + 8) / 9));
            catalog = MerchantStock.configure(settings.stock().lists(), config);
        }
        catalog.validate(true, settings.economy());
        unchanged(path, snapshot);
        Settings.save(path, yaml.saveToString());
        plugin.applyStock(catalog);
        plugin.say(player, "Saved " + catalog.tradeCount() + " trades per merchant. Use /merchant refresh to reroll an existing trader.");
    }

    private void countForm(Player player, EditorView view, String list, int page, List<String> ids, boolean combined)
            throws Exception {
        var catalog = plugin.settings().stock();
        String snapshot = Files.readString(settingsPath());
        var inputs = new ArrayList<DialogInput>();
        if (combined) {
            inputs.add(input("count", "Total trades", Integer.toString(catalog.tradeCount().max()), 2));
        } else {
            for (String id : ids) {
                var stock = catalog.lists().get(id);
                String label = id + (stock.enabled() ? " (" + stock.entries().size() + " available)" : " (disabled)");
                inputs.add(input("list_" + id, label, catalog.quotas().getOrDefault(id, TradeCount.NONE).toString(), 5));
            }
        }
        if (Settings.file(plugin.root(), "merchants").yaml().contains("inventory.offer-slots"))
            inputs.add(DialogInput.bool("auto", text("Replace custom slots with automatic layout"), false, "true", "false"));
        String detail = combined ? "Draw from all enabled lists. Saved list counts are kept for later."
                : "Enter a fixed count (10) or a range (0-2) for each list. Zero excludes a list. Saving switches to per-list selection.";
        form(player, view, combined ? "Combined pool" : "Trades per merchant",
                detail + " Current layout: " + catalog.slots().size() + " slots. Maximum: 45.",
                inputs, (editor, response) -> {
                    var changes = new LinkedHashMap<String, TradeCount>();
                    if (!combined) for (String id : ids)
                        changes.put(id, TradeCount.parse(value(response, "list_" + id)));
                    saveCounts(editor, snapshot, changes, combined ? integer(value(response, "count"), 1, 45) : null,
                            Boolean.TRUE.equals(response.getBoolean("auto")));
                    show(editor, list, page);
                });
    }

    private void defaultsForm(Player player, EditorView view) {
        var missing = MerchantDefaults.missing(directory());
        if (missing.isEmpty()) throw new IllegalArgumentException("All default lists are already installed.");
        form(player, view, "Add missing lists?", "Add " + String.join(", ", missing)
                + ". Existing files stay unchanged. Combined selection includes new lists immediately."
                + " For per-list selection, set their trade counts after installation.", List.of(), (editor, response) -> {
            requireOperation(editor, "defaults");
            MerchantDefaults.install(directory(), missing);
            var settings = plugin.settings();
            plugin.applyStock(MerchantStock.load(directory(), Settings.file(plugin.root(), "merchants"),
                    settings.money(), true, settings.economy()));
            show(editor, null, 1);
        });
    }

    private void requireOperation(Player player, String operation) {
        if (!plugin.commands().editorAvailable(player, operation))
            throw new IllegalArgumentException("Stock editor action is unavailable.");
    }

    private void deleteList(String list, Path path, String snapshot) throws Exception {
        var catalog = validate(list, null, Map.of());
        unchanged(path, snapshot);
        Files.delete(path);
        plugin.applyStock(catalog);
    }

    private void editOffer(Player player, String operation, String[] args, YamlConfiguration yaml) {
        length(args, 3, 12, "/merchant editor " + operation + " <list> <offer> [value]");
        String offer = MerchantStock.identifier(args[2]);
        String node = "offers." + offer;
        var current = yaml.getConfigurationSection(node);
        if (!operation.equals("add") && current == null) throw new IllegalArgumentException("Unknown offer " + offer);
        switch (operation) {
            case "add" -> {
                length(args, 3, 3, "/merchant editor add <list> <offer>");
                if (current != null) throw new IllegalArgumentException("Offer already exists.");
                yaml.set(node + ".item", held(player));
                yaml.set(node + ".enabled", false);
                yaml.set(node + ".quantity", 1);
                yaml.set(node + ".stock", 1);
            }
            case "duplicate" -> {
                length(args, 4, 4, "/merchant editor duplicate <list> <offer> <copy>");
                String target = "offers." + MerchantStock.identifier(args[3]);
                if (yaml.contains(target)) throw new IllegalArgumentException("Destination offer already exists.");
                for (var field : current.getValues(true).entrySet())
                    if (!(field.getValue() instanceof org.bukkit.configuration.ConfigurationSection))
                        yaml.set(target + "." + field.getKey(), field.getValue());
                yaml.set(target + ".enabled", false);
            }
            case "delete" -> {
                length(args, 3, 3, "/merchant editor delete <list> <offer>");
                yaml.set(node, null);
            }
            case "item" -> {
                length(args, 3, 3, "/merchant editor item <list> <offer>");
                yaml.set(node + ".material", null);
                yaml.set(node + ".item", held(player));
            }
            case "quantity", "stock" -> {
                length(args, 4, 5, "/merchant editor " + operation + " <list> <offer> <value> [new total stock]");
                if (operation.equals("stock") && args.length != 4) throw new IllegalArgumentException("Enter one stock value.");
                yaml.set(node + "." + operation, integer(args[3], 1, 1_000_000));
                if (args.length == 5) yaml.set(node + ".stock", integer(args[4], 1, 1_000_000));
            }
            case "enabled" -> {
                length(args, 4, 4, "/merchant editor enabled <list> <offer> <true|false>");
                yaml.set(node + ".enabled", flag(args[3]));
            }
            case "price" -> {
                length(args, 4, 12, "/merchant editor price <list> <offer> <amount>");
                String input = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                long copper = plugin.settings().money().parse(input);
                yaml.set(node + ".price", java.math.BigDecimal.valueOf(copper, 2).stripTrailingZeros().toPlainString());
            }
            default -> throw new IllegalArgumentException("Unknown offer operation.");
        }
    }

    private static int integer(String value, int min, int max) {
        try {
            int result = Integer.parseInt(value);
            if (result >= min && result <= max) return result;
        } catch (NumberFormatException ignored) {
            throw new IllegalArgumentException("Enter a whole number between " + min + " and " + max + ".");
        }
        throw new IllegalArgumentException("Enter a whole number between " + min + " and " + max + ".");
    }

    private static boolean flag(String value) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Use true or false.");
        };
    }

    private static String held(Player player) {
        ItemStack item = player.getInventory().getItemInMainHand().clone();
        if (item.isEmpty()) throw new IllegalArgumentException("Hold the item you want to copy.");
        item.setAmount(1);
        return Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    private void save(String list, Path path, String snapshot, YamlConfiguration yaml) throws Exception {
        var definition = MerchantStock.parse(path, list, yaml, plugin.settings().money());
        var catalog = validate(list, definition, Map.of());
        unchanged(path, snapshot);
        Settings.save(path, yaml.saveToString());
        plugin.applyStock(catalog);
    }

    private MerchantStock.Catalog validate(String list, MerchantStock.StockList replacement,
                                          Map<String, MerchantStock.StockList> additional) throws Exception {
        var settings = plugin.settings();
        var current = MerchantStock.load(directory(), Settings.file(plugin.root(), "merchants"),
                settings.money(), false, settings.economy());
        var lists = new LinkedHashMap<>(current.lists());
        if (replacement == null) lists.remove(list);
        else lists.put(list, replacement);
        lists.putAll(additional);
        var catalog = current.withLists(Map.copyOf(lists));
        catalog.validate(settings.merchants(), settings.economy());
        return catalog;
    }

    private static void unchanged(Path path, String snapshot) throws IOException {
        String current = Files.isRegularFile(path) && !Files.isSymbolicLink(path) ? Files.readString(path) : null;
        if (Files.isSymbolicLink(path) || !java.util.Objects.equals(current, snapshot))
            throw new IllegalArgumentException("Stock file changed. Reopen the editor and try again.");
    }

    private void show(Player player, String list, int page) throws Exception {
        open(player, browse(player, list, page));
    }

    private EditorView browse(Player player, String list, int page) throws Exception {
        var catalog = plugin.settings().stock();
        var lists = catalog.lists();
        var selected = list == null ? null : lists.get(list);
        if (list != null && selected == null) throw new IllegalArgumentException("Unknown stock list " + list);
        List<String> entries;
        Settings.FileConfig file = null;
        if (list == null) {
            entries = lists.keySet().stream().sorted().toList();
        } else {
            file = new Settings.FileConfig(file(list), Settings.yaml(file(list)));
            var offers = file.yaml().getConfigurationSection("offers");
            entries = offers == null ? List.of() : offers.getKeys(false).stream().sorted().toList();
        }
        int pages = Math.max(1, (entries.size() + 44) / 45);
        int currentPage = Math.min(page, pages);
        int offset = (currentPage - 1) * 45;
        var visible = entries.subList(offset, Math.min(offset + 45, entries.size()));
        String title = list == null ? "Merchant Stock Lists" : "Stock: " + list;
        var view = view(54, title + (pages > 1 ? " (" + currentPage + "/" + pages + ")" : ""));
        for (int i = 0; i < visible.size(); i++) {
            String entry = visible.get(i);
            if (list == null) {
                var stock = lists.get(entry);
                Material icon = switch (entry) {
                    case "junk" -> Material.STRING;
                    case "building_blocks" -> Material.BRICKS;
                    case "tools" -> Material.IRON_PICKAXE;
                    case "armor" -> Material.IRON_CHESTPLATE;
                    case "food" -> Material.BREAD;
                    default -> Material.BOOK;
                };
                var count = catalog.quotas().getOrDefault(entry, TradeCount.NONE);
                String selection = catalog.quotasMode() ? count + " trades per merchant" : "Combined pool";
                view.inventory.setItem(i, Merchants.button(new ItemStack(icon), text(entry, NamedTextColor.GOLD), List.of(
                        text(stock.enabled() ? "Enabled" : "Disabled", stock.enabled() ? NamedTextColor.GREEN : NamedTextColor.RED),
                        text(stock.entries().size() + " active offers", NamedTextColor.GRAY),
                        text(selection, NamedTextColor.WHITE), text("Click to browse", NamedTextColor.GRAY))));
                view.selections.put(i, p -> show(p, entry, 1));
            } else {
                view.inventory.setItem(i, offerIcon(file, entry, true));
                view.selections.put(i, p -> showOffer(p, list, entry, currentPage));
            }
        }
        if (currentPage > 1) add(view, 45, Material.ARROW, "Previous page", null, p -> show(p, list, currentPage - 1));
        if (currentPage < pages) add(view, 53, Material.ARROW, "Next page", null, p -> show(p, list, currentPage + 1));
        action(player, view, 51, Material.SPYGLASS, "Preview", "Roll a sample without changing a trader.",
                "preview", p -> plugin.merchants().preview(p, list, () -> {
                    try { show(p, list, currentPage); }
                    catch (Exception e) { plugin.report(p, e); }
                }));
        if (list != null) {
            add(view, 49, Material.BOOK, "Stock lists", null, p -> show(p, null, 1));
            listActions(player, view, list, currentPage, selected.enabled());
            var count = catalog.quotas().getOrDefault(list, TradeCount.NONE);
            action(player, view, 52, Material.COMPARATOR, "Trades per merchant: " + count,
                    "Choose from " + selected.entries().size() + " active offers.", "quota",
                    p -> countForm(p, view, list, currentPage, List.of(list), false));
        } else {
            String mode = catalog.quotasMode() ? "Per list" : "Combined";
            String detail = mode + " • " + catalog.tradeCount() + " of " + catalog.slots().size() + " slots";
            action(player, view, 49, Material.COMPARATOR, "Trades per list", detail, "quota",
                    p -> countForm(p, view, null, currentPage, visible, false));
            action(player, view, 50, Material.HOPPER, "Combined pool", detail, "combined",
                    p -> countForm(p, view, null, currentPage, visible, true));
            if (!MerchantDefaults.missing(directory()).isEmpty())
                action(player, view, 46, Material.CHEST, "Add missing defaults", "Keep all existing stock files.", "defaults",
                        p -> defaultsForm(p, view));
            action(player, view, 47, Material.WRITABLE_BOOK, "Create stock list", null, "create-list", p ->
                    form(p, view, "Create stock list", null, List.of(input("name", "List ID", "", 48)), (editor, response) -> {
                        String name = value(response, "name");
                        command(editor, new String[]{"create-list", name});
                        show(editor, name, 1);
                    }));
        }
        return view;
    }

    private ItemStack offerIcon(Settings.FileConfig file, String offer, boolean browse) {
        String node = "offers." + offer + ".";
        var item = MerchantStock.item(file, node);
        var row = file.yaml().getConfigurationSection("offers." + offer);
        int quantity = row.getInt("quantity", 1);
        item.setAmount(quantity);
        boolean enabled = row.getBoolean("enabled", true);
        var money = plugin.settings().money();
        var price = row.contains("price") ? money.component(file.money(node + "price", "0", money)) : text("Unset");
        return Merchants.button(item, text(offer, NamedTextColor.GOLD), List.of(
                text(enabled ? "Enabled" : "Disabled", enabled ? NamedTextColor.GREEN : NamedTextColor.RED),
                text("Price: ", NamedTextColor.GRAY).append(price),
                text("Bundle: " + quantity + " • Stock: " + row.getInt("stock", quantity), NamedTextColor.GRAY),
                text(browse ? "Click to edit" : "Use the controls below", NamedTextColor.GRAY)));
    }

    private void listActions(Player player, EditorView view, String list, int page, boolean enabled) {
        action(player, view, 46, Material.ITEM_FRAME, "Add held item", "Hold the item before opening the editor.", "add", p ->
                form(p, view, "Add offer", null, List.of(input("name", "Offer ID", "", 48)), (editor, response) -> {
                    String name = value(response, "name");
                    command(editor, new String[]{"add", list, name});
                    showOffer(editor, list, name, page);
                }));
        action(player, view, 47, Material.NAME_TAG, "Rename list", null, "rename-list", p ->
                form(p, view, "Rename " + list, null, List.of(input("name", "New list ID", list, 48)), (editor, response) -> {
                    String name = value(response, "name");
                    command(editor, new String[]{"rename-list", list, name});
                    show(editor, name, page);
                }));
        action(player, view, 48, Material.LEVER, enabled ? "Disable list" : "Enable list", null, "enable-list", p -> {
            command(p, new String[]{"enable-list", list, Boolean.toString(!enabled)});
            show(p, list, page);
        });
        action(player, view, 50, Material.BARRIER, "Delete list", null, "delete-list", p -> {
            Path path = file(list);
            String snapshot = Files.readString(path);
            form(p, view, "Delete " + list + "?", "This deletes the list and all its offers.", List.of(), (editor, response) -> {
                requireOperation(editor, "delete-list");
                deleteList(list, path, snapshot);
                plugin.say(editor, "Stock list deleted.");
                show(editor, null, 1);
            });
        });
    }

    private void showOffer(Player player, String list, String offer, int page) throws Exception {
        requireOperation(player, "browse");
        var yaml = Settings.yaml(file(list));
        var row = yaml.getConfigurationSection("offers." + offer);
        if (row == null) throw new IllegalArgumentException("Unknown offer " + offer);
        String price = row.getString("price", "");
        String quantity = row.getString("quantity", "1");
        String stock = row.getString("stock", quantity);
        boolean enabled = row.getBoolean("enabled", true);
        var view = view(27, "Offer: " + offer);
        view.inventory.setItem(4, offerIcon(new Settings.FileConfig(file(list), yaml), offer, false));
        action(player, view, 10, Material.GOLD_INGOT, "Edit price", null, "price", p ->
                form(p, view, "Edit price", "Enter a silver amount or denominations such as 2s 50c.",
                        List.of(input("price", "Price", price, 96)), (editor, response) -> {
                            command(editor, new String[]{"price", list, offer, value(response, "price")});
                            showOffer(editor, list, offer, page);
                        }));
        action(player, view, 11, Material.CHEST, "Edit quantity", null, "quantity", p ->
                form(p, view, "Edit bundle quantity", "Total stock must be a multiple of the bundle quantity.",
                        List.of(input("quantity", "Bundle quantity", quantity, 7), input("stock", "Total stock", stock, 7)),
                        (editor, response) -> {
                            command(editor, new String[]{"quantity", list, offer, value(response, "quantity"), value(response, "stock")});
                            showOffer(editor, list, offer, page);
                        }));
        action(player, view, 12, Material.BARREL, "Edit stock", null, "stock", p ->
                form(p, view, "Edit stock", null, List.of(input("stock", "Total stock", stock, 7)), (editor, response) -> {
                    command(editor, new String[]{"stock", list, offer, value(response, "stock")});
                    showOffer(editor, list, offer, page);
                }));
        action(player, view, 13, Material.LEVER, enabled ? "Disable offer" : "Enable offer", null, "enabled", p -> {
            command(p, new String[]{"enabled", list, offer, Boolean.toString(!enabled)});
            showOffer(p, list, offer, page);
        });
        action(player, view, 14, Material.ITEM_FRAME, "Use held item", "Hold the replacement item before opening the editor.", "item", p -> {
            command(p, new String[]{"item", list, offer});
            showOffer(p, list, offer, page);
        });
        action(player, view, 15, Material.BOOK, "Duplicate offer", null, "duplicate", p ->
                form(p, view, "Duplicate " + offer, null, List.of(input("name", "New offer ID", "", 48)), (editor, response) -> {
                    String name = value(response, "name");
                    command(editor, new String[]{"duplicate", list, offer, name});
                    showOffer(editor, list, name, page);
                }));
        action(player, view, 16, Material.BARRIER, "Delete offer", null, "delete", p -> {
            Path path = file(list);
            String snapshot = Files.readString(path);
            form(p, view, "Delete " + offer + "?", "This removes the offer from " + list + ".", List.of(), (editor, response) -> {
                unchanged(path, snapshot);
                command(editor, new String[]{"delete", list, offer});
                show(editor, list, page);
            });
        });
        add(view, 22, Material.ARROW, "Back to offers", null, p -> show(p, list, page));
        open(player, view);
    }

    private EditorView view(int size, String title) {
        var view = new EditorView();
        view.inventory = plugin.getServer().createInventory(view, size, text(title));
        return view;
    }

    private void open(Player player, EditorView view) {
        requireOperation(player, "browse");
        dialogs.remove(player.getUniqueId());
        player.openInventory(view.inventory);
    }

    private void action(Player player, EditorView view, int slot, Material item, String label, String detail,
                        String operation, Selection selection) {
        if (plugin.commands().editorAvailable(player, operation)) add(view, slot, item, label, detail, p -> {
            requireOperation(p, operation);
            selection.open(p);
        });
    }

    private static void add(EditorView view, int slot, Material item, String label, String detail, Selection selection) {
        view.inventory.setItem(slot, Merchants.button(new ItemStack(item), text(label), detail == null ? List.of() : List.of(text(detail))));
        view.selections.put(slot, selection);
    }

    private static DialogInput input(String key, String label, String initial, int maxLength) {
        return DialogInput.text(key, text(label)).initial(initial).maxLength(maxLength).build();
    }

    private static String value(DialogResponseView response, String key) {
        String value = response.getText(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Fill in all fields.");
        return value.strip();
    }

    private void form(Player player, EditorView view, String title, String detail, List<DialogInput> inputs, Submission submit) {
        form(player, view, title, detail, inputs, submit, null);
    }

    private void form(Player player, EditorView view, String title, String detail, List<DialogInput> inputs,
                      Submission submit, String error) {
        var body = new ArrayList<DialogBody>();
        if (detail != null) body.add(DialogBody.plainMessage(text(detail)));
        if (error != null) body.add(DialogBody.plainMessage(text(error, NamedTextColor.RED)));
        Object token = new Object();
        UUID owner = player.getUniqueId();
        var confirm = dialogButton(owner, token, inputs.isEmpty() ? "Confirm" : "Save", (editor, response) -> {
            try { submit.apply(editor, response); }
            catch (IllegalArgumentException e) { form(editor, view, title, detail, inputs, submit, e.getMessage()); }
        });
        var cancel = dialogButton(owner, token, "Cancel", (editor, response) -> open(editor, view));
        player.closeInventory();
        dialogs.put(owner, token);
        player.showDialog(Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(text(title)).canCloseWithEscape(false).pause(false).body(body).inputs(inputs).build())
                .type(DialogType.confirmation(confirm, cancel))));
    }

    void closeDialogs() {
        for (UUID id : dialogs.keySet()) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) player.closeDialog();
        }
        dialogs.clear();
    }

    private ActionButton dialogButton(UUID owner, Object token, String label, Submission action) {
        var options = ClickCallback.Options.builder().lifetime(Duration.ofMinutes(2)).build();
        return ActionButton.builder(text(label)).action(DialogAction.customClick((response, audience) -> {
            if (!(audience instanceof Player player) || !player.getUniqueId().equals(owner)) return;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!player.isOnline() || !dialogs.remove(owner, token)) return;
                try {
                    requireOperation(player, "browse");
                    action.apply(player, response);
                } catch (Exception e) { plugin.report(player, e); }
            });
        }, options)).build();
    }

    @EventHandler
    void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        confirmations.remove(id);
        dialogs.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof EditorView view)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClick() != ClickType.LEFT
                || !plugin.commands().editorAvailable(player, "browse")) return;
        var action = view.selections.get(event.getRawSlot());
        if (action == null) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead() || player.getOpenInventory().getTopInventory() != view.inventory
                    || !plugin.commands().editorAvailable(player, "browse")) return;
            try { action.open(player); }
            catch (Exception e) {
                player.closeInventory();
                plugin.report(player, e);
            }
        });
    }
}
