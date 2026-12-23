package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.Ledger.sql;
import static io.github.rokeydoess.rokeycore.Ledger.update;
import static net.kyori.adventure.text.Component.text;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class Merchants implements Listener {
    record Generated(UUID merchant, UUID generation, long updated, List<MerchantStock.Offer> offers) {}
    private final RokeyCore plugin;
    private final org.bukkit.NamespacedKey tracked;

    Merchants(RokeyCore plugin) {
        this.plugin = plugin;
        tracked = new org.bukkit.NamespacedKey(plugin, "generated-merchant");
    }

    static final class View implements InventoryHolder {
        final Generated generation;
        final UUID player;
        final boolean preview;
        Runnable back;
        private Inventory inventory;

        View(Generated generation, UUID player, boolean preview) {
            this.generation = generation;
            this.player = player;
            this.preview = preview;
        }

        @Override public Inventory getInventory() { return inventory; }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    void interact(PlayerInteractEntityEvent event) {
        if (!plugin.settings().merchants() || !(event.getRightClicked() instanceof WanderingTrader trader)) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        if (!player.hasPermission("rokeycore.merchant.purchase")) {
            plugin.error(player, "You do not have permission to use wandering merchants.");
            return;
        }
        try {
            var generated = load(trader.getUniqueId());
            int minutes = plugin.settings().stock().refreshMinutes();
            if (generated == null || (minutes > 0 && generated.updated + minutes * 60_000L <= System.currentTimeMillis()
                    && !hasPending(generated.merchant))) generated = refresh(trader);
            trader.getPersistentDataContainer().set(tracked, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
            open(player, generated, false, null);
        } catch (RuntimeException e) { plugin.report(player, e); }
    }

    private boolean hasPending(UUID merchant) {
        return plugin.ledger().read(c -> pending(c, merchant));
    }

    private static boolean pending(Connection c, UUID merchant) throws SQLException {
        return Ledger.scalar(c, "SELECT COUNT(*) FROM pending WHERE type='MERCHANT' AND details LIKE ?",
                merchant + "|%") != 0;
    }

    private static Generated generated(Connection c, UUID merchant) throws SQLException {
        UUID generation;
        long updated;
        try (var statement = sql(c, "SELECT generation,updated FROM merchants WHERE uuid=?", merchant);
             var rows = statement.executeQuery()) {
            if (!rows.next()) return null;
            generation = UUID.fromString(rows.getString(1));
            updated = rows.getLong(2);
        }
        var offers = new ArrayList<MerchantStock.Offer>();
        try (var statement = sql(c, """
                SELECT slot,offer,name,item,bundle,base,price,initial,stock FROM offers WHERE merchant=? ORDER BY slot
                """, merchant); var rows = statement.executeQuery()) {
            while (rows.next()) {
                var item = ItemStack.deserializeBytes(rows.getBytes(4));
                offers.add(new MerchantStock.Offer(rows.getInt(1), rows.getString(2), rows.getString(3), item,
                        rows.getInt(5), rows.getLong(6), rows.getLong(7), rows.getInt(8), rows.getInt(9)));
            }
        }
        return new Generated(merchant, generation, updated, List.copyOf(offers));
    }

    Generated load(UUID merchant) { return plugin.ledger().read(c -> generated(c, merchant)); }

    Generated refresh(WanderingTrader trader) {
        UUID merchant = trader.getUniqueId();
        var next = new Generated(merchant, UUID.randomUUID(), System.currentTimeMillis(),
                plugin.settings().stock().draw(null, ThreadLocalRandom.current()));
        Location at = trader.getLocation();
        plugin.ledger().write(c -> {
            if (pending(c, merchant)) throw new IllegalArgumentException("Resolve the merchant's interrupted purchase first.");
            update(c, "DELETE FROM merchants WHERE uuid=?", merchant);
            update(c, "INSERT INTO merchants(uuid,generation,updated,world,chunk_x,chunk_z) VALUES(?,?,?,?,?,?)",
                    next.merchant, next.generation, next.updated, at.getWorld().getUID(),
                    at.getBlockX() >> 4, at.getBlockZ() >> 4);
            for (var offer : next.offers) update(c, """
                    INSERT INTO offers(merchant,slot,offer,name,item,bundle,base,price,initial,stock)
                    VALUES(?,?,?,?,?,?,?,?,?,?)
                    """, merchant, offer.slot(), offer.id(), offer.name(), offer.item().serializeAsBytes(),
                    offer.bundle(), offer.base(), offer.price(), offer.initial(), offer.remaining());
            return null;
        });
        trader.getPersistentDataContainer().set(tracked, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        close(merchant);
        return next;
    }

    void restock(WanderingTrader trader) {
        UUID id = trader.getUniqueId();
        if (load(id) == null) {
            refresh(trader);
            return;
        }
        plugin.ledger().write(c -> {
            if (pending(c, id)) throw new IllegalArgumentException("Resolve the merchant's interrupted purchase first.");
            return update(c, "UPDATE offers SET stock=initial WHERE merchant=?", id);
        });
        redraw(id);
    }

    private void open(Player player, Generated merchant, boolean preview, Runnable back) {
        var settings = plugin.settings().stock();
        int size = Math.max(settings.size(), merchant.offers.stream().mapToInt(o -> (o.slot() / 9 + 1) * 9).max().orElse(9));
        var view = new View(merchant, player.getUniqueId(), preview);
        view.back = back;
        view.inventory = plugin.getServer().createInventory(view, size,
                preview ? plugin.message("merchant-preview-title", "<dark_aqua>Merchant Preview") : settings.title());
        render(view, merchant, player);
        player.openInventory(view.inventory);
    }

    void preview(Player player, String list) {
        preview(player, list, null);
    }

    void preview(Player player, String list, Runnable back) {
        open(player, new Generated(null, UUID.randomUUID(), System.currentTimeMillis(),
                plugin.settings().stock().draw(list, ThreadLocalRandom.current())), true, back);
    }

    private void render(View view, Generated merchant, Player player) {
        var style = plugin.settings().stock();
        Money money = plugin.settings().money();
        for (int slot = 0; slot < 9; slot++) view.inventory.setItem(slot, button(new ItemStack(style.decoration()), text(" "), List.of()));
        if (view.back != null)
            view.inventory.setItem(0, button(new ItemStack(Material.ARROW), text("Back to editor"), List.of()));
        view.inventory.setItem(4, button(new ItemStack(style.header()),
                plugin.message("merchant-header", "<gold>Your balance"), List.of(
                        money.component(plugin.ledger().balance(player.getUniqueId())),
                        view.preview ? text("Preview only", NamedTextColor.GRAY) : plugin.message("merchant-instructions", "<gray>Click an offer to purchase it."))));
        if (merchant.offers.isEmpty())
            view.inventory.setItem(13, button(new ItemStack(Material.BARRIER),
                    text("No offers this time", NamedTextColor.GRAY), List.of()));
        for (var offer : merchant.offers) {
            var item = offer.item().clone();
            var lore = new ArrayList<Component>();
            if (item.lore() != null) lore.addAll(item.lore());
            lore.add(text("Bundle: " + offer.bundle() + " items", NamedTextColor.GRAY));
            lore.add(text("Price: ", NamedTextColor.GRAY).append(money.component(offer.price())));
            lore.add(text("Stock: " + offer.remaining(), NamedTextColor.GRAY));
            int bundles = offer.bundles(true);
            if (bundles == 0) lore.add(plugin.message("merchant-sold-out", "<red>Sold out"));
            else if (!view.preview) {
                lore.add(text("Left click: " + offer.bundle(), NamedTextColor.GRAY));
                lore.add(text("Shift-left click: " + (bundles * offer.bundle()) + " for ", NamedTextColor.GRAY)
                        .append(money.component(offer.price() * bundles)));
            }
            item.setAmount(offer.bundle());
            Component name = item.getItemMeta().hasDisplayName() ? item.getItemMeta().displayName() : item.effectiveName();
            view.inventory.setItem(offer.slot(), button(item, name, lore));
        }
    }

    static ItemStack button(ItemStack item, Component name, List<Component> lore) {
        item.editMeta(meta -> {
            meta.displayName(name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            meta.lore(lore.stream().map(line -> line.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
        });
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true);
        if (view.preview && view.back != null && event.getRawSlot() == 0 && event.getClick() == ClickType.LEFT
                && event.getWhoClicked() instanceof Player editor && view.player.equals(editor.getUniqueId())) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (editor.isOnline() && !editor.isDead() && editor.getOpenInventory().getTopInventory() == view.inventory
                        && plugin.commands().editorAvailable(editor, "browse")) view.back.run();
            });
        }
        if (view.preview || !(event.getWhoClicked() instanceof Player player)
                || !view.player.equals(player.getUniqueId())
                || (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.SHIFT_LEFT)
                || event.getRawSlot() < 9 || event.getRawSlot() >= view.inventory.getSize()) return;
        int slot = event.getRawSlot();
        boolean bulk = event.getClick() == ClickType.SHIFT_LEFT;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.isDead() || player.getOpenInventory().getTopInventory() != view.inventory) return;
            try { purchase(player, view, slot, bulk); }
            catch (RuntimeException e) { plugin.report(player, e); }
        });
    }

    private void purchase(Player player, View view, int slot, boolean bulk) {
        if (!plugin.settings().merchants() || !player.hasPermission("rokeycore.merchant.purchase"))
            throw new IllegalArgumentException("Merchant purchases are unavailable.");
        if (!(plugin.getServer().getEntity(view.generation.merchant) instanceof WanderingTrader trader)
                || !trader.isValid() || player.getWorld() != trader.getWorld()
                || player.getLocation().distanceSquared(trader.getLocation()) > 36 || !player.hasLineOfSight(trader)) {
            player.closeInventory();
            throw new IllegalArgumentException("This merchant is no longer within reach.");
        }
        Generated current = load(trader.getUniqueId());
        if (current == null || !current.generation.equals(view.generation.generation)) {
            player.closeInventory();
            throw new IllegalArgumentException("This merchant inventory is no longer current.");
        }
        var offer = current.offers.stream().filter(o -> o.slot() == slot).findFirst().orElse(null);
        if (offer == null) return;
        int bundles = offer.bundles(bulk);
        if (bundles == 0) throw new IllegalArgumentException("This offer is sold out.");
        int quantity = bundles * offer.bundle();
        long price = offer.price() * bundles;
        if (price > Money.LIMIT) throw new IllegalArgumentException("Bulk price exceeds the transaction limit.");
        var contents = delivery(player.getInventory().getStorageContents(), offer.item(), quantity);
        UUID id = UUID.randomUUID();
        var account = RokeyCore.account(player);
        plugin.ledger().write(c -> {
            if (Ledger.scalar(c, "SELECT COUNT(*) FROM pending WHERE account=? AND type='MERCHANT'", account.id()) > 0)
                throw new IllegalArgumentException("An interrupted purchase for this account requires administrator review.");
            if (update(c, """
                    UPDATE offers SET stock=stock-? WHERE merchant=? AND slot=? AND stock>=?
                    AND EXISTS(SELECT 1 FROM merchants WHERE uuid=? AND generation=?)
                    """, quantity, current.merchant, slot, quantity, current.merchant, current.generation) != 1)
                throw new IllegalArgumentException("This offer changed before purchase.");
            plugin.ledger().reserve(c, id, account, price, EconomyApi.Category.MERCHANT,
                    current.merchant + "|" + current.generation + "|" + slot + "|" + quantity + "|"
                            + offer.id() + "|" + offer.item().getType().getKey() + "|" + offer.name());
            return null;
        });
        try {
            // Inventory data and SQLite commit separately. Leave a durable review record on ambiguous failure.
            player.getInventory().setStorageContents(contents);
            player.saveData();
            finish(id, true, account.id());
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Merchant operation " + id + " requires review", e);
            redraw(current.merchant);
            throw new IllegalArgumentException("Purchase requires administrator review. Transaction " + id);
        }
        plugin.notice(player, text("Purchased " + quantity + " × " + offer.name() + " for ")
                .append(plugin.settings().money().component(price)).append(text(".")));
        redraw(current.merchant);
    }

    private static ItemStack[] delivery(ItemStack[] contents, ItemStack item, int amount) {
        ItemStack[] result = contents.clone();
        int remaining = amount;
        for (int i = 0; i < result.length && remaining > 0; i++) {
            ItemStack existing = result[i];
            if (existing == null || !existing.isSimilar(item)) continue;
            int add = Math.min(remaining, Math.max(0, existing.getMaxStackSize() - existing.getAmount()));
            if (add > 0) {
                result[i] = existing.clone();
                result[i].setAmount(existing.getAmount() + add);
                remaining -= add;
            }
        }
        for (int i = 0; i < result.length && remaining > 0; i++) {
            if (result[i] != null && !result[i].isEmpty()) continue;
            int add = Math.min(remaining, item.getMaxStackSize());
            result[i] = item.clone();
            result[i].setAmount(add);
            remaining -= add;
        }
        if (remaining > 0) throw new IllegalArgumentException("Your inventory is full.");
        return result;
    }

    void finish(UUID id, boolean delivered, UUID actor) {
        UUID merchant = plugin.ledger().write(c -> {
            String details;
            try (var statement = sql(c, "SELECT details FROM pending WHERE uuid=? AND type='MERCHANT'", id);
                 var rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("Pending merchant purchase does not exist.");
                details = rows.getString(1);
            }
            String[] fields = details.split("\\|", 5);
            UUID merchantId = UUID.fromString(fields[0]);
            if (!delivered) update(c, """
                    UPDATE offers SET stock=MIN(initial,stock+?) WHERE merchant=? AND slot=?
                    AND EXISTS(SELECT 1 FROM merchants WHERE uuid=? AND generation=?)
                    """, Integer.parseInt(fields[3]), merchantId, Integer.parseInt(fields[2]),
                    merchantId, fields[1]);
            plugin.ledger().resolve(c, id, delivered, actor);
            return merchantId;
        });
        if (!delivered) redraw(merchant);
    }

    @EventHandler
    void removed(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof WanderingTrader trader)
                || !trader.getPersistentDataContainer().has(tracked)) return;
        UUID merchant = trader.getUniqueId();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                close(merchant);
                if (event.getCause() != EntityRemoveEvent.Cause.UNLOAD)
                    plugin.ledger().write(c -> update(c, "DELETE FROM merchants WHERE uuid=?", merchant));
            } catch (RuntimeException e) { plugin.report(plugin.getServer().getConsoleSender(), e); }
        });
    }

    void close(UUID id) {
        for (Player player : plugin.getServer().getOnlinePlayers())
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof View view
                    && (id == null || id.equals(view.generation.merchant))) player.closeInventory();
    }

    private void redraw(UUID id) {
        var current = load(id);
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof View view
                    && id.equals(view.generation.merchant)) {
                if (current == null || !current.generation.equals(view.generation.generation)) player.closeInventory();
                else render(view, current, player);
            }
        }
    }

    void inspect(CommandSender sender, WanderingTrader trader) {
        Generated merchant = load(trader.getUniqueId());
        if (merchant == null) throw new IllegalArgumentException("Open the merchant once to generate its offers.");
        plugin.say(sender, "Merchant " + merchant.merchant + " refreshed " + java.time.Instant.ofEpochMilli(merchant.updated));
        Money money = plugin.settings().money();
        for (var offer : merchant.offers)
            sender.sendMessage(text(offer.id() + " • " + offer.remaining() + "/" + offer.initial() + " items • ")
                    .append(money.component(offer.base())).append(text(" base • ")).append(money.component(offer.price())));
    }
}
