package io.github.rokeydoess.rokeycore;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.plugin.ServicePriority;

final class VaultBridge {
    private final RokeyCore plugin;
    private final Economy economy;
    private String diagnosed;

    VaultBridge(RokeyCore plugin) {
        this.plugin = plugin;
        this.economy = new VaultProvider(plugin);
    }

    void register() {
        plugin.getServer().getServicesManager().register(Economy.class, economy, plugin, ServicePriority.High);
        diagnose();
    }

    void close() { plugin.getServer().getServicesManager().unregister(Economy.class, economy); }

    String provider() {
        var service = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return service == null ? "none" : service.getPlugin().getName() + " / " + service.getProvider().getName();
    }

    boolean isEconomy(Class<?> service) { return service == Economy.class; }

    void diagnose() {
        var service = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        var others = plugin.getServer().getServicesManager().getRegistrations(Economy.class).stream()
                .filter(entry -> entry.getProvider() != economy).map(entry -> entry.getPlugin().getName()).distinct().sorted().toList();
        String status = "Vault provider " + provider() + (others.isEmpty() ? "" : ". Other providers: " + others);
        if (status.equals(diagnosed)) return;
        diagnosed = status;
        if (service == null || service.getProvider() != economy || !others.isEmpty()) plugin.getLogger().warning(status);
        else plugin.getLogger().info(status);
    }
}
