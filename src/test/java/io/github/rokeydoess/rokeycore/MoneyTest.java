package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import net.kyori.adventure.text.format.NamedTextColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {
    static final Money MONEY = new Money(new Money.Unit("g", NamedTextColor.GOLD),
            new Money.Unit("s", NamedTextColor.GRAY), new Money.Unit("c", NamedTextColor.RED), false);

    @ParameterizedTest
    @CsvSource({"0,0,0c", "0.01,1,1c", "100,10000,1g", "25.50,2550,25s 50c", "'2g 50s',25000,2g 50s",
            "12g45s30c,124530,12g 45s 30c", "'12g 45s 30c',124530,12g 45s 30c", "1247.83,124783,12g 47s 83c",
            "50C,50,50c", "0.0100,1,1c"})
    void parsesAndFormats(String input, long copper, String plain) {
        assertEquals(copper, MONEY.parse(input));
        assertEquals(plain, MONEY.plain(copper));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-1", "1.001", "1e4", "+5", "1s1s", "1g,50s", "1.5g",
            "2z", "9999999999999999999999g", "10000000000.01", "1s x", "0x3", "NaN"})
    void rejectsMalformedInput(String value) {
        assertThrows(IllegalArgumentException.class, () -> MONEY.parse(value));
    }

    @Test
    void rejectsRealSubCopperAndHandlesFloatingPointNoise() {
        assertEquals(21, Money.fromVault(0.07 * 3));
        assertEquals(29, Money.fromVault(0.58 * 0.5));
        assertEquals(30, Money.fromVault(0.1 + 0.2));
        for (double amount : new double[]{-1, Double.MIN_VALUE, Double.NaN, Double.POSITIVE_INFINITY,
                0.001, 0.00999, 0.015, 10_000_000_000.01}) {
            assertThrows(IllegalArgumentException.class, () -> Money.fromVault(amount), Double.toString(amount));
        }
    }

    @Test
    void roundTripsCopperAtVaultCap() {
        for (long amount = Money.LIMIT - 1000; amount <= Money.LIMIT; amount++)
            assertEquals(amount, Money.fromVault(Money.toVault(amount)));
    }

    @Test
    void formatsNegativeAmountsAndZeroDenominations() {
        assertEquals("-1g 25s 75c", MONEY.plain(-12575));
        var all = new Money(MONEY.gold(), MONEY.silver(), MONEY.copper(), true);
        assertEquals("1g 0s 0c", all.plain(10_000));
    }

    @Test
    void formatsFractionalCopperWithConfiguredDenominations() {
        assertEquals("43.2c", MONEY.plain(new BigDecimal("43.200")));
        assertEquals("1g 25s 75.6c", MONEY.plain(new BigDecimal("12575.6")));
        assertEquals("-0.6c", MONEY.plain(new BigDecimal("-0.6")));
        var custom = new Money(MONEY.gold(), MONEY.silver(), new Money.Unit("cp", NamedTextColor.RED), true);
        assertEquals("0g 0s 0.6cp", custom.plain(new BigDecimal("0.6")));
    }
}
