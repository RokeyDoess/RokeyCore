package io.github.rokeydoess.rokeycore;

import java.math.BigDecimal;
import java.util.List;
import java.util.logging.Level;
import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;

@SuppressWarnings("deprecation")
final class VaultProvider extends AbstractEconomy {
    private final RokeyCore plugin;

    VaultProvider(RokeyCore plugin) { this.plugin = plugin; }

    @Override public boolean isEnabled() { return plugin.economyEnabled(); }
    @Override public String getName() { return "RokeyCore"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return 2; }
    @Override public String currencyNameSingular() { return plugin.settings().singular(); }
    @Override public String currencyNamePlural() { return plugin.settings().plural(); }

    @Override public String format(double amount) {
        Money money = plugin.settings().money();
        long copper;
        try {
            copper = Money.fromVault(Math.abs(amount));
        } catch (IllegalArgumentException e) {
            // Accrued earnings can have finer precision than a deposit.
            return money.plain(BigDecimal.valueOf(amount).movePointRight(2));
        }
        return money.plain(amount < 0 ? -copper : copper);
    }

    private EconomyApi.Account named(String name) {
        if (name == null || name.isBlank()) return null;
        // The cached lookup avoids profile resolution and remote calls for arbitrary names.
        var known = plugin.getServer().getOfflinePlayerIfCached(name);
        if (known != null) return account(known);
        if (!isEnabled()) return null;
        try { return plugin.ledger().account(name); }
        catch (IllegalArgumentException | Ledger.StorageError e) { return null; }
    }

    private static EconomyApi.Account account(OfflinePlayer player) {
        return player == null ? null : new EconomyApi.Account(player.getUniqueId(), player.getName());
    }

    private boolean exists(EconomyApi.Account account) {
        return account != null && isEnabled() && plugin.ledger().hasAccount(account.id());
    }

    private double balance(EconomyApi.Account account) {
        return account == null || !isEnabled() ? 0 : Money.toVault(plugin.ledger().balance(account.id()));
    }

    private boolean afford(EconomyApi.Account account, double amount) {
        try {
            if (account == null || !isEnabled()) return false;
            long copper = Money.fromVault(amount);
            Ledger.Profile profile = plugin.ledger().profile(account.id());
            return profile != null && !profile.frozen() && profile.balance() >= copper;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean create(EconomyApi.Account account) {
        return account != null && isEnabled() && plugin.ledger().createAccount(account);
    }

    private EconomyResponse move(EconomyApi.Account account, double amount, boolean deposit) {
        if (account == null || !isEnabled()) return fail(0, "Economy or account unavailable.");
        try {
            long copper = Money.fromVault(amount);
            var receipt = plugin.ledger().vault(account, deposit ? copper : -copper, deposit);
            return new EconomyResponse(Money.toVault(copper), Money.toVault(receipt.resultingBalances().getFirst()),
                    ResponseType.SUCCESS, null);
        } catch (IllegalArgumentException e) {
            return fail(balance(account), e.getMessage());
        } catch (Ledger.StorageError e) {
            plugin.getLogger().log(Level.SEVERE, "Vault operation failed in storage", e);
            return fail(0, "Economy storage unavailable.");
        }
    }

    private static EconomyResponse fail(double balance, String error) {
        return new EconomyResponse(0, balance, ResponseType.FAILURE, error);
    }

    private static EconomyResponse noBank() {
        return new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "Bank accounts are unavailable.");
    }

    @Override public boolean hasAccount(String name) { return exists(named(name)); }
    @Override public boolean hasAccount(String name, String world) { return hasAccount(name); }
    @Override public boolean hasAccount(OfflinePlayer player) { return exists(account(player)); }
    @Override public boolean hasAccount(OfflinePlayer player, String world) { return hasAccount(player); }
    @Override public double getBalance(String name) { return balance(named(name)); }
    @Override public double getBalance(String name, String world) { return getBalance(name); }
    @Override public double getBalance(OfflinePlayer player) { return balance(account(player)); }
    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }
    @Override public boolean has(String name, double amount) { return afford(named(name), amount); }
    @Override public boolean has(String name, String world, double amount) { return has(name, amount); }
    @Override public boolean has(OfflinePlayer player, double amount) { return afford(account(player), amount); }
    @Override public boolean has(OfflinePlayer player, String world, double amount) { return has(player, amount); }
    @Override public boolean createPlayerAccount(String name) { return create(named(name)); }
    @Override public boolean createPlayerAccount(String name, String world) { return createPlayerAccount(name); }
    @Override public boolean createPlayerAccount(OfflinePlayer player) { return create(account(player)); }
    @Override public boolean createPlayerAccount(OfflinePlayer player, String world) { return createPlayerAccount(player); }
    @Override public EconomyResponse depositPlayer(String name, double amount) { return move(named(name), amount, true); }
    @Override public EconomyResponse depositPlayer(String name, String world, double amount) { return depositPlayer(name, amount); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer player, double amount) { return move(account(player), amount, true); }
    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String world, double amount) { return depositPlayer(player, amount); }
    @Override public EconomyResponse withdrawPlayer(String name, double amount) { return move(named(name), amount, false); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double amount) { return withdrawPlayer(name, amount); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) { return move(account(player), amount, false); }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String world, double amount) { return withdrawPlayer(player, amount); }
    @Override public EconomyResponse createBank(String name, String owner) { return noBank(); }
    @Override public EconomyResponse createBank(String name, OfflinePlayer owner) { return noBank(); }
    @Override public EconomyResponse deleteBank(String name) { return noBank(); }
    @Override public EconomyResponse bankBalance(String name) { return noBank(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return noBank(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return noBank(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return noBank(); }
    @Override public EconomyResponse isBankOwner(String name, String owner) { return noBank(); }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer owner) { return noBank(); }
    @Override public EconomyResponse isBankMember(String name, String member) { return noBank(); }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer member) { return noBank(); }
    @Override public List<String> getBanks() { return List.of(); }
}
