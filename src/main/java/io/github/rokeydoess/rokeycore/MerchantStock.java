package io.github.rokeydoess.rokeycore;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

final class MerchantStock {
    record Definition(String id, String name, ItemStack item, int bundle, long price, int stock) {}
    record StockList(boolean enabled, List<Definition> entries) {}
    record Offer(int slot, String id, String name, ItemStack item, int bundle, long base, long price,
                 int initial, int remaining) {
        int bundles(boolean bulk) { return bundleCount(item.getMaxStackSize(), bundle, remaining, bulk); }
    }

    static int bundleCount(int maxStack, int quantity, int remaining, boolean bulk) {
        return Math.min(remaining / quantity, bulk ? maxStack / quantity : 1);
    }

    record TradeCount(int min, int max) {
        static final TradeCount NONE = new TradeCount(0, 0);

        static TradeCount parse(String value) {
            String input = value.trim();
            if (input.matches("[0-9]{1,2}(-[0-9]{1,2})?")) {
                String[] parts = input.split("-");
                int min = Integer.parseInt(parts[0]);
                int max = parts.length == 1 ? min : Integer.parseInt(parts[1]);
                if (min <= max && max <= 45) return new TradeCount(min, max);
            }
            throw new IllegalArgumentException("Enter a count or ascending range from 0 to 45, such as 10 or 0-2.");
        }

        int roll(Random random) { return min == max ? min : random.nextInt(min, max + 1); }
        Object setting() { return min == max ? Integer.valueOf(min) : toString(); }
        @Override public String toString() { return min == max ? Integer.toString(min) : min + "-" + max; }
    }

    record Catalog(Map<String, StockList> lists, boolean quotasMode, int count, Map<String, TradeCount> quotas,
                   BigDecimal swing, int refreshMinutes, int size, Component title, Material header,
                   Material decoration, List<Integer> slots) {
        Catalog withLists(Map<String, StockList> replacements) {
            return new Catalog(replacements, quotasMode, count, quotas, swing, refreshMinutes, size, title, header,
                    decoration, slots);
        }

        TradeCount tradeCount() {
            if (!quotasMode) return new TradeCount(count, count);
            int min = 0, max = 0;
            for (var entry : quotas.entrySet()) {
                var list = lists.get(entry.getKey());
                if (list == null)
                    throw new IllegalArgumentException("Clear the trade count for " + entry.getKey() + " before renaming or deleting it.");
                if (!list.enabled) continue;
                if (entry.getValue().max > list.entries.size())
                    throw new IllegalArgumentException(entry.getKey() + " has only " + list.entries.size()
                            + " enabled offers. Reduce its trade count first.");
                min += entry.getValue().min;
                max += entry.getValue().max;
            }
            return new TradeCount(min, max);
        }

        void validate(boolean enabled, boolean economy) {
            if (!enabled) return;
            if (!economy) throw new IllegalArgumentException("The wandering merchants module requires RokeyCore economy.");
            int selected = tradeCount().max;
            if (selected < 1) throw new IllegalArgumentException("Choose at least one trade from an enabled list.");
            if (selected > slots.size())
                throw new IllegalArgumentException("Selected " + selected + " trades for " + slots.size() + " slots. Reduce the counts or expand the layout.");
            if (!quotasMode && count > lists.values().stream().filter(StockList::enabled).mapToInt(l -> l.entries.size()).sum())
                throw new IllegalArgumentException("merchants.yml offer-count exceeds enabled stock.");
            for (StockList list : lists.values()) {
                for (Definition definition : list.entries) bounds(definition.price, swing);
            }
        }

        List<Definition> select(String singleList, Random random) {
            var definitions = new ArrayList<Definition>();
            if (singleList != null) {
                var list = lists.get(singleList);
                if (list == null || list.entries.isEmpty()) throw new IllegalArgumentException("Stock list has no enabled offers.");
                var quota = quotasMode ? quotas.get(singleList) : null;
                int limit = quota == null ? slots.size() : quota.roll(random);
                addRandom(definitions, list.entries, Math.min(list.entries.size(), Math.min(limit, slots.size())), random);
            } else if (quotasMode) {
                for (var entry : quotas.entrySet()) {
                    var list = lists.get(entry.getKey());
                    if (list.enabled) addRandom(definitions, list.entries, entry.getValue().roll(random), random);
                }
            } else {
                var combined = lists.values().stream().filter(StockList::enabled).flatMap(l -> l.entries.stream()).toList();
                addRandom(definitions, combined, count, random);
            }
            return definitions;
        }

        List<Offer> draw(String singleList, Random random) {
            var definitions = select(singleList, random);
            List<Offer> result = new ArrayList<>();
            for (int i = 0; i < definitions.size(); i++) {
                Definition choice = definitions.get(i);
                long[] priceBounds = bounds(choice.price, swing);
                long price = random.nextLong(priceBounds[0], priceBounds[1] + 1);
                result.add(new Offer(slots.get(i), choice.id, choice.name, choice.item.clone(), choice.bundle,
                        choice.price, price, choice.stock, choice.stock));
            }
            return List.copyOf(result);
        }
    }

    private static void addRandom(List<Definition> into, List<Definition> pool, int count, Random random) {
        if (count == 0) return;
        var shuffled = new ArrayList<>(pool);
        java.util.Collections.shuffle(shuffled, random);
        into.addAll(shuffled.subList(0, count));
    }

