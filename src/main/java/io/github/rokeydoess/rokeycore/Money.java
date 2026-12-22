package io.github.rokeydoess.rokeycore;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

public record Money(Unit gold, Unit silver, Unit copper, boolean showZero) {
    // At this cap adjacent copper values remain well separated as Vault doubles.
    public static final long LIMIT = 1_000_000_000_000L;
    private static final Pattern NUMERIC = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
    private static final Pattern TOKEN = Pattern.compile("([0-9]+)\\s*([a-zA-Z]+)\\s*");

    public record Unit(String abbreviation, TextColor color) {}

    public Money {
        var names = new HashSet<String>();
        for (Unit unit : new Unit[]{gold, silver, copper}) {
            if (!unit.abbreviation.matches("[A-Za-z]+")
                    || !names.add(unit.abbreviation.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Currency abbreviations must be unique ASCII letters.");
            }
        }
    }

    public long parse(String input) {
        String value = input.strip();
        if (value.length() > 96) throw invalid();
        if (NUMERIC.matcher(value).matches()) return exactSilver(new BigDecimal(value));
        var matcher = TOKEN.matcher(value);
        var used = new HashSet<String>();
        long sum = 0;
        int end = 0;
        try {
            while (matcher.find()) {
                String unit = matcher.group(2).toLowerCase(Locale.ROOT);
                if (matcher.start() != end || !used.add(unit)) throw invalid();
                long multiplier;
                if (unit.equalsIgnoreCase(gold.abbreviation)) multiplier = 10_000;
                else if (unit.equalsIgnoreCase(silver.abbreviation)) multiplier = 100;
                else if (unit.equalsIgnoreCase(copper.abbreviation)) multiplier = 1;
                else throw invalid();
                sum = Math.addExact(sum, Math.multiplyExact(Long.parseLong(matcher.group(1)), multiplier));
                end = matcher.end();
            }
        } catch (ArithmeticException | NumberFormatException e) {
            throw invalid();
        }
        if (end == 0 || end != value.length()) throw invalid();
        return checked(sum);
    }

    public static long exactSilver(BigDecimal amount) {
        try {
            return checked(amount.movePointRight(2).longValueExact());
        } catch (ArithmeticException e) {
            throw invalid();
        }
    }

    public static long fromVault(double amount) {
        if (!Double.isFinite(amount) || amount < 0) throw invalid();
        BigDecimal decimal = BigDecimal.valueOf(amount);
        BigDecimal cents = decimal.setScale(2, RoundingMode.HALF_UP);
        // Allow only the representational noise of double calculations near a copper value.
        BigDecimal tolerance = BigDecimal.valueOf(Math.ulp(amount)).multiply(BigDecimal.TWO)
                .min(new BigDecimal("0.00001"));
        if ((amount > 0 && cents.signum() == 0) || decimal.subtract(cents).abs().compareTo(tolerance) > 0) throw invalid();
        return exactSilver(cents);
    }

    public static double toVault(long copper) {
        return copper / 100.0;
    }

    private static long checked(long copper) {
        if (copper < 0 || copper > LIMIT) throw invalid();
        return copper;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Use a nonnegative amount at whole-copper precision within the currency limit.");
    }

    public String plain(long amount) { return plain(BigInteger.valueOf(amount)); }

    public String plain(BigInteger amount) {
        return plain(new BigDecimal(amount));
    }

    String plain(BigDecimal amount) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(component(amount));
    }

    public Component component(long amount) { return component(BigInteger.valueOf(amount)); }

    public Component component(BigInteger amount) { return component(new BigDecimal(amount)); }

    Component formatSilver(BigDecimal silver) {
        return component(silver.movePointRight(2));
    }

    Component formatVault(double amount) {
        long copper;
        try {
            copper = fromVault(Math.abs(amount));
        } catch (IllegalArgumentException e) {
            // Accrued earnings can have finer precision than a deposit.
            return formatSilver(BigDecimal.valueOf(amount));
        }
        return component(amount < 0 ? -copper : copper);
    }

    private Component component(BigDecimal amount) {
        var goldParts = amount.abs().divideAndRemainder(BigDecimal.valueOf(10_000));
        var silverParts = goldParts[1].divideAndRemainder(BigDecimal.valueOf(100));
        BigDecimal[] values = {goldParts[0], silverParts[0], silverParts[1]};
        Unit[] units = {gold, silver, copper};
        Component result = Component.empty();
        boolean first = true;
        for (int i = 0; i < units.length; i++) {
            if (!showZero && values[i].signum() == 0 && (i != 2 || !first)) continue;
            String prefix = first ? (amount.signum() < 0 ? "-" : "") : " ";
            result = result.append(Component.text(prefix + values[i].stripTrailingZeros().toPlainString() + units[i].abbreviation,
                    units[i].color));
            first = false;
        }
        return result;
    }
}
