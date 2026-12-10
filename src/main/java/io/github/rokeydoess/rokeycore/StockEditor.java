package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.CommandRouter.length;
import static net.kyori.adventure.text.Component.text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
            "delete-list", "add", "duplicate", "delete", "item", "quantity", "price", "stock", "enabled", "preview");
    private final RokeyCore plugin;
    private final Map<UUID, Deletion> confirmations = new LinkedHashMap<>();
    private record Deletion(String list, String snapshot, String token, long expires) {}

    static final class EditorView implements InventoryHolder {
        final Map<Integer, String> selections = new LinkedHashMap<>();
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    StockEditor(RokeyCore plugin) { this.plugin = plugin; }

    private Path directory() { return plugin.root().resolve("stock-lists"); }

    private Path file(String id) { return directory().resolve(MerchantStock.identifier(id) + ".yml"); }

    List<String> suggest(org.bukkit.command.CommandSender sender, String[] args, int index) {
        if (index == 1) return OPERATIONS.stream().filter(op -> plugin.commands().editorAvailable(sender, op)).toList();
        if (index == 2 && !args[1].equals("create-list")) return List.copyOf(plugin.settings().stock().lists().keySet());
        if (index == 3 && args[1].equals("enable-list") || index == 4 && args[1].equals("enabled")) return List.of("true", "false");
        return List.of();
    }

    void command(Player player, String[] args) throws Exception {
        String operation = args.length == 0 ? "browse" : args[0];
        if (!plugin.commands().editorAvailable(player, operation))
            throw new IllegalArgumentException("Stock editor action is unavailable.");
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
                    var catalog = validate(list, null, Map.of());
                    unchanged(path, snapshot);
                    Files.delete(path);
                    plugin.applyStock(catalog);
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
        var view = new EditorView();
        view.inventory = plugin.getServer().createInventory(view, 54, text(list == null ? "Merchant Stock Lists" : "Stock: " + list));
        List<String> entries;
        if (list == null) {
            entries = plugin.settings().stock().lists().keySet().stream().sorted().toList();
        } else {
            var yaml = Settings.yaml(file(list));
            var offers = yaml.getConfigurationSection("offers");
            entries = offers == null ? List.of() : offers.getKeys(false).stream().sorted().toList();
        }
        int offset = (page - 1) * 45;
        for (int i = offset; i < Math.min(offset + 45, entries.size()); i++) {
            String entry = entries.get(i);
            int slot = i - offset;
            view.inventory.setItem(slot, Merchants.button(new ItemStack(list == null ? Material.BOOK : Material.PAPER),
                    text(entry), List.of(text(list == null ? "Browse offers" : "Show edit controls"))));
            view.selections.put(slot, list == null ? "browse " + entry : "#" + list + " " + entry);
        }
        String pagePrefix = "browse " + (list == null ? "-" : list) + " ";
        if (list != null) {
            view.inventory.setItem(49, Merchants.button(new ItemStack(Material.BOOK), text("Stock lists"), List.of()));
            view.selections.put(49, "browse");
        }
        if (page > 1) {
            view.inventory.setItem(45, Merchants.button(new ItemStack(Material.ARROW), text("Previous page"), List.of()));
            view.selections.put(45, pagePrefix + (page - 1));
        }
        if (entries.size() > offset + 45) {
            view.inventory.setItem(53, Merchants.button(new ItemStack(Material.ARROW), text("Next page"), List.of()));
            view.selections.put(53, pagePrefix + (page + 1));
        }
        player.openInventory(view.inventory);
        if (list == null) suggestions(player, List.of("create-list ", "rename-list ", "enable-list ", "delete-list ", "preview"));
        else suggestions(player, List.of("add " + list + " ", "preview " + list));
    }

    private void suggestions(Player player, List<String> operations) {
        for (String operation : operations) {
            if (!plugin.commands().editorAvailable(player, operation.split(" ", 2)[0])) continue;
            player.sendMessage(text("[ " + operation.strip() + " ]", NamedTextColor.YELLOW)
                    .clickEvent(ClickEvent.suggestCommand("/rokeycore:merchant editor " + operation)));
        }
    }

    @EventHandler
    void quit(PlayerQuitEvent event) { confirmations.remove(event.getPlayer().getUniqueId()); }

    @EventHandler(priority = EventPriority.HIGHEST)
    void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof EditorView view)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || event.getClick() != ClickType.LEFT
                || !plugin.commands().available(player, "merchant", "editor")) return;
        String action = view.selections.get(event.getRawSlot());
        if (action == null) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.getOpenInventory().getTopInventory() != view.inventory) return;
            if (action.startsWith("#")) {
                player.closeInventory();
                String offer = action.substring(1);
                suggestions(player, List.of("quantity " + offer + " ", "price " + offer + " ", "stock " + offer + " ",
                        "enabled " + offer + " ", "item " + offer, "duplicate " + offer + " ", "delete " + offer));
            } else plugin.commands().run(player, "merchant", ("editor " + action).split(" "));
        });
    }
}
