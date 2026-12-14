package com.makar.utopia.shop;

import java.util.OptionalInt;
import java.util.function.IntPredicate;

final class TraderFloor {
    private TraderFloor() { }

    static OptionalInt find(int base, int radius, IntPredicate fits) {
        if (fits.test(base)) return OptionalInt.of(base);
        for (int offset = 1; offset <= radius; offset++) {
            if (fits.test(base + offset)) return OptionalInt.of(base + offset);
            if (fits.test(base - offset)) return OptionalInt.of(base - offset);
        }
        return OptionalInt.empty();
    }
}
