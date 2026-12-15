package com.ticketera.eventos.catalog;

import org.junit.jupiter.api.Test;

import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogCacheKeysTest {

    @Test
    void entryKeysCarryTheirGeneration() {
        String key = CatalogCacheKeys.entryPrefix(12) + "detail:evt-1";

        assertEquals("eventos:catalog:g:12:detail:evt-1", key);
        assertEquals(OptionalLong.of(12), CatalogCacheKeys.generationOf(key));
    }

    @Test
    void publicListingAndDetailKeysAreVersioned() {
        assertEquals("eventos:catalog:g:3:list:2:20", CatalogCacheKeys.listKey(3, 2, 20));
        assertEquals("eventos:catalog:g:3:detail:evt-1", CatalogCacheKeys.detailKey(3, "evt-1"));
        assertEquals(OptionalLong.of(3), CatalogCacheKeys.generationOf(CatalogCacheKeys.listKey(3, 2, 20)));
        assertTrue(CatalogCacheKeys.isStale(CatalogCacheKeys.detailKey(3, "evt-1"), 4));
    }

    @Test
    void onlyEntriesOfOlderGenerationsAreStale() {
        assertTrue(CatalogCacheKeys.isStale("eventos:catalog:g:4:list:1:20", 5));
        assertFalse(CatalogCacheKeys.isStale("eventos:catalog:g:5:list:1:20", 5));
        assertFalse(CatalogCacheKeys.isStale("eventos:catalog:g:6:list:1:20", 5));
    }

    @Test
    void keysOutsideTheEntryFormatAreNeverStale() {
        assertFalse(CatalogCacheKeys.isStale(CatalogCacheKeys.GENERATION_KEY, 5));
        assertFalse(CatalogCacheKeys.isStale("eventos:catalog:g:abc:list", 5));
        assertFalse(CatalogCacheKeys.isStale("eventos:catalog:g::list", 5));
        assertFalse(CatalogCacheKeys.isStale("eventos:catalog:g:3", 5));
        assertFalse(CatalogCacheKeys.isStale("otro:servicio:g:1:x", 5));
        assertFalse(CatalogCacheKeys.isStale(null, 5));
    }
}
