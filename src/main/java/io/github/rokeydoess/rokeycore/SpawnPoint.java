package io.github.rokeydoess.rokeycore;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

record SpawnPoint(UUID worldId, String worldName, double x, double y, double z, float yaw, float pitch) {
    static SpawnPoint of(Location location) {
        location.checkFinite();
        World world = location.getWorld();
        if (world == null || location.getY() < world.getMinHeight() || location.getY() >= world.getMaxHeight()
                || Math.abs(location.getX()) > 29_999_984 || Math.abs(location.getZ()) > 29_999_984) {
            throw new IllegalArgumentException("Choose a spawn inside the world's playable bounds.");
        }
        return new SpawnPoint(world.getUID(), world.getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw(), location.getPitch());
    }

    Location location(Server server) {
        World world = server.getWorld(worldId);
        return world == null ? null : new Location(world, x, y, z, yaw, pitch);
    }

    static SpawnPoint load(Path path) throws IOException, InvalidConfigurationException {
        if (!Files.exists(path)) return null;
        var yaml = Settings.yaml(path);
        var point = new SpawnPoint(UUID.fromString(yaml.getString("world-id", "")), yaml.getString("world-name", ""),
                number(yaml, "x"), number(yaml, "y"), number(yaml, "z"),
                (float) number(yaml, "yaw"), (float) number(yaml, "pitch"));
        if (!Float.isFinite(point.yaw) || !Float.isFinite(point.pitch)) throw new IllegalArgumentException("Invalid spawn orientation.");
        return point;
    }

    static double number(org.bukkit.configuration.ConfigurationSection section, String field) {
        Object value = section.get(field);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()))
            throw new IllegalArgumentException("Invalid spawn coordinate " + field);
        return number.doubleValue();
    }

    void save(Path path) throws IOException {
        var yaml = new YamlConfiguration();
        yaml.set("world-id", worldId.toString());
        yaml.set("world-name", worldName);
        yaml.set("x", x);
        yaml.set("y", y);
        yaml.set("z", z);
        yaml.set("yaw", yaw);
        yaml.set("pitch", pitch);
        Settings.save(path, yaml.saveToString());
    }
}
