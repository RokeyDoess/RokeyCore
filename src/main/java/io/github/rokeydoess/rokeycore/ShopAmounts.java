package io.github.rokeydoess.rokeycore;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Whole-copper quote for a QuickShop trade, after quantity and discount adjustments. */
record ShopAmounts(long gross, long surcharge, long deduction) {
    static ShopAmounts quote(double silver, double payerRate, double recipientRate) {
        if (!Double.isFinite(silver) || silver < 0) throw invalid();
        long gross = Money.exactSilver(BigDecimal.valueOf(silver).setScale(2, RoundingMode.HALF_UP));
        if (silver > 0 && gross == 0) throw invalid();
        var quote = new ShopAmounts(gross, tax(gross, payerRate), tax(gross, recipientRate));
        if (gross + quote.surcharge > Money.LIMIT) throw invalid();
        quote.verify();
        return quote;
    }

    private static long tax(long gross, double rate) {
        if (!Double.isFinite(rate) || rate < 0 || rate > 1) throw invalid();
        return BigDecimal.valueOf(rate).multiply(BigDecimal.valueOf(gross))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    double payerRate() { return surcharge == 0 ? 0 : (double) surcharge / gross; }
    double recipientRate() { return deduction == 0 ? 0 : (double) deduction / gross; }

    // QuickShop 6.3 accepts rates, not amounts. Its DECIMAL32 intermediates can lose
    // copper on large trades. Reject an inexact split before inventory changes hands.
    private void verify() {
        var context = MathContext.DECIMAL32;
        var total = BigDecimal.valueOf(gross, 2);
        var extra = total.multiply(new BigDecimal(payerRate()), context);
        var net = deduction == 0 ? total : total.multiply(
                BigDecimal.ONE.subtract(new BigDecimal(recipientRate()), context), context);
        if (extra.compareTo(BigDecimal.valueOf(surcharge, 2)) != 0
                || net.compareTo(BigDecimal.valueOf(gross - deduction, 2)) != 0
                || total.subtract(net, context).compareTo(BigDecimal.valueOf(deduction, 2)) != 0)
            throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("This trade cannot be settled in whole copper. Try a different quantity.");
    }
}
