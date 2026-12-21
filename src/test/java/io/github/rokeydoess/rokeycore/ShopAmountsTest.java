package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ShopAmountsTest {
    @Test void roundsEachSideOncePerOrder() {
        assertEquals(new ShopAmounts(25, 1, 0), ShopAmounts.quote(.25, .05, 0));
        assertEquals(new ShopAmounts(25, 0, 1), ShopAmounts.quote(.25, 0, .05));
        assertEquals(new ShopAmounts(75, 4, 4), ShopAmounts.quote(.75, .05, .05));
        assertEquals(new ShopAmounts(12575, 629, 629), ShopAmounts.quote(125.75, .05, .05));
        assertEquals(new ShopAmounts(23, 1, 0), ShopAmounts.quote(.225, .05, 0));
        assertEquals(new ShopAmounts(1, 0, 0), ShopAmounts.quote(.01, .05, .05));
        assertEquals(new ShopAmounts(10, 1, 1), ShopAmounts.quote(.10, .05, .05));
        assertEquals(0, ShopAmounts.quote(0, .05, 0).payerRate());
        assertThrows(IllegalArgumentException.class, () -> Money.fromVault(.225));
    }

    @Test void rejectsUnrepresentableTradesBeforePayment() {
        for (double value : new double[]{-.01, .004, Double.NaN, Double.POSITIVE_INFINITY, 1e20})
            assertThrows(IllegalArgumentException.class, () -> ShopAmounts.quote(value, 0, 0));
        for (double rate : new double[]{-.01, 1.1, Double.NaN, Double.POSITIVE_INFINITY})
            assertThrows(IllegalArgumentException.class, () -> ShopAmounts.quote(1, rate, 0));
        assertThrows(IllegalArgumentException.class, () -> ShopAmounts.quote(1000000.01, 0, .05));
        assertThrows(IllegalArgumentException.class, () -> ShopAmounts.quote(Money.toVault(Money.LIMIT), .05, 0));
    }
}
