package com.ticketera.eventos.catalog;

import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Avanza la marca de generación en Redis sin retroceder y elimina las entradas de
 * generaciones anteriores. Las lecturas del catálogo consultan la generación en PostgreSQL,
 * por lo que las entradas viejas ya no se leen; borrarlas libera memoria antes del TTL.
 */
@Component
public class RedisCatalogCachePropagator implements CatalogCachePropagator {

    private static final int BATCH_SIZE = 500;

    // Máximo atómico: una reentrega o una notificación fuera de orden nunca baja la marca.
    private static final RedisScript<Long> ADVANCE_GENERATION = RedisScript.of("""
            local current = tonumber(redis.call('GET', KEYS[1]) or '0')
            local target = tonumber(ARGV[1])
            if target > current then
              redis.call('SET', KEYS[1], ARGV[1])
              return target
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisCatalogCachePropagator(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public long propagate(long generation) {
        Long effective = redisTemplate.execute(
                ADVANCE_GENERATION, List.of(CatalogCacheKeys.GENERATION_KEY), Long.toString(generation));
        if (effective == null) {
            throw new IllegalStateException("Redis no devolvió la generación del catálogo.");
        }
        deleteEntriesOlderThan(effective);
        return effective;
    }

    private void deleteEntriesOlderThan(long generation) {
        redisTemplate.execute((RedisCallback<Void>) connection -> {
            ScanOptions options = ScanOptions.scanOptions()
                    .match(CatalogCacheKeys.ENTRY_PATTERN)
                    .count(BATCH_SIZE)
                    .build();
            List<byte[]> stale = new ArrayList<>();
            try (Cursor<byte[]> cursor = connection.keyCommands().scan(options)) {
                while (cursor.hasNext()) {
                    byte[] key = cursor.next();
                    if (CatalogCacheKeys.isStale(new String(key, StandardCharsets.UTF_8), generation)) {
                        stale.add(key);
                        if (stale.size() >= BATCH_SIZE) {
                            delete(connection, stale);
                        }
                    }
                }
            }
            delete(connection, stale);
            return null;
        });
    }

    private static void delete(RedisConnection connection, List<byte[]> keys) {
        if (!keys.isEmpty()) {
            connection.keyCommands().del(keys.toArray(byte[][]::new));
            keys.clear();
        }
    }
}
