package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import io.github.rokeydoess.rokeycore.MerchantStock.TradeCount;
import java.math.BigDecimal;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MerchantStockTest {
    @TempDir Path root;

    private MerchantStock.StockList list(String id, int size, boolean enabled) {
        return new MerchantStock.StockList(enabled, IntStream.range(0, size)
                .mapToObj(i -> new MerchantStock.Definition(id + "/" + i, id, null, 1, 100, 1)).toList());
    }

    private MerchantStock.Catalog catalog(boolean quotas, Map<String, ?> counts) {
        var ranges = new java.util.LinkedHashMap<String, TradeCount>();
        counts.forEach((id, value) -> ranges.put(id, TradeCount.parse(value.toString())));
        return new MerchantStock.Catalog(Map.of("junk", list("junk", 40, true), "tools", list("tools", 10, true),
                "paused", list("paused", 4, false)), quotas, 6, ranges, BigDecimal.ZERO, 0, 27, null,
                null, null, IntStream.range(9, 27).boxed().toList());
    }

    @Test void perListDrawsAreDistinctAndRespectEachQuota() {
        var catalog = catalog(true, Map.of("junk", 10, "tools", 4, "paused", 3));
        catalog.validate(true, true);
        var random = new Random(42);
        Set<Set<MerchantStock.Definition>> samples = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            var draw = catalog.select(null, random);
            assertEquals(14, draw.size());
            assertEquals(14, new HashSet<>(draw).size());
            assertEquals(10, draw.stream().filter(d -> d.name().equals("junk")).count());
            assertEquals(4, draw.stream().filter(d -> d.name().equals("tools")).count());
            samples.add(Set.copyOf(draw));
        }
        assertTrue(samples.size() > 1);
        assertEquals(10, catalog.select("junk", random).size());
        assertEquals(4, catalog.select("tools", random).size());
        assertEquals(6, catalog(false, Map.of("junk", 10)).select(null, random).size());
    }

    @Test void inclusiveRangesRollIndependentlyIncludingZero() {
        var catalog = catalog(true, Map.of("junk", "0-2", "tools", "0-2"));
        catalog.validate(true, true);
        assertEquals(new TradeCount(0, 4), catalog.tradeCount());
        var random = new Random(236);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            var draw = catalog.select(null, random);
            long tools = draw.stream().filter(def -> def.name().equals("tools")).count();
            long junk = draw.size() - tools;
            assertTrue(tools <= 2 && junk <= 2);
            assertEquals(draw.size(), new HashSet<>(draw).size());
            seen.add(junk + "/" + tools);
        }
        assertEquals(9, seen.size());
        var mixed = catalog(true, Map.of("junk", 10, "tools", "0-2"));
        assertEquals("10-12", mixed.tradeCount().toString());
        for (int i = 0; i < 40; i++)
            assertEquals(10, mixed.select(null, random).stream().filter(def -> def.name().equals("junk")).count());
    }

    @Test void validatesRangeBoundsAndMaximumCapacity() {
        for (String text : List.of("-1", "4-1", "0-46", "0-", "2.0", "1-2-3", ""))
            assertThrows(IllegalArgumentException.class, () -> TradeCount.parse(text));
        assertEquals(10, TradeCount.parse("10").setting());
        assertEquals("0-2", TradeCount.parse("0-2").setting());
        assertThrows(IllegalArgumentException.class, () -> catalog(true, Map.of("tools", "0-11")).validate(true, true));
        assertThrows(IllegalArgumentException.class, () -> catalog(true, Map.of("junk", 17, "tools", "0-2")).validate(true, true));
    }

    @Test void rejectsUnfillableDraws() {
        for (var counts : List.of(Map.of("junk", 19), Map.of("tools", 11), Map.of("missing", 1),
                Map.of("paused", 1), Map.of("junk", 10, "tools", 9))) {
            assertThrows(IllegalArgumentException.class, () -> catalog(true, counts).validate(true, true));
        }
    }

    @Test void seedsAnEmptyStockDirectoryAndInstallsMatchingCounts() throws Exception {
        Files.createDirectory(root.resolve("stock-lists"));
        MerchantDefaults.prepare(root);
        var config = Settings.file(root, "merchants");
        assertEquals("quotas", config.yaml().getString("selection"));
        assertEquals(Set.copyOf(MerchantDefaults.LISTS), config.yaml().getConfigurationSection("quotas").getKeys(false));
        int min = 0, max = 0;
        for (String id : MerchantDefaults.LISTS) {
            var count = TradeCount.parse(config.yaml().getString("quotas." + id));
            var stock = Settings.yaml(root.resolve("stock-lists/" + id + ".yml"));
            assertTrue(count.max() > 0 && count.max() <= stock.getConfigurationSection("offers").getKeys(false).size());
            min += count.min();
            max += count.max();
        }
        assertEquals(22, min);
        assertEquals(26, max);
        assertTrue(max + 9 <= config.yaml().getInt("inventory.size"));
    }

    @Test void bundledOffersHaveDistinctOrdinaryItemsAndPositiveBundlePrices() throws Exception {
        MerchantDefaults.prepare(root);
        var directory = root.resolve("stock-lists");
        var materials = new HashSet<String>();
        for (String id : MerchantDefaults.LISTS) {
            var yaml = Settings.yaml(directory.resolve(id + ".yml"));
            assertTrue(yaml.getBoolean("enabled"));
            var offers = yaml.getConfigurationSection("offers");
            assertTrue(offers.getKeys(false).size() >= 20);
            for (String key : offers.getKeys(false)) {
                var row = offers.getConfigurationSection(key);
                String material = row.getString("material");
                assertTrue(materials.add(material), material);
                assertNotNull(Material.valueOf(material));
                assertFalse(material.matches(".*(NETHERITE|DIAMOND|ELYTRA|MACE|TRIDENT|TOTEM_OF_UNDYING).*"), material);
                assertTrue(MoneyTest.MONEY.parse(row.getString("price")) > 0);
                int quantity = row.getInt("quantity");
                assertTrue(quantity > 0 && row.getInt("stock") >= quantity);
                assertEquals(0, row.getInt("stock") % quantity);
            }
        }
        assertTrue(materials.size() >= 300);
    }

    private void legacy() throws Exception {
        Files.createDirectories(root.resolve("stock-lists"));
        for (String file : List.of("merchants", "general")) {
            try (var stream = getClass().getResourceAsStream("/legacy/" + file + ".yml")) {
                Files.copy(stream, root.resolve(file.equals("general") ? "stock-lists/general.yml" : "merchants.yml"));
            }
        }
    }

    @Test void upgradesOnlyTheUntouchedDemoAndDoesNotReseedDeletedLists() throws Exception {
        legacy();
        MerchantDefaults.prepare(root);
        var settings = Settings.file(root, "merchants");
        assertEquals("quotas", settings.yaml().getString("selection"));
        assertEquals(10, settings.yaml().getInt("quotas.junk"));
        assertTrue(Files.exists(root.resolve("stock-lists/general.yml")));
        var junk = root.resolve("stock-lists/junk.yml");
        Files.delete(junk);
        MerchantDefaults.prepare(root);
        assertFalse(Files.exists(junk));
    }

    @Test void preservesCustomListsAndSettings() throws Exception {
        legacy();
        var custom = root.resolve("stock-lists/general.yml");
        String original = Files.readString(custom) + "# Custom prices\n";
        Files.writeString(custom, original);
        MerchantDefaults.prepare(root);
        assertEquals("combined", Settings.file(root, "merchants").yaml().getString("selection"));
        assertEquals(MerchantDefaults.LISTS, MerchantDefaults.missing(custom.getParent()));
        MerchantDefaults.install(custom.getParent(), MerchantDefaults.LISTS);
        assertTrue(MerchantDefaults.missing(custom.getParent()).isEmpty());
        assertThrows(FileAlreadyExistsException.class, () -> MerchantDefaults.install(custom.getParent(), List.of("junk")));
        assertEquals(original, Files.readString(custom));
    }
}
