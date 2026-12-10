package io.github.rokeydoess.rokeycore;

import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PotionSplashEvent;

final class SpawnProtection implements Listener {
    private final RokeyCore plugin;
    private final HashMap<UUID, Long> visualized = new HashMap<>();

    SpawnProtection(RokeyCore plugin) { this.plugin = plugin; }

    static boolean contains(double dx, double dz, int radius, boolean square) {
        return square ? Math.abs(dx) <= radius && Math.abs(dz) <= radius : dx * dx + dz * dz <= (double) radius * radius;
    }

    private boolean inside(Location location) {
        if (!plugin.settings().protection() || location.getWorld() == null) return false;
        var spawn = plugin.spawn();
        var region = plugin.settings().region();
        return spawn != null && location.getWorld().getUID().equals(spawn.worldId())
                && contains(location.getX() - spawn.x(), location.getZ() - spawn.z(), region.radius(), region.square());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void spawn(CreatureSpawnEvent event) {
        var rules = plugin.settings().region();
        if (rules.spawn() && event.getEntity() instanceof Enemy && !rules.allowed().contains(event.getSpawnReason())
                && inside(event.getLocation())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void target(EntityTargetLivingEntityEvent event) {
        if (plugin.settings().region().target() && event.getEntity() instanceof Enemy
                && event.getTarget() instanceof Player player && inside(player.getLocation())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void damage(EntityDamageEvent event) {
        if (!inside(event.getEntity().getLocation())) return;
        var rules = plugin.settings().region();
        var cause = event.getCause();
        if (rules.entities() && (cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION)) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        var source = event.getDamageSource();
        Entity direct = source.getDirectEntity();
        Entity origin = source.getCausingEntity();
        if (rules.hostileDamage() && (origin instanceof Enemy || direct instanceof Enemy)) event.setCancelled(true);
        if (direct instanceof Player player && victim != player && rules.pvp()) event.setCancelled(true);
        if (rules.indirect() && !(direct instanceof Player)) {
            UUID owner = owner(direct != null ? direct : origin);
            if (owner == null) owner = owner(origin);
            if (owner != null && !owner.equals(victim.getUniqueId())) event.setCancelled(true);
        }
    }

    private static UUID owner(Entity entity) {
        if (entity instanceof Player player) return player.getUniqueId();
        if (entity instanceof Tameable tame && tame.getOwner() != null) return tame.getOwner().getUniqueId();
        if (entity instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter && shooter != entity)
            return owner(shooter);
        if (entity instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player player) return player.getUniqueId();
        if (entity instanceof TNTPrimed tnt && tnt.getSource() instanceof Player player) return player.getUniqueId();
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void potion(PotionSplashEvent event) {
        if (!plugin.settings().region().indirect() || !harmful(event.getPotion().getEffects())) return;
        UUID source = owner(event.getPotion());
        if (source == null) return;
        for (var entity : event.getAffectedEntities())
            if (entity instanceof Player player && !source.equals(player.getUniqueId()) && inside(player.getLocation()))
                event.setIntensity(player, 0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void cloud(AreaEffectCloudApplyEvent event) {
        if (!plugin.settings().region().indirect()) return;
        var cloud = event.getEntity();
        UUID source = owner(cloud);
        if (source == null || !(harmful(cloud.getCustomEffects()) || (cloud.getBasePotionType() != null
                && harmful(cloud.getBasePotionType().getPotionEffects())))) return;
        event.getAffectedEntities().removeIf(entity -> entity instanceof Player player
                && !source.equals(player.getUniqueId()) && inside(player.getLocation()));
    }

    private static final Set<String> HARMFUL = Set.of("blindness", "darkness", "hunger", "instant_damage",
            "levitation", "mining_fatigue", "nausea", "poison", "slowness", "unluck", "weakness", "wither",
            "bad_omen", "infested", "oozing", "raid_omen", "trial_omen", "weaving", "wind_charged");

    private static boolean harmful(java.util.Collection<org.bukkit.potion.PotionEffect> effects) {
        return effects.stream().anyMatch(effect -> HARMFUL.contains(effect.getType().getKey().getKey()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void explode(EntityExplodeEvent event) {
        if (plugin.settings().protection() && plugin.settings().region().blocks()) event.blockList().removeIf(b -> inside(b.getLocation().add(.5, 0, .5)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void explode(BlockExplodeEvent event) {
        if (plugin.settings().protection() && plugin.settings().region().blocks()) event.blockList().removeIf(b -> inside(b.getLocation().add(.5, 0, .5)));
    }

    void status(CommandSender sender) {
        var point = plugin.spawn();
        var region = plugin.settings().region();
        plugin.say(sender, (point == null ? "Spawn unset" : "%s (%.1f, %.1f, %.1f)".formatted(
                point.worldName(), point.x(), point.y(), point.z())) + " • " + region.radius() + " blocks • "
                + (region.square() ? "square" : "circle"));
        plugin.say(sender, "Hostile spawn " + region.spawn() + " • targeting " + region.target() + " • damage " + region.hostileDamage()
                + " • PvP " + region.pvp() + " • indirect " + region.indirect() + " • explosion blocks "
                + region.blocks() + " • explosion entities " + region.entities() + " • allowed reasons " + region.allowed());
    }

    void visualize(Player player) {
        var point = plugin.spawn();
        if (point == null || !player.getWorld().getUID().equals(point.worldId()))
            throw new IllegalArgumentException("Join the configured spawn world first.");
        long now = System.currentTimeMillis();
        visualized.values().removeIf(time -> now - time >= 10_000);
        if (visualized.putIfAbsent(player.getUniqueId(), now) != null)
            throw new IllegalArgumentException("Wait before visualizing the boundary again.");
        var region = plugin.settings().region();
        int radius = region.radius();
        for (int i = 0; i < 96; i++) {
            double angle = i * Math.PI * 2 / 96;
            double x = Math.cos(angle), z = Math.sin(angle);
            double scale = radius / (region.square() ? Math.max(Math.abs(x), Math.abs(z)) : 1);
            player.spawnParticle(Particle.END_ROD, point.x() + x * scale, player.getY() + .3,
                    point.z() + z * scale, 1, 0, 0, 0, 0);
        }
        plugin.say(player, "Showing the spawn boundary briefly at your height.");
    }
}
