package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class GameplayRulesTest {
    @Test
    void merchantBulkRespectsStockAndNativeStackLimits() {
        assertEquals(1, MerchantStock.bundleCount(64, 16, 128, false));
        assertEquals(4, MerchantStock.bundleCount(64, 16, 128, true));
        assertEquals(2, MerchantStock.bundleCount(64, 16, 32, true));
        assertEquals(1, MerchantStock.bundleCount(1, 1, 32, true));
        assertEquals(0, MerchantStock.bundleCount(64, 16, 0, true));
    }

    @Test
    void merchantPricesStayAtWholeCopperPrecisionWithinRoundedBounds() {
        assertArrayEquals(new long[]{8500, 11500}, MerchantStock.bounds(10_000, BigDecimal.valueOf(15)));
        assertArrayEquals(new long[]{4, 5}, MerchantStock.bounds(4, BigDecimal.valueOf(12.5)));
        assertArrayEquals(new long[]{125, 125}, MerchantStock.bounds(125, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> MerchantStock.bounds(Money.LIMIT, BigDecimal.ONE));
    }

    @Test
    void regionIncludesTheBoundaryAndDistinguishesCircleFromSquare() {
        assertTrue(SpawnProtection.contains(3, 4, 5, false));
        assertFalse(SpawnProtection.contains(4, 4, 5, false));
        assertTrue(SpawnProtection.contains(4, 4, 5, true));
        assertFalse(SpawnProtection.contains(5.0001, 0, 5, true));
    }

    @Test
    void travelLoadsAllChunksTouchedByTheStandingPlayer() {
        var corner = Travel.standingSpace(new org.bukkit.Location(null, 0, 65.5, -16));
        assertEquals(-1, Travel.firstChunk(corner.getMinX()));
        assertEquals(0, Travel.lastChunk(corner.getMaxX()));
        assertEquals(-2, Travel.firstChunk(corner.getMinZ()));
        assertEquals(-1, Travel.lastChunk(corner.getMaxZ()));
        assertEquals(67.3, corner.getMaxY(), 0.0001);
        assertEquals(-1, Travel.lastChunk(0));
        assertEquals(0, Travel.lastChunk(16));
    }

    @Test
    void calendarPeriodsHonorZoneAndDaylightSavingTime() {
        var zone = ZoneId.of("America/Los_Angeles");
        var now = Instant.parse("2026-03-10T13:00:00Z");
        assertEquals(Instant.parse("2026-03-10T07:00:00Z").toEpochMilli(), EconomyCommands.since("today", zone, now));
        assertEquals(Instant.parse("2026-03-04T08:00:00Z").toEpochMilli(), EconomyCommands.since("7d", zone, now));
    }
}
