package com.ticketera.eventos.catalog;

import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventDetail;
import com.ticketera.eventos.catalog.PublicCatalogCache.CachedEventPage;
import com.ticketera.eventos.catalog.PublicCatalogCache.Lookup;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader.DetailSnapshot;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader.ListSnapshot;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.InvalidRequestException;
import com.ticketera.eventos.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicCatalogReaderTest {

    private static final ZoneOffset ART = ZoneOffset.ofHours(-3);
    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ART);
    private static final Duration DETAIL_TTL = Duration.ofMinutes(20);

    @Mock private EventService eventService;
    @Mock private CatalogGenerationReader generationReader;
    @Mock private PublicCatalogSnapshotLoader loader;
    @Mock private PublicCatalogCache cache;

    private PublicCatalogReader reader;

    @BeforeEach
    void setUp() {
        reader = reader(true);
    }

    private PublicCatalogReader reader(boolean enabled) {
        return new PublicCatalogReader(eventService, new CatalogCacheSettings(enabled, DETAIL_TTL),
                generationReader, loader, cache, CLOCK);
    }

    @Nested
    class Listing {

        @Test
        void disabledCacheUsesExistingFlowWithoutGenerationOrRedis() {
            Page<EventResponse> page = page(publicEvent("evt-1", 5));
            when(eventService.listEvents(1, 10, null, null)).thenReturn(page);

            assertSame(page, reader(false).listEvents(1, 10, null, null));

            verifyNoInteractions(generationReader, loader, cache);
        }

        @ParameterizedTest
        @CsvSource({"admin-1, ADMINISTRADOR", "owner-1, EVENT_OWNER"})
        void privateListingsAreNeverCached(String userId, String role) {
            Page<EventResponse> page = page(publicEvent("evt-1", 5));
            when(eventService.listEvents(1, 10, userId, List.of(role))).thenReturn(page);

            assertSame(page, reader.listEvents(1, 10, userId, List.of(role)));

            verifyNoInteractions(generationReader, loader, cache);
        }

        @Test
        void invalidPagingIsRejectedBeforeTouchingCache() {
            assertThrows(InvalidRequestException.class, () -> reader.listEvents(0, 10, null, null));
            assertThrows(InvalidRequestException.class, () -> reader.listEvents(1, null, null, null));

            verifyNoInteractions(generationReader, loader, cache, eventService);
        }

        @Test
        void hitReadsGenerationFirstAndDoesNotQueryEvents() {
            when(generationReader.current()).thenReturn(7L);
            when(cache.get("eventos:catalog:g:7:list:2:1", CachedEventPage.class)).thenReturn(Lookup.hit(
                    new CachedEventPage(List.of(PublicEventView.from(publicEvent("evt-2", 5))), 3)));

            Page<EventResponse> result = reader.listEvents(2, 1, "client-1", List.of("CLIENTE"));

            assertEquals(List.of("evt-2"), result.getContent().stream().map(EventResponse::getEventId).toList());
            assertEquals(1, result.getNumber());
            assertEquals(1, result.getSize());
            assertEquals(3, result.getTotalElements());
            assertEquals(3, result.getTotalPages());
            InOrder order = inOrder(generationReader, cache);
            order.verify(generationReader).current();
            order.verify(cache).get(anyString(), eq(CachedEventPage.class));
            verifyNoInteractions(loader, eventService);
            verify(cache, never()).put(anyString(), any(), any());
        }

        @Test
        void missStoresUnderSnapshotGenerationWithFixedTwoMinuteTtl() {
            when(generationReader.current()).thenReturn(7L);
            when(cache.get("eventos:catalog:g:7:list:1:10", CachedEventPage.class)).thenReturn(Lookup.miss());
            Page<EventResponse> page = page(publicEvent("evt-1", 5));
            // Un commit concurrente movió la generación entre el lookup y el snapshot.
            when(loader.loadPublicList(1, 10)).thenReturn(new ListSnapshot(8L, page));

            assertSame(page, reader.listEvents(1, 10, null, null));

            ArgumentCaptor<Object> value = ArgumentCaptor.forClass(Object.class);
            verify(cache).put(eq("eventos:catalog:g:8:list:1:10"), value.capture(), eq(Duration.ofMinutes(2)));
            CachedEventPage cached = (CachedEventPage) value.getValue();
            assertEquals(1, cached.totalElements());
            assertEquals("evt-1", cached.content().get(0).eventId());
        }

        @Test
        void failedLookupAnswersFromPostgresWithoutSecondRedisAttempt() {
            when(generationReader.current()).thenReturn(7L);
            when(cache.get(anyString(), eq(CachedEventPage.class))).thenReturn(Lookup.failed());
            Page<EventResponse> page = page(publicEvent("evt-1", 5));
            when(loader.loadPublicList(1, 10)).thenReturn(new ListSnapshot(7L, page));

            assertSame(page, reader.listEvents(1, 10, null, null));

            verify(cache, never()).put(anyString(), any(), any());
        }
    }

    @Nested
    class Detail {

        @Test
        void disabledCacheAndAdministratorUseExistingFlow() {
            EventResponse response = publicEvent("evt-1", 5);
            when(eventService.getEventDetail("evt-1", null, null)).thenReturn(response);
            when(eventService.getEventDetail("evt-1", "admin-1", List.of("ADMINISTRADOR"))).thenReturn(response);

            assertSame(response, reader(false).getEventDetail("evt-1", null, null));
            assertSame(response, reader.getEventDetail("evt-1", "admin-1", List.of("ADMINISTRADOR")));

            verifyNoInteractions(generationReader, loader, cache);
        }

        @Test
        void hitOfFutureEventReturnsCachedPublicView() {
            when(generationReader.current()).thenReturn(3L);
            when(cache.get("eventos:catalog:g:3:detail:evt-1", CachedEventDetail.class))
                    .thenReturn(Lookup.hit(cachedDetail("evt-1", 5, "owner-1")));

            EventResponse result = reader.getEventDetail("evt-1", "client-1", List.of("CLIENTE"));

            assertEquals("evt-1", result.getEventId());
            assertNull(result.getZones());
            assertNull(result.getConfigurationVersion());
            InOrder order = inOrder(generationReader, cache);
            order.verify(generationReader).current();
            order.verify(cache).get(anyString(), eq(CachedEventDetail.class));
            verifyNoInteractions(loader, eventService);
        }

        @ParameterizedTest
        @CsvSource({"0", "-1"})
        void hitOfEventThatAlreadyStartedIsNotFoundAndNotRecached(int minutesFromNow) {
            when(generationReader.current()).thenReturn(3L);
            when(cache.get(anyString(), eq(CachedEventDetail.class)))
                    .thenReturn(Lookup.hit(cachedDetail("evt-1", minutesFromNow, "owner-1")));

            assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-1", null, null));

            verifyNoInteractions(loader, eventService);
            verify(cache, never()).put(anyString(), any(), any());
        }

        @ParameterizedTest
        @CsvSource({"5", "-30"})
        void ownerGetsPrivateViewEvenWhenPublicEntryExistsAndAfterStart(int minutesFromNow) {
            EventResponse privateView = publicEvent("evt-1", minutesFromNow);
            privateView.setConfigurationVersion(2);
            when(generationReader.current()).thenReturn(3L);
            when(cache.get(anyString(), eq(CachedEventDetail.class)))
                    .thenReturn(Lookup.hit(cachedDetail("evt-1", minutesFromNow, "owner-1")));
            when(eventService.getEventDetail("evt-1", "owner-1", List.of("EVENT_OWNER"))).thenReturn(privateView);

            assertSame(privateView, reader.getEventDetail("evt-1", "owner-1", List.of("EVENT_OWNER")));

            verifyNoInteractions(loader);
            verify(cache, never()).put(anyString(), any(), any());
        }

        @Test
        void missStoresPublicViewUnderSnapshotGenerationWithDetailTtl() {
            EventResponse view = publicEvent("evt-1", 5);
            when(generationReader.current()).thenReturn(3L);
            when(cache.get("eventos:catalog:g:3:detail:evt-1", CachedEventDetail.class)).thenReturn(Lookup.miss());
            when(loader.loadDetail("evt-1")).thenReturn(new DetailSnapshot(4L, "owner-1", view));

            assertSame(view, reader.getEventDetail("evt-1", null, null));

            ArgumentCaptor<Object> value = ArgumentCaptor.forClass(Object.class);
            verify(cache).put(eq("eventos:catalog:g:4:detail:evt-1"), value.capture(), eq(DETAIL_TTL));
            CachedEventDetail cached = (CachedEventDetail) value.getValue();
            assertEquals("owner-1", cached.ownerId());
            assertEquals("evt-1", cached.event().eventId());
        }

        @Test
        void missOfMissingUnpublishedOrStartedEventIsNotFoundAndNotCached() {
            when(generationReader.current()).thenReturn(3L);
            when(cache.get(anyString(), eq(CachedEventDetail.class))).thenReturn(Lookup.miss());
            when(loader.loadDetail("evt-1")).thenReturn(new DetailSnapshot(3L, "owner-1", null));

            assertThrows(EventNotFoundException.class, () -> reader.getEventDetail("evt-1", "client-1", List.of("CLIENTE")));

            verify(cache, never()).put(anyString(), any(), any());
            verifyNoInteractions(eventService);
        }

        @Test
        void missForOwnerReturnsPrivateViewWithoutCaching() {
            EventResponse privateView = publicEvent("evt-1", 5);
            when(generationReader.current()).thenReturn(3L);
            when(cache.get(anyString(), eq(CachedEventDetail.class))).thenReturn(Lookup.miss());
            when(loader.loadDetail("evt-1")).thenReturn(new DetailSnapshot(3L, "owner-1", publicEvent("evt-1", 5)));
            when(eventService.getEventDetail("evt-1", "owner-1", List.of("EVENT_OWNER"))).thenReturn(privateView);

            assertSame(privateView, reader.getEventDetail("evt-1", "owner-1", List.of("EVENT_OWNER")));

            verify(cache, never()).put(anyString(), any(), any());
        }

        @Test
        void failedLookupAnswersFromPostgresWithoutSecondRedisAttempt() {
            EventResponse view = publicEvent("evt-1", 5);
            when(generationReader.current()).thenReturn(3L);
            when(cache.get(anyString(), eq(CachedEventDetail.class))).thenReturn(Lookup.failed());
            when(loader.loadDetail("evt-1")).thenReturn(new DetailSnapshot(3L, "owner-1", view));

            assertSame(view, reader.getEventDetail("evt-1", null, null));

            verify(cache, never()).put(anyString(), any(), any());
        }
    }

    private static Page<EventResponse> page(EventResponse... events) {
        return new PageImpl<>(List.of(events), PageRequest.of(0, 10, Sort.by("startsAt").ascending()), events.length);
    }

    private static CachedEventDetail cachedDetail(String eventId, int minutesFromNow, String ownerId) {
        return new CachedEventDetail(PublicEventView.from(publicEvent(eventId, minutesFromNow)), ownerId);
    }

    private static EventResponse publicEvent(String eventId, int minutesFromNow) {
        EventResponse response = new EventResponse();
        response.setEventId(eventId);
        response.setName("Evento");
        response.setDescription("Descripción");
        response.setType("CONCIERTO");
        response.setCategoryId("MUSICA");
        response.setParticipants(List.of("Artista"));
        response.setStartsAt(OffsetDateTime.ofInstant(NOW, ART).plusMinutes(minutesFromNow).toString());
        response.setLocation("Córdoba");
        response.setStatus("PUBLICADO");
        return response;
    }
}
