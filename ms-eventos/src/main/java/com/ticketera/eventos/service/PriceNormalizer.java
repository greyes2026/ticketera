package com.ticketera.eventos.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class PriceNormalizer {
    
    public static BigDecimal normalize(String priceStr) {
        if (priceStr == null || priceStr.trim().isEmpty()) {
            throw new IllegalArgumentException("Precio no puede estar vacío");
        }
        
        try {
            BigDecimal price = new BigDecimal(priceStr.trim());
            if (price.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("El precio debe ser positivo");
            }
            BigDecimal normalizedPrice = price.setScale(2, RoundingMode.HALF_UP);
            if (normalizedPrice.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("El precio debe ser positivo");
            }
            return normalizedPrice;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Formato de precio inválido");
        }
    }
}
