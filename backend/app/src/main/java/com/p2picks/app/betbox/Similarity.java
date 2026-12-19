package com.p2picks.app.betbox;

/**
 * How alike two words are, 0 to 1: twice the matching characters over both lengths, matching by longest common runs
 * (the Ratcliff/Obershelp measure Python's difflib uses, which the prototype's thresholds were tuned with).
 */
final class Similarity {
    private Similarity() {}

    static double ratio(String a, String b) {
        if (a.isEmpty() && b.isEmpty()) return 1;
        return 2.0 * matches(a, 0, a.length(), b, 0, b.length()) / (a.length() + b.length());
    }

    private static int matches(String a, int aFrom, int aTo, String b, int bFrom, int bTo) {
        int bestLength = 0, bestA = aFrom, bestB = bFrom;
        for (int i = aFrom; i < aTo; i++) {
            for (int j = bFrom; j < bTo; j++) {
                int k = 0;
                while (i + k < aTo && j + k < bTo && a.charAt(i + k) == b.charAt(j + k)) k++;
                if (k > bestLength) {
                    bestLength = k;
                    bestA = i;
                    bestB = j;
                }
            }
        }
        if (bestLength == 0) return 0;
        return bestLength + matches(a, aFrom, bestA, b, bFrom, bestB)
                + matches(a, bestA + bestLength, aTo, b, bestB + bestLength, bTo);
    }
}
