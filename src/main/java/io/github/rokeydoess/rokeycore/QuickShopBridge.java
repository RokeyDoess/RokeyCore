package io.github.rokeydoess.rokeycore;

import com.ghostchu.quickshop.api.QuickShopAPI;
import com.ghostchu.quickshop.api.event.economy.ShopEnhancedTaxEvent;
import com.ghostchu.quickshop.api.event.economy.ShopPurchaseEvent;
import com.ghostchu.quickshop.api.obj.QUser;
import com.ghostchu.quickshop.api.shop.tax.TaxRates;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Loaded only when QuickShop-Hikari is present. Other Vault callers keep strict precision. */
final class QuickShopBridge implements Listener {
    private final RokeyCore plugin;
    private ShopEnhancedTaxEvent pending;

    QuickShopBridge(RokeyCore plugin) { this.plugin = plugin; }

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
            var provider = api.getEconomyManager().provider();
            if (provider == null || !"BuiltIn-Vault".equals(provider.name())
                    || !"RokeyCore".equals(provider.providerName())) return;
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
