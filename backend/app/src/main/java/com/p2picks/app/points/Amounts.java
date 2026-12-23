package com.p2picks.app.points;

import java.math.BigDecimal;
import java.math.BigInteger;

/** Points in words, for refusals: "1 point", "2.5 points", "12 points". */
public final class Amounts {
    private Amounts() {}

    public static String points(BigInteger cents) {
        String number = new BigDecimal(cents).movePointLeft(2).stripTrailingZeros().toPlainString();
        return number + (cents.equals(BigInteger.valueOf(100)) ? " point" : " points");
    }

    public static String points(long cents) {
        return points(BigInteger.valueOf(cents));
    }
}
