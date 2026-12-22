package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class CurrencyDisplayTest {
    private final Money money = MoneyTest.MONEY;

    @Test
    void usesExactRatesAndConfiguredUnits() {
        var custom = new Money(money.gold(), money.silver(), new Money.Unit("cp", NamedTextColor.AQUA), true);
        var rate = custom.formatSilver(new BigDecimal("100.006"));
        assertEquals(List.of(Component.text("1g", NamedTextColor.GOLD), Component.text(" 0s", NamedTextColor.GRAY),
                Component.text(" 0.6cp", NamedTextColor.AQUA)), rate.children());
        assertEquals(money.component(30), money.formatVault(0.1 + 0.2));
        assertEquals(money.formatSilver(new BigDecimal("-0.432")), money.formatVault(-0.432));
    }

    @Test
    void decoratesOnlyThePriceInTheConfiguredSignLayout() {
        var price = money.formatVault(125.75);
        var item = Component.text("1g 25s 75c");
        var stack = Component.text("Buy ", NamedTextColor.GREEN).append(item).append(Component.text(" / 64"));
        var lines = QuickShopBridge.colorPrices(List.of(stack, item), List.of("<price_amount>", "item"), price);
        assertEquals("Buy 1g 25s 75c / 64", PlainTextComponentSerializer.plainText().serialize(lines.getFirst()));
        assertEquals(NamedTextColor.GREEN, lines.getFirst().color());
        assertEquals(Component.text("Buy ", NamedTextColor.GREEN).append(price).append(Component.text(" / 64")).compact(),
                lines.getFirst().compact());
        assertEquals(item, lines.getLast());
    }

    @Test
    void avoidsPartialMatchesAndPreservesAlternativeFormats() {
        var lines = List.<Component>of(Component.text("125c"), Component.text("0.25c"), Component.text("$0.25"));
        assertEquals(lines, QuickShopBridge.colorPrices(lines, List.of("price", "<price_alone>", "price"), money.formatVault(0.25)));
        var zero = QuickShopBridge.colorPrices(List.of(Component.text("0c")), List.of("price"), money.formatVault(0));
        assertEquals(money.component(0).compact(), zero.getFirst().compact());
    }
}
