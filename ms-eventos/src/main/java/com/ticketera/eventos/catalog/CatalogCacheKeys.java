package com.ticketera.eventos.catalog;

import java.util.OptionalLong;

/**
 * Espacio de claves Redis del catálogo público. Las entradas se versionan con la generación
 * de PostgreSQL: {@code eventos:catalog:g:<generación>:<resto>}. La clave de generación en
 * Redis es solo una marca de propagación y no reemplaza a PostgreSQL como autoridad.
 */
public final class CatalogCacheKeys {

    public static final String GENERATION_KEY = "eventos:catalog:generation";
    static final String ENTRY_PREFIX = "eventos:catalog:g:";
    static final String ENTRY_PATTERN = ENTRY_PREFIX + "*";

    private CatalogCacheKeys() {
    }

    /** Prefijo de las entradas cacheadas bajo una generación. */
    public static String entryPrefix(long generation) {
        return ENTRY_PREFIX + generation + ":";
    }

    /** Página del listado público; page y size se validan antes de formar la clave. */
    public static String listKey(long generation, int page, int size) {
        return entryPrefix(generation) + "list:" + page + ":" + size;
    }

    /** Detalle público de un evento. */
    public static String detailKey(long generation, String eventId) {
        return entryPrefix(generation) + "detail:" + eventId;
    }

    /** Generación de una clave de entrada, o vacío si la clave no sigue el formato. */
    static OptionalLong generationOf(String key) {
        if (key == null || !key.startsWith(ENTRY_PREFIX)) {
            return OptionalLong.empty();
        }
        int end = key.indexOf(':', ENTRY_PREFIX.length());
        if (end <= ENTRY_PREFIX.length()) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(key.substring(ENTRY_PREFIX.length(), end)));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    /** Una entrada es obsoleta si pertenece a una generación anterior a la indicada. */
    static boolean isStale(String key, long currentGeneration) {
        OptionalLong generation = generationOf(key);
        return generation.isPresent() && generation.getAsLong() < currentGeneration;
    }
}
