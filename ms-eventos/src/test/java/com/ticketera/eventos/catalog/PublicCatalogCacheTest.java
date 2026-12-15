package com.ticketera.eventos.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventDetail;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventPage;
import com.ticketera.eventos.catalog.PublicCatalogCache.Lookup;
import com.ticketera.eventos.dto.EventResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicCatalogCacheTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> values;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private PublicCatalogCache cache;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(values);
        cache = new PublicCatalogCache(redisTemplate, objectMapper);
    }

    @Test
    void absentKeyIsMissAndStoredValueIsHit() {
        when(values.get("ausente")).thenReturn(null);
        when(values.get("presente")).thenReturn("{\"content\":[],\"totalElements\":4}");

        assertEquals(Lookup.State.MISS, cache.get("ausente", CachedEventPage.class).state());
        Lookup<CachedEventPage> hit = cache.get("presente", CachedEventPage.class);
        assertEquals(Lookup.State.HIT, hit.state());
        assertEquals(4, hit.value().totalElements());
    }

    @Test
    void redisErrorOnReadIsReportedAsFailedWithoutThrowing() {
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("caído"));

        assertEquals(Lookup.State.FAILED, cache.get("k", CachedEventPage.class).state());
    }

    @Test
    void unreadableEntryIsTreatedAsMiss() {
        when(values.get("k")).thenReturn("{no es json");

        assertEquals(Lookup.State.MISS, cache.get("k", CachedEventPage.class).state());
    }

    @Test
    void storedJsonContainsOnlyPublicFields() throws Exception {
        CachedEventDetail detail = new CachedEventDetail(PublicEventView.from(publicResponse()), "owner-1");

        cache.put("k", detail, Duration.ofMinutes(15));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq("k"), json.capture(), eq(Duration.ofMinutes(15)));
        for (String privateField : List.of("zones", "priceARS", "seatNumbers", "capacity", "configurationVersion")) {
            assertFalse(json.getValue().contains(privateField), privateField);
        }
        assertEquals(detail, objectMapper.readValue(json.getValue(), CachedEventDetail.class));
    }

    @Test
    void redisErrorOnWriteIsSwallowed() {
        doThrow(new RedisConnectionFailureException("caído")).when(values).set(anyString(), anyString(), any(Duration.class));

        assertDoesNotThrow(() -> cache.put("k", new CachedEventPage(List.of(), 0), Duration.ofMinutes(2)));
    }

    @Test
    void privateResponsesCannotBecomeCacheableViews() {
        EventResponse withZones = publicResponse();
        withZones.setZones(List.of(new EventResponse.ZoneResponse()));
        EventResponse withVersion = publicResponse();
        withVersion.setConfigurationVersion(1);

        assertThrows(IllegalArgumentException.class, () -> PublicEventView.from(withZones));
        assertThrows(IllegalArgumentException.class, () -> PublicEventView.from(withVersion));
    }

    private static EventResponse publicResponse() {
        EventResponse response = new EventResponse();
        response.setEventId("evt-1");
        response.setName("Evento");
        response.setDescription("Descripción");
        response.setType("CONCIERTO");
        response.setCategoryId("MUSICA");
        response.setParticipants(List.of("Artista"));
        response.setStartsAt("2027-01-10T21:00-03:00");
        response.setLocation("Córdoba");
        response.setStatus("PUBLICADO");
        return response;
    }
}
