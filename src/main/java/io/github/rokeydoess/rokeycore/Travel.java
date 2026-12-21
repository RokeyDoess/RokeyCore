package io.github.rokeydoess.rokeycore;

import static net.kyori.adventure.text.Component.text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

final class Travel implements Listener {
    private record Request(UUID from, UUID to, boolean here, long expires) {}
    private static final class Warmup {
        final UUID payer;
        final UUID traveler;
        final UUID destinationPlayer;
        final Location destination;
        final Settings.Teleport rules;
        final String branch;
        final long cost;
        BukkitTask timer;
        boolean teleporting;

        Warmup(UUID payer, UUID traveler, UUID destinationPlayer, Location destination, Settings.Teleport rules,
               String branch, long cost) {
            this.payer = payer;
            this.traveler = traveler;
            this.destinationPlayer = destinationPlayer;
            this.destination = destination;
            this.rules = rules;
            this.branch = branch;
            this.cost = cost;
        }

        boolean involves(UUID player) {
            return player.equals(payer) || player.equals(traveler) || player.equals(destinationPlayer);
        }
    }

    private final RokeyCore plugin;
    private final Map<UUID, Request> outgoing = new HashMap<>();
    private final Map<UUID, Warmup> warmups = new HashMap<>();

    Travel(RokeyCore plugin) { this.plugin = plugin; }

    private boolean bypass(Player player, String kind) { return player.hasPermission("rokeycore.teleport.bypass." + kind); }

    void spawn(Player player) {
        var rules = plugin.settings().spawnTravel();
        if (!rules.enabled()) throw new IllegalArgumentException("Spawn travel is disabled.");
        Location target = plugin.spawn() == null ? null : plugin.spawn().location(plugin.getServer());
        if (target == null) throw new IllegalArgumentException("The configured spawn is unavailable.");
        begin(player, player, null, target, rules, "spawn", rules.cost());
    }

