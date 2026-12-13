package com.ticketera.eventos.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PriceNormalizerTest {

    @ParameterizedTest
    @CsvSource({
            "0.005, 0.01",
            "1.234, 1.23",
            "1500.755, 1500.76"
    })
    void normalizesPositivePricesUsingHalfUp(String input, String expected) {
        assertEquals(new BigDecimal(expected), PriceNormalizer.normalize(input));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.004", "0", "-1"})
    void rejectsPricesThatAreNotPositiveAfterNormalization(String input) {
        assertThrows(IllegalArgumentException.class, () -> PriceNormalizer.normalize(input));
    }
}
