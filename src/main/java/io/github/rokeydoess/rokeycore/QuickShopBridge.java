package io.github.rokeydoess.rokeycore;

import com.ghostchu.quickshop.api.QuickShopAPI;
import com.ghostchu.quickshop.api.event.Phase;
import com.ghostchu.quickshop.api.event.settings.type.ShopSignLinesEvent;
import com.ghostchu.quickshop.api.event.economy.ShopEnhancedTaxEvent;
import com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent;
import com.ghostchu.quickshop.api.obj.QUser;
import com.ghostchu.quickshop.api.shop.tax.TaxRates;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Loaded only when QuickShop-Hikari is present. Other Vault callers keep strict precision. */
final class QuickShopBridge implements Listener {
    private final RokeyCore plugin;
    private ShopEnhancedTaxEvent pending;

    QuickShopBridge(RokeyCore plugin) { this.plugin = plugin; }

    private static boolean usesRokeyCore(QuickShopAPI api) {
        var provider = api.getEconomyManager().provider();
        return provider != null && "BuiltIn-Vault".equals(provider.name())
                && "RokeyCore".equals(provider.providerName());
    }

    // Snapshot the API on the server thread. No block lookups, inventory access or player data.
    static void exportPrices(RokeyCore plugin, CommandSender sender) {
        var api = QuickShopAPI.getInstance();
        if (!usesRokeyCore(api))
            throw new IllegalArgumentException("QuickShop must use RokeyCore through Vault to export silver prices.");
        var prices = new ArrayList<String>();
        for (var shop : api.getShopManager().getAllShops()) {
            if (!shop.isSelling() || shop.isUnlimited() || shop.isFrozen()) continue;
            var item = shop.getItem();
            double price = shop.getPrice();
            int quantity = shop.getShopStackingAmount();
            if (item.isEmpty() || item.hasItemMeta() || !Double.isFinite(price) || price <= 0 || quantity < 1) continue;
            prices.add(item.getType().name() + "," + quantity + "," + BigDecimal.valueOf(price).stripTrailingZeros().toPlainString());
        }
        if (prices.isEmpty()) throw new IllegalArgumentException("No eligible player sell shops found.");
        var directory = plugin.root().resolve("exports");
        plugin.background(sender, () -> {
            Files.createDirectories(directory);
            var file = directory.resolve("shop-prices-" + UUID.randomUUID() + ".csv");
            prices.sort(String::compareTo);
            Files.writeString(file, "material,quantity,price_silver\n" + String.join("\n", prices) + "\n",
                    StandardOpenOption.CREATE_NEW);
            return "Exported " + prices.size() + " player sell prices to exports/" + file.getFileName();
        });
    }

    // RETRIEVE covers both localized and shared signs, before the shared lines reach POST.
    @EventHandler(priority = EventPriority.HIGH)
    public void sign(ShopSignLinesEvent event) {
        if (event.phase() != Phase.RETRIEVE || !plugin.economyEnabled()) return;
        var api = QuickShopAPI.getInstance();
        if (!usesRokeyCore(api) || api.getConfig().getBoolean("shop.disable-vault-format", false)) return;
        var shop = event.shop();
        var layout = api.getShopManager().shopLayoutProvider().layoutTemplate(shop);
        var price = plugin.settings().money().formatVault(shop.getPrice());
        event.updated(colorPrices(event.updated(), layout, price));
    }

    static List<Component> colorPrices(List<Component> lines, List<String> layout, Component price) {
        var result = new LinkedList<>(lines);
        String plain = PlainTextComponentSerializer.plainText().serialize(price);
        var match = Pattern.compile("(?<![0-9A-Za-z_.])" + Pattern.quote(plain) + "(?![0-9A-Za-z_])");
        for (int i = 0; i < Math.min(layout.size(), lines.size()); i++) {
            if (!layout.get(i).contains("price")) continue;
            result.set(i, lines.get(i).replaceText(config -> config.match(match).replacement(price)));
        }
        return result;
    }

    // QuickShop fires these two events back to back on the server thread. The
    // purchase event supplies the final price, while the first holds the rates
    // QuickShop will read immediately after the purchase event returns.
    @EventHandler(priority = EventPriority.MONITOR)
    public void tax(ShopEnhancedTaxEvent event) {
        if (!event.isAsynchronous()) pending = event;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void purchase(ShopPurchaseEvent event) {
        if (event.isAsynchronous()) return;
        var tax = pending;
        pending = null;
        if (event.isCancelled() || !plugin.economyEnabled()) return;
        try {
            var api = QuickShopAPI.getInstance();
            if (!usesRokeyCore(api)) return;
            var shop = event.getShop();
            if (tax == null || shop != tax.getShop() || event.getPurchaser() != tax.getUser())
                throw new IllegalArgumentException("Missing tax details. Please retry the trade.");
            boolean selling = shop.isSelling();
            boolean payOwner = !shop.isUnlimited() || api.getConfig().getBoolean("shop.pay-unlimited-shop-owners", false);
            double playerRate = tax.getTax().interactorRate();
            double shopRate = payOwner ? tax.getTax().shopRate() : 0;
            var quote = ShopAmounts.quote(event.getTotal(), selling ? playerRate : shopRate,
                    selling ? shopRate : playerRate);
            long taxes = quote.surcharge() + quote.deduction();
            if (taxes > 0) {
                QUser account = shop.getTaxAccount();
                if (account != null) {
                    // QuickShop reports success even if the last (tax) deposit fails.
                    // Include any proceeds going to the very same account.
                    UUID id = account.getUniqueId();
                    long credit = taxes;
                    QUser recipient = selling ? shop.getOwner() : event.getPurchaser();
                    boolean receivesProceeds = (!selling || payOwner) && id.equals(recipient.getUniqueId());
                    // A tax account sharing the shop's revenue also needs room for its share.
                    if (selling && !shop.getShopBenefit().none()) {
                        receivesProceeds |= shop.getShopBenefit().benefits().keySet().stream()
                                .anyMatch(user -> id.equals(user.getUniqueId()));
                    }
                    if (receivesProceeds) credit += quote.gross() - quote.deduction();
                    plugin.ledger().checkTaxCredit(id, credit);
                }
            }
            event.setTotal(Money.toVault(quote.gross()));
            tax.setTax(selling ? new TaxRates(quote.payerRate(), quote.recipientRate())
                    : new TaxRates(quote.recipientRate(), quote.payerRate()));
        } catch (IllegalArgumentException e) {
            event.setCancelled(true, Component.text(e.getMessage()));
        } catch (RuntimeException | LinkageError e) {
            event.setCancelled(true, Component.text("Could not verify shop payment."));
            plugin.getLogger().log(Level.SEVERE, "Could not verify QuickShop payment", e);
        }
    }
}