    void request(Player from, Player to, boolean here) {
        var rules = plugin.settings().playerTravel();
        if (!rules.enabled()) throw new IllegalArgumentException("Player requests are disabled.");
        if (from.equals(to)) throw new IllegalArgumentException("Choose another player.");
        checkAvailable(from, "player", here ? plugin.settings().hereCost() : rules.cost());
        long now = System.currentTimeMillis();
        if (current(outgoing.get(from.getUniqueId()), now)) throw new IllegalArgumentException("Cancel your existing request first.");
        if (outgoing.values().stream().filter(r -> r.to.equals(to.getUniqueId()) && current(r, now)).count() >= 8)
            throw new IllegalArgumentException("That player has too many pending requests.");
        if (plugin.ledger().preference(to.getUniqueId(), "tp-disabled") != 0 && !bypass(from, "toggle"))
            throw new IllegalArgumentException("That player does not accept requests.");
        if (!bypass(from, "rate") && now - plugin.ledger().preference(from.getUniqueId(), "tp-request")
                < plugin.settings().requestInterval() * 1000L) throw new IllegalArgumentException("Wait before sending another request.");
        if (!rules.dimension() && from.getWorld() != to.getWorld() && !bypass(from, "dimension"))
            throw new IllegalArgumentException("Cross-world travel is disabled.");
        long cost = bypass(from, "cost") ? 0 : here ? plugin.settings().hereCost() : rules.cost();
        plugin.ledger().write(c -> { Ledger.preference(c, from.getUniqueId(), "tp-request", now); return null; });
        int expiration = plugin.settings().requestExpiry();
        Request request = new Request(from.getUniqueId(), to.getUniqueId(), here, now + expiration * 1000L);
        outgoing.put(request.from, request);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (outgoing.remove(request.from, request)) {
                tell(request.from, "Teleport request expired.");
                tell(request.to, "Teleport request from " + from.getName() + " expired.");
            }
        }, expiration * 20L);
        noticeFee(from, "Request sent to " + to.getName() + ".", " Your fee: ", cost);
        Component response = text(from.getName() + (here ? " asks you to teleport to them. " : " asks to teleport to you. "));
        if (plugin.commands().available(to, "tpaccept", null))
            response = response.append(text("[Accept]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand(
                    "/rokeycore:tpaccept " + from.getName())));
        if (plugin.commands().available(to, "tpdeny", null))
            response = response.append(text(" [Decline]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand(
                    "/rokeycore:tpdeny " + from.getName())));
        plugin.notice(to, response);
    }

    private static boolean current(Request request, long now) { return request != null && request.expires > now; }

    List<String> incoming(Player player) {
        long now = System.currentTimeMillis();
        return outgoing.values().stream().filter(r -> r.to.equals(player.getUniqueId()) && current(r, now))
                .map(r -> plugin.getServer().getPlayer(r.from)).filter(java.util.Objects::nonNull).map(Player::getName)
                .sorted().toList();
    }

    void respond(Player to, String sender, boolean accept) {
        var matches = new ArrayList<Request>();
        long now = System.currentTimeMillis();
        for (Request request : outgoing.values()) {
            if (!request.to.equals(to.getUniqueId()) || !current(request, now)) continue;
            Player from = plugin.getServer().getPlayer(request.from);
            if (from != null && (sender == null || from.getName().equalsIgnoreCase(sender))) matches.add(request);
        }
        if (matches.size() != 1) throw new IllegalArgumentException(matches.isEmpty()
                ? "No matching teleport request." : "Several requests are pending. Specify a player.");
        Request request = matches.getFirst();
        Player from = plugin.getServer().getPlayer(request.from);
        if (from == null) throw new IllegalArgumentException("The requester disconnected.");
        if (!accept) {
            outgoing.remove(request.from);
            tell(request.from, to.getName() + " declined your teleport request.");
            plugin.notice(to, "Teleport request declined.");
            return;
        }
        if (!plugin.commands().available(from, request.here ? "tpahere" : "tpa", null)
                || (plugin.ledger().preference(request.to, "tp-disabled") != 0 && !bypass(from, "toggle"))) {
            outgoing.remove(request.from);
            throw new IllegalArgumentException("This request is no longer available.");
        }
        var rules = plugin.settings().playerTravel();
        if (!rules.enabled()) throw new IllegalArgumentException("Player requests are disabled.");
        Player traveler = request.here ? to : from;
        Player destination = request.here ? from : to;
        outgoing.remove(request.from);
        try {
            begin(from, traveler, destination.getUniqueId(), destination.getLocation(), rules, "player",
                    request.here ? plugin.settings().hereCost() : rules.cost());
            plugin.notice(to, "Teleport request accepted.");
        } catch (RuntimeException e) {
            tell(request.from, "The accepted teleport request could not start.");
            throw e;
        }
    }

    void toggle(Player player) {
        boolean disabled = plugin.ledger().toggle(player.getUniqueId(), "tp-disabled") != 0;
        if (disabled) {
            outgoing.values().removeIf(request -> request.to.equals(player.getUniqueId()));
            for (Warmup warmup : List.copyOf(warmups.values()))
                if (warmup.involves(player.getUniqueId()) && warmup.branch.equals("player"))
                    cancel(warmup, "Teleport requests were turned off.");
        }
        plugin.notice(player, disabled ? "Teleport requests disabled." : "Teleport requests enabled.");
    }

    void cancel(Player player) {
        boolean cancelled = outgoing.remove(player.getUniqueId()) != null;
        for (Warmup warmup : List.copyOf(warmups.values())) {
            if (warmup.involves(player.getUniqueId()) && !warmup.teleporting) {
                cancel(warmup, "Teleport cancelled.");
                return;
            }
        }
        if (!cancelled) throw new IllegalArgumentException("You have no teleport to cancel.");
        plugin.notice(player, "Teleport request cancelled.");
    }

    private boolean busy(UUID player) { return warmups.values().stream().anyMatch(w -> w.involves(player)); }

    private void checkAvailable(Player payer, String branch, long listedCost) {
        if (payer.isDead() || busy(payer.getUniqueId())) throw new IllegalArgumentException("You already have an active teleport.");
        checkFee(payer, branch, bypass(payer, "cost") ? 0 : listedCost);
    }

    private void checkFee(Player payer, String branch, long cost) {
        UUID account = payer.getUniqueId();
        long cooldown = plugin.ledger().preference(account, "tp-cooldown-" + branch) - System.currentTimeMillis();
        if (!bypass(payer, "cooldown") && cooldown > 0)
            throw new IllegalArgumentException("Wait " + seconds((cooldown + 999) / 1000) + " before teleporting.");
        if (cost > 0) {
            if (!plugin.economyEnabled()) throw new IllegalArgumentException("Paid travel requires an active economy.");
            if (plugin.ledger().read(c -> Ledger.scalar(c,
                    "SELECT COUNT(*) FROM pending WHERE account=? AND type='TELEPORT'", account)) > 0)
                throw new IllegalArgumentException("A previous teleport requires administrator review.");
            var profile = plugin.ledger().profile(account);
            if (profile == null || profile.frozen() || profile.balance() < cost)
                throw new IllegalArgumentException("Your account cannot pay the teleport fee.");
        }
    }

    private void begin(Player payer, Player traveler, UUID destinationPlayer, Location destination,
                       Settings.Teleport rules, String branch, long listedCost) {
        checkAvailable(payer, branch, listedCost);
        if (traveler.isDead() || busy(traveler.getUniqueId())
                || (destinationPlayer != null && busy(destinationPlayer)))
            throw new IllegalArgumentException("A participant is unavailable or already teleporting.");
        if (!rules.dimension() && traveler.getWorld() != destination.getWorld() && !bypass(payer, "dimension"))
            throw new IllegalArgumentException("Cross-world travel is disabled.");
        long cost = bypass(payer, "cost") ? 0 : listedCost;
        Warmup warmup = new Warmup(payer.getUniqueId(), traveler.getUniqueId(), destinationPlayer, destination.clone(),
                rules, branch, cost);
        warmups.put(warmup.payer, warmup);
        int delay = bypass(payer, "warmup") ? 0 : rules.warmup();
        noticeFee(payer, "Teleport " + (delay > 0 ? "in " + seconds(delay) : "starting") + ".", " Fee: ", cost);
        if (!payer.equals(traveler)) plugin.notice(traveler, "Teleport accepted.");
        warmup.timer = plugin.getServer().getScheduler().runTaskLater(plugin, () -> load(warmup), delay * 20L);
    }

    private static String seconds(long value) {
        return value + (value == 1 ? " second" : " seconds");
    }

    private void noticeFee(Player payer, String message, String label, long cost) {
        var notice = text(message);
        if (cost > 0) notice = notice.append(text(label)).append(plugin.settings().money().component(cost)).append(text("."));
        plugin.notice(payer, notice);
    }

    private void load(Warmup warmup) {
        try {
            validate(warmup);
            Location target = warmup.destination;
            var space = standingSpace(target);
            var chunks = new ArrayList<CompletableFuture<Chunk>>(4);
            for (int x = firstChunk(space.getMinX()); x <= lastChunk(space.getMaxX()); x++) {
                for (int z = firstChunk(space.getMinZ()); z <= lastChunk(space.getMaxZ()); z++)
                    chunks.add(target.getWorld().getChunkAtAsync(x, z, true));
            }
            CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
                if (!plugin.isEnabled()) return;
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (warmups.get(warmup.payer) != warmup) return;
                    try {
                        if (failure != null || chunks.stream().map(CompletableFuture::join).anyMatch(c -> c == null || !c.isLoaded()))
                            throw new IllegalArgumentException("The destination chunk is unavailable.");
                        finish(warmup);
                    } catch (RuntimeException e) { failed(warmup, e); }
                });
            });
        } catch (RuntimeException e) { failed(warmup, e); }
    }

    private Player validate(Warmup warmup) {
        Player payer = plugin.getServer().getPlayer(warmup.payer);
        Player traveler = plugin.getServer().getPlayer(warmup.traveler);
        if (payer == null || traveler == null || payer.isDead() || traveler.isDead())
            throw new IllegalArgumentException("A participant is no longer available.");
        Location target = warmup.destination;
        if (warmup.destinationPlayer != null) {
            Player destination = plugin.getServer().getPlayer(warmup.destinationPlayer);
            if (destination == null || destination.isDead() || moved(target, destination.getLocation(), 0.01))
                throw new IllegalArgumentException("The destination player moved or became unavailable.");
        } else if (plugin.spawn() == null || !target.equals(plugin.spawn().location(plugin.getServer()))) {
            throw new IllegalArgumentException("The configured spawn changed.");
        }
        if (!warmup.rules.dimension() && traveler.getWorld() != target.getWorld() && !bypass(payer, "dimension"))
            throw new IllegalArgumentException("Cross-world travel is disabled.");
        checkFee(payer, warmup.branch, warmup.cost);
        return payer;
    }

    private void finish(Warmup warmup) {
        Player payer = validate(warmup);
        Player traveler = plugin.getServer().getPlayer(warmup.traveler);
        Location target = warmup.destination;
        if (warmup.rules.safe() && !bypass(payer, "safety") && !safe(target))
            throw new IllegalArgumentException("The destination is unsafe.");
        UUID id = warmup.cost == 0 ? null : UUID.randomUUID();
        if (id != null) plugin.ledger().write(c -> {
            plugin.ledger().reserve(c, id, RokeyCore.account(payer), warmup.cost, EconomyApi.Category.TELEPORT,
                    warmup.branch + " travel for " + traveler.getUniqueId() + " to " + target.getWorld().getName()
                            + " (" + target.getBlockX() + ", " + target.getBlockY() + ", " + target.getBlockZ() + ")");
            return null;
        });
        warmup.teleporting = true;
        boolean arrived;
        try {
            arrived = traveler.teleport(target, PlayerTeleportEvent.TeleportCause.PLUGIN)
                    && !moved(target, traveler.getLocation(), 0.01);
            if (arrived && id != null) traveler.saveData();
        } catch (RuntimeException e) {
            if (id != null) plugin.getLogger().log(Level.SEVERE, "Teleport " + id + " requires review", e);
            throw e;
        }
        boolean delivered = arrived;
        try {
            plugin.ledger().write(c -> {
                if (id != null) plugin.ledger().resolve(c, id, delivered, warmup.payer);
                if (delivered && !bypass(payer, "cooldown"))
                    Ledger.preference(c, warmup.payer, "tp-cooldown-" + warmup.branch,
                            System.currentTimeMillis() + warmup.rules.cooldown() * 1000L);
                return null;
            });
        } catch (RuntimeException e) {
            if (id != null) plugin.getLogger().log(Level.SEVERE, "Teleport " + id + " requires review", e);
            throw e;
        }
        if (!arrived) throw new IllegalArgumentException("Teleport cancelled or redirected. No fee was retained.");
        warmups.remove(warmup.payer, warmup);
        tell(warmup.traveler, "Teleport completed.");
        if (!warmup.traveler.equals(warmup.payer)) tell(warmup.payer, "Teleport completed.");
    }

    static int firstChunk(double min) { return (int) Math.floor(min) >> 4; }
    static int lastChunk(double max) { return (int) Math.floor(Math.nextDown(max)) >> 4; }

    static BoundingBox standingSpace(Location at) {
        return new BoundingBox(at.getX() - .3, at.getY(), at.getZ() - .3,
                at.getX() + .3, at.getY() + 1.8, at.getZ() + .3);
    }

    private static boolean safe(Location at) {
        var world = at.getWorld();
        // Include adjacent walls and the space above slabs in the destination world.
        var body = standingSpace(at);
        if (body.getMinY() < world.getMinHeight() || body.getMaxY() > world.getMaxHeight()
                || !world.getWorldBorder().isInside(at)) return false;
        boolean supported = false;
        for (int x = (int) Math.floor(body.getMinX()); x < body.getMaxX(); x++) {
            for (int z = (int) Math.floor(body.getMinZ()); z < body.getMaxZ(); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
                for (int y = Math.max(world.getMinHeight(), at.getBlockY() - 1); y < body.getMaxY(); y++) {
                    var block = world.getBlockAt(x, y, z);
                    if (hazard(block.getType()) || (y >= at.getBlockY() && block.isLiquid())) return false;
                    var shape = block.getCollisionShape();
                    var local = body.clone().shift(-x, -y, -z);
                    if (shape.overlaps(local)) return false;
                    if (shape.overlaps(local.shift(0, -.51, 0))) supported = true;
                }
            }
        }
        return supported;
    }

    private static boolean hazard(Material type) {
        return Tag.FIRE.isTagged(type) || Tag.CAMPFIRES.isTagged(type) || switch (type) {
            case CACTUS, MAGMA_BLOCK, SWEET_BERRY_BUSH, POWDER_SNOW, LAVA, WITHER_ROSE, POINTED_DRIPSTONE -> true;
            default -> false;
        };
    }

    private void failed(Warmup warmup, RuntimeException error) {
        if (warmups.remove(warmup.payer, warmup)) {
            Player payer = plugin.getServer().getPlayer(warmup.payer);
            if (payer != null) plugin.report(payer, error);
            if (!warmup.payer.equals(warmup.traveler)) tell(warmup.traveler, "Teleport failed.");
        }
    }

    private void cancel(Warmup warmup, String message) {
        if (!warmups.remove(warmup.payer, warmup)) return;
        if (warmup.timer != null) warmup.timer.cancel();
        tell(warmup.payer, message);
        if (!warmup.payer.equals(warmup.traveler)) tell(warmup.traveler, message);
    }

    void clear() {
        for (Warmup warmup : List.copyOf(warmups.values())) cancel(warmup, "Teleport cancelled during configuration change.");
        outgoing.clear();
    }

    private void tell(UUID id, String message) {
        Player player = plugin.getServer().getPlayer(id);
        if (player != null) plugin.notice(player, message);
    }

    static boolean moved(Location start, Location end, double thresholdSquared) {
        return start.getWorld() != end.getWorld() || start.distanceSquared(end) > thresholdSquared;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void move(PlayerMoveEvent event) {
        if (warmups.isEmpty() || event.getTo() == null || !moved(event.getFrom(), event.getTo(), 0)) return;
        UUID id = event.getPlayer().getUniqueId();
        for (Warmup warmup : List.copyOf(warmups.values())) {
            if (warmup.teleporting) continue;
            if (id.equals(warmup.destinationPlayer)
                    || (warmup.rules.move() && (id.equals(warmup.traveler) || id.equals(warmup.payer))
                    && !bypass(event.getPlayer(), "move")))
                cancel(warmup, "Teleport cancelled because a participant moved.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void teleport(PlayerTeleportEvent event) { move(event); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void damage(EntityDamageEvent event) {
        if (warmups.isEmpty() || event.getFinalDamage() <= 0 || !(event.getEntity() instanceof Player player)) return;
        for (Warmup warmup : List.copyOf(warmups.values()))
            if (!warmup.teleporting && warmup.rules.damage() && warmup.involves(player.getUniqueId())
                    && !bypass(player, "damage")) cancel(warmup, "Teleport cancelled because a participant took damage.");
    }

    @EventHandler void quit(PlayerQuitEvent event) { unavailable(event.getPlayer()); }
    @EventHandler void death(PlayerDeathEvent event) { unavailable(event.getEntity()); }

    private void unavailable(Player player) {
        UUID id = player.getUniqueId();
        outgoing.values().removeIf(r -> {
            boolean involved = r.from.equals(id) || r.to.equals(id);
            if (involved) tell(r.from.equals(id) ? r.to : r.from, "Teleport request cancelled because a participant left or died.");
            return involved;
        });
        for (Warmup warmup : List.copyOf(warmups.values()))
            if (!warmup.teleporting && warmup.involves(id)) cancel(warmup, "Teleport participant unavailable.");
    }
}
