package com.ticketera.eventos.catalog;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Acceso a Redis para las vistas públicas. Ningún error de Redis se propaga: una lectura fallida
 * se informa como {@link Lookup.State#FAILED} para que el llamador consulte PostgreSQL, y una
 * escritura fallida solo se registra. Los logs llevan el tipo de error, sin datos de conexión.
 */
@Component
public class PublicCatalogCache {

    private static final Logger LOGGER = LoggerFactory.getLogger(PublicCatalogCache.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public PublicCatalogCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public <T> Lookup<T> get(String key, Class<T> type) {
        String json;
        try {
            json = redisTemplate.opsForValue().get(key);
        } catch (RuntimeException e) {
            LOGGER.warn("Falló la lectura de la caché del catálogo ({}); se consulta PostgreSQL.",
                    e.getClass().getSimpleName());
            return Lookup.failed();
        }
        if (json == null) {
            return Lookup.miss();
        }
        try {
            return Lookup.hit(objectMapper.readValue(json, type));
        } catch (JsonProcessingException e) {
            // Una entrada ilegible se trata como ausente y se reemplaza con datos de PostgreSQL.
            LOGGER.warn("Entrada ilegible en la caché del catálogo; se reconstruye desde PostgreSQL.");
            return Lookup.miss();
        }
    }

    public void put(String key, Object value, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException | RuntimeException e) {
            LOGGER.warn("No se pudo escribir en la caché del catálogo ({}).", e.getClass().getSimpleName());
        }
    }

    public record Lookup<T>(State state, T value) {

        public enum State { HIT, MISS, FAILED }

        static <T> Lookup<T> hit(T value) {
            return new Lookup<>(State.HIT, value);
        }

        static <T> Lookup<T> miss() {
            return new Lookup<>(State.MISS, null);
        }

        static <T> Lookup<T> failed() {
            return new Lookup<>(State.FAILED, null);
        }
    }

    /** Página pública cacheada: el número y tamaño forman parte de la clave. */
    public record CachedEventPage(List<PublicEventView> content, long totalElements) {
    }

    /** Detalle público cacheado; ownerId es interno y nunca se incluye en la respuesta. */
    public record CachedEventDetail(PublicEventView event, String ownerId) {
    }
}
