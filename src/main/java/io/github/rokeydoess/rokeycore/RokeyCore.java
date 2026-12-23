package io.github.rokeydoess.rokeycore;

import static net.kyori.adventure.text.Component.text;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class RokeyCore extends JavaPlugin implements Listener {
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private final ArrayDeque<String> errors = new ArrayDeque<>();
    private volatile Settings settings;
    private volatile boolean economyReady;
    private Ledger ledger;
    private SpawnPoint spawn;
    private VaultBridge vault;
    private ThreadPoolExecutor work;
    private BukkitTask backups;
    private CommandRouter commands;
    private Travel travel;
    private Merchants merchants;
    private SpawnProtection protection;
    private EconomyCommands economy;
    private StockEditor stockEditor;
    private Migrations migrations;
    private boolean backupRunning;
    private Listener shopBridge;

    @Override public void onEnable() {
        try {
            MerchantDefaults.prepare(root());
            settings = Settings.load(this, true);
            spawn = SpawnPoint.load(spawnPath());
            if (settings.economy()) requireVault();
            ledger = new Ledger(root().resolve("data/economy.sqlite"), root().resolve("logs"), settings.money(),
                    settings.cap(), settings.start(), getLogger());
            ledger.configure(settings.money(), settings.cap(), settings.start());
            work = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), task -> {
                var thread = new Thread(task, "RokeyCore storage queries");
                thread.setDaemon(true);
                return thread;
            });
            travel = new Travel(this);
            merchants = new Merchants(this);
            protection = new SpawnProtection(this);
            economy = new EconomyCommands(this);
            stockEditor = new StockEditor(this);
            migrations = new Migrations(this);
            commands = new CommandRouter(this);
            for (Listener listener : List.of(this, travel, merchants, protection, stockEditor))
                getServer().getPluginManager().registerEvents(listener, this);
            commands.register();
            if (getServer().getPluginManager().isPluginEnabled("QuickShop-Hikari")) registerShop();
            ledger.apiAvailable(settings.economy());
            configureVault();
            scheduleBackups();
            var pending = ledger.pending();
            if (!pending.isEmpty()) getLogger().warning("Interrupted economy operations require review with /rokeycore pending.");
            getLogger().info("RokeyCore ready. Economy=" + settings.economy() + ", teleportation=" + settings.teleportation()
                    + ", merchants=" + settings.merchants() + ", spawn protection=" + settings.protection());
        } catch (Exception | LinkageError e) {
            getLogger().log(Level.SEVERE, "RokeyCore could not start", e);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @EventHandler
    void pluginEnabled(PluginEnableEvent event) {
        if (event.getPlugin().getName().equals("QuickShop-Hikari")) registerShop();
    }

    private void registerShop() {
        if (shopBridge != null) return;
        try {
            var listener = new QuickShopBridge(this);
            getServer().getPluginManager().registerEvents(listener, this);
            shopBridge = listener;
            getLogger().info("QuickShop whole-copper trade checks enabled.");
        } catch (LinkageError | RuntimeException e) {
            getLogger().log(Level.WARNING, "QuickShop trade checks unavailable. Verify compatibility before trading.", e);
        }
    }

    private void requireVault() {
        if (!getServer().getPluginManager().isPluginEnabled("Vault"))
            throw new IllegalArgumentException("Enable Vault before enabling RokeyCore economy.");
    }

    private void configureVault() {
        if (settings.economy() && vault == null) {
            vault = new VaultBridge(this);
            economyReady = true;
            vault.register();
            getServer().getServicesManager().register(EconomyApi.class, ledger, this, ServicePriority.Normal);
        } else if (!settings.economy() && vault != null) {
            economyReady = false;
            getServer().getServicesManager().unregister(EconomyApi.class, ledger);
            vault.close();
            vault = null;
        }
    }

    void reload(String module) throws Exception {
        if (module != null && !List.of("economy", "teleportation", "merchants", "spawn-protection", "commands", "messages").contains(module))
            throw new IllegalArgumentException("Unknown module.");
        Settings proposed = Settings.load(this);
        SpawnPoint nextSpawn = SpawnPoint.load(spawnPath());
        if (proposed.economy()) requireVault();
        ledger.configure(proposed.money(), proposed.cap(), proposed.start());
        boolean changedCommands = !settings.commands().equals(proposed.commands()) || settings.economy() != proposed.economy()
                || settings.teleportation() != proposed.teleportation() || settings.merchants() != proposed.merchants()
                || settings.protection() != proposed.protection()
                || settings.playerTravel().enabled() != proposed.playerTravel().enabled()
                || settings.spawnTravel().enabled() != proposed.spawnTravel().enabled();
        settings = proposed;
        spawn = nextSpawn;
        ledger.apiAvailable(proposed.economy());
        configureVault();
        scheduleBackups();
        travel.clear();
        closeViews();
        if (changedCommands) for (Player player : getServer().getOnlinePlayers()) player.updateCommands();
    }

    private void closeViews() {
        if (stockEditor != null) stockEditor.closeDialogs();
        for (Player player : getServer().getOnlinePlayers()) {
            var holder = player.getOpenInventory().getTopInventory().getHolder();
            if (holder instanceof Merchants.View || holder instanceof StockEditor.EditorView)
                player.closeInventory();
        }
    }

    private void scheduleBackups() {
        if (backups != null) backups.cancel();
        if (!settings.economy() || settings.backupMinutes() == 0) return;
        long interval = settings.backupMinutes() * 1200L;
        backups = getServer().getScheduler().runTaskTimer(this, () -> {
            if (backupRunning) return;
            backupRunning = true;
            int retention = settings.backups();
            boolean queued = background(getServer().getConsoleSender(), () -> {
                try { return "Created scheduled snapshot " + ledger.backup(root().resolve("backups/automatic"), retention).path().getFileName(); }
                finally {
                    if (isEnabled()) getServer().getScheduler().runTask(this, () -> backupRunning = false);
                }
            });
            if (!queued) backupRunning = false;
        }, interval, interval);
    }

    @Override public void onDisable() {
        economyReady = false;
        if (ledger != null) ledger.apiAvailable(false);
        getServer().getServicesManager().unregisterAll(this);
        if (travel != null) travel.clear();
        closeViews();
        if (backups != null) backups.cancel();
        if (work != null) {
            work.shutdown();
            try {
                if (!work.awaitTermination(5, TimeUnit.SECONDS)) work.shutdownNow();
            } catch (InterruptedException e) { work.shutdownNow(); Thread.currentThread().interrupt(); }
        }
        if (ledger != null) ledger.close();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void join(PlayerJoinEvent event) {
        if (!economyEnabled()) return;
        Player player = event.getPlayer();
        try {
            ledger.createAccount(account(player));
            economy.notifyPayments(player);
        } catch (RuntimeException e) { report(player, e); }
    }

    @EventHandler
    void serviceRegistered(ServiceRegisterEvent event) {
        if (vault != null && vault.isEconomy(event.getProvider().getService()))
            getServer().getScheduler().runTask(this, () -> { if (vault != null) vault.diagnose(); });
    }

    @EventHandler
    void serviceUnregistered(ServiceUnregisterEvent event) {
        if (vault != null && isEnabled() && vault.isEconomy(event.getProvider().getService()))
            getServer().getScheduler().runTask(this, () -> { if (vault != null) vault.diagnose(); });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    void inventoryDrag(InventoryDragEvent event) {
        var holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof Merchants.View || holder instanceof StockEditor.EditorView)
            event.setCancelled(true);
    }

    boolean background(CommandSender sender, Callable<String> task) {
        return async(sender, task, result -> say(sender, result));
    }

    <T> boolean async(CommandSender sender, Callable<T> task, java.util.function.Consumer<T> result) {
        try {
            work.execute(() -> {
                try {
                    T value = task.call();
                    if (isEnabled()) getServer().getScheduler().runTask(this, () -> result.accept(value));
                } catch (Exception e) {
                    if (isEnabled()) getServer().getScheduler().runTask(this, () -> report(sender, e));
                    else getLogger().log(Level.SEVERE, "Background storage operation failed during shutdown", e);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            error(sender, "Storage queries are busy. Try again shortly.");
            return false;
        }
    }

    String provider() { return vault == null ? "inactive" : vault.provider(); }

    void report(CommandSender sender, Exception e) {
        if (e instanceof IllegalArgumentException || e instanceof org.bukkit.configuration.InvalidConfigurationException) {
            error(sender, e.getMessage());
            return;
        }
        if (errors.size() >= 10) errors.removeFirst();
        errors.addLast(java.time.Instant.now() + " " + e.getClass().getSimpleName());
        getLogger().log(Level.SEVERE, "RokeyCore operation failed", e);
        error(sender, "Operation failed. Check the server log.");
    }

    List<String> errors() { return List.copyOf(errors); }
    boolean economyEnabled() { return economyReady; }
    Path root() { return getDataFolder().toPath(); }
    private Path spawnPath() { return root().resolve("data/spawn.yml"); }
    /** Formats a Vault amount in silver for Adventure displays, including fractional copper rates. */
    public Component formatCurrency(BigDecimal silver) {
        return settings.money().formatSilver(silver);
    }

    Settings settings() { return settings; }
    void applyStock(MerchantStock.Catalog replacement) { settings = settings.withStock(replacement); }
    Ledger ledger() { return ledger; }
    SpawnPoint spawn() { return spawn; }
    CommandRouter commands() { return commands; }
    Travel travel() { return travel; }
    Merchants merchants() { return merchants; }
    SpawnProtection protection() { return protection; }
    EconomyCommands economy() { return economy; }
    StockEditor stockEditor() { return stockEditor; }
    Migrations migrations() { return migrations; }

    void setSpawn(SpawnPoint point) throws IOException {
        point.save(spawnPath());
        spawn = point;
    }

    static EconomyApi.Account account(OfflinePlayer player) {
        return new EconomyApi.Account(player.getUniqueId(), player.getName());
    }

    static UUID actor(CommandSender sender) {
        return sender instanceof Player player ? player.getUniqueId() : null;
    }

    Component message(String key, String fallback) {
        return MINI.deserialize(settings.messages().getOrDefault(key, fallback));
    }

    void say(CommandSender sender, String message) { say(sender, text(message)); }
    void say(CommandSender sender, Component component) {
        sender.sendMessage(message("prefix", "")
                .append(component.colorIfAbsent(settings.normalColor())));
    }

    void notice(CommandSender sender, String message) { notice(sender, text(message)); }
    void notice(CommandSender sender, Component component) {
        say(sender, component.colorIfAbsent(settings.accentColor()));
    }

    void error(CommandSender sender, String message) {
        var formatted = MINI.deserialize(settings.messages().getOrDefault("error-template", "<detail>"),
                Placeholder.component("detail", text(message == null ? "Invalid input." : message, settings.errorColor())));
        say(sender, formatted);
    }
}