    static long[] bounds(long price, BigDecimal swing) {
        BigDecimal base = BigDecimal.valueOf(price);
        BigDecimal delta = base.multiply(swing).movePointLeft(2);
        long min = base.subtract(delta).setScale(0, RoundingMode.HALF_UP).longValueExact();
        long max = base.add(delta).setScale(0, RoundingMode.HALF_UP).longValueExact();
        if (min < 0 || max > Money.LIMIT) throw new IllegalArgumentException("Merchant price swing exceeds the monetary range.");
        return new long[]{min, max};
    }

    static Catalog load(Path directory, Settings.FileConfig settings, Money money, boolean enabled, boolean economy)
            throws IOException, InvalidConfigurationException {
        var lists = new LinkedHashMap<String, StockList>();
        try (var paths = Files.list(directory)) {
            for (Path file : paths.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".yml")).sorted().toList()) {
                String filename = file.getFileName().toString();
                String id = identifier(filename.substring(0, filename.length() - 4));
                lists.put(id, parse(file, id, Settings.yaml(file), money));
            }
        }
        var result = configure(lists, settings);
        result.validate(enabled, economy);
        return result;
    }

    static Catalog configure(Map<String, StockList> lists, Settings.FileConfig settings) {
        String selection = settings.string("selection", "combined");
        if (!Set.of("combined", "quotas").contains(selection)) throw settings.bad("selection", "Use combined or quotas.");
        int count = settings.integer("offer-count", 3, 1, 54);
        var quotas = new LinkedHashMap<String, TradeCount>();
        ConfigurationSection quota = settings.yaml().getConfigurationSection("quotas");
        if (quota != null) for (String id : quota.getKeys(false)) {
            identifier(id);
            try {
                var range = TradeCount.parse(quota.getString(id, ""));
                if (range.max > 0) quotas.put(id, range);
            } catch (IllegalArgumentException e) {
                throw settings.bad("quotas." + id, e.getMessage());
            }
        }
        BigDecimal swing;
        try {
            swing = new BigDecimal(settings.yaml().get("price-swing-percent", 0).toString());
            if (swing.signum() < 0 || swing.compareTo(BigDecimal.valueOf(100)) > 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw settings.bad("price-swing-percent", "Use a percentage from 0 to 100.");
        }
        int size = settings.integer("inventory.size", 27, 18, 54);
        if (size % 9 != 0) throw settings.bad("inventory.size", "Use a multiple of nine.");
        List<Integer> slots = new ArrayList<>();
        Object configured = settings.yaml().get("inventory.offer-slots");
        if (configured == null) {
            for (int i = 9; i < size; i++) slots.add(i);
        } else if (configured instanceof List<?> values) {
            Set<Integer> seen = new HashSet<>();
            for (Object value : values) {
                if (!(value instanceof Integer slot) || slot < 9 || slot >= size || !seen.add(slot))
                    throw settings.bad("inventory.offer-slots", "Use distinct slots below the header.");
                slots.add(slot);
            }
        } else throw settings.bad("inventory.offer-slots", "Expected a list of slots.");
        return new Catalog(Map.copyOf(lists), selection.equals("quotas"), count, Collections.unmodifiableMap(quotas), swing,
                settings.integer("refresh-minutes", 0, 0, 525600), size,
                MiniMessage.miniMessage().deserialize(settings.string("inventory.title", "<dark_green>Wandering Merchant")),
                settings.material("inventory.header", "SUNFLOWER"),
                settings.material("inventory.decoration", "GRAY_STAINED_GLASS_PANE"), List.copyOf(slots));
    }

    static StockList parse(Path file, String id, YamlConfiguration yaml, Money money) {
        var config = new Settings.FileConfig(file, yaml);
        var result = new ArrayList<Definition>();
        var entries = yaml.getConfigurationSection("offers");
        if (entries != null) for (String key : entries.getKeys(false)) {
            identifier(key);
            String node = "offers." + key + ".";
            ItemStack item = item(config, node);
            int quantity = config.integer(node + "quantity", 1, 1, item.getMaxStackSize());
            int stock = config.integer(node + "stock", quantity, quantity, 1_000_000);
            if (stock % quantity != 0) throw config.bad(node + "stock", "Stock must be a multiple of bundle quantity.");
            boolean enabled = config.flag(node + "enabled", true);
            if (enabled && !yaml.contains(node + "price")) throw config.bad(node + "price", "An enabled offer requires an explicit price.");
            long price = config.money(node + "price", "0", money);
            String name = config.string(node + "name", key.replace('_', ' '));
            if (name.length() > 100) throw config.bad(node + "name", "Offer label is too long.");
            if (enabled) result.add(new Definition(id + "/" + key, name, item, quantity, price, stock));
        }
        return new StockList(config.flag("enabled", true), List.copyOf(result));
    }

    static ItemStack item(Settings.FileConfig config, String node) {
        var yaml = config.yaml();
        Object serialized = yaml.get(node + "item");
        ItemStack item;
        if (serialized instanceof ItemStack stack) item = stack.clone();
        else if (serialized instanceof String blob) {
            try { item = ItemStack.deserializeBytes(java.util.Base64.getDecoder().decode(blob)); }
            catch (RuntimeException e) { throw config.bad(node + "item", "Invalid serialized item."); }
        } else if (serialized == null) {
            item = new ItemStack(config.material(node + "material", ""));
        } else throw config.bad(node + "item", "Expected an item or base64 item data.");
        if (item.isEmpty() || item.getType().isAir()) throw config.bad(node + "item", "Empty stock item.");
        item.setAmount(1);
        return item;
    }

    static String identifier(String key) {
        if (!key.matches("[a-z0-9][a-z0-9_-]{0,47}")) throw new IllegalArgumentException("Invalid stock identifier " + key);
        return key;
    }
}
