package com.ticketera.eventos.catalog;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuración de la caché del catálogo público. El rango del detalle proviene de OpenSpec
 * (spec event-catalog-cache, "Detalle de evento": entre 15 y 60 minutos; tarea 2.5:
 * "configurable entre 15 y 60 minutos"), no del valor inicial de 15 minutos.
 */
@Component
public class CatalogCacheSettings {

    /** TTL fijo de listados (spec: "Listado o búsqueda", 2 minutos). No es configurable. */
    public static final Duration LIST_TTL = Duration.ofMinutes(2);
    static final Duration MIN_DETAIL_TTL = Duration.ofMinutes(15);
    static final Duration MAX_DETAIL_TTL = Duration.ofMinutes(60);

    private final boolean enabled;
    private final Duration detailTtl;

    public CatalogCacheSettings(
            @Value("${catalog.cache.enabled:true}") boolean enabled,
            @Value("${catalog.cache.detail-ttl:15m}") Duration detailTtl) {
        if (detailTtl == null || detailTtl.compareTo(MIN_DETAIL_TTL) < 0 || detailTtl.compareTo(MAX_DETAIL_TTL) > 0) {
            throw new IllegalArgumentException(
                    "catalog.cache.detail-ttl debe estar entre 15 y 60 minutos, según event-catalog-cache.");
        }
        this.enabled = enabled;
        this.detailTtl = detailTtl;
    }

    public boolean enabled() {
        return enabled;
    }

    public Duration detailTtl() {
        return detailTtl;
    }
}
