package com.ticketera.recomendaciones.service;

import com.ticketera.recomendaciones.events.CatalogEvent;
import com.ticketera.recomendaciones.events.CategoryResolution;
import com.ticketera.recomendaciones.events.EventCatalogClient;
import com.ticketera.recomendaciones.events.EventCategoriesClient;
import com.ticketera.recomendaciones.sales.SalesHistoryClient;
import com.ticketera.recomendaciones.sales.SalesHistoryException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RecommendationServiceTest {
    private static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");
    private final SalesHistoryClient sales = mock(SalesHistoryClient.class);
    private final EventCategoriesClient categories = mock(EventCategoriesClient.class);
    private final EventCatalogClient catalog = mock(EventCatalogClient.class);
    private final Clock clock = mock(Clock.class);
    private final RecommendationService service = new RecommendationService(sales, categories, catalog, clock);
    private final Authentication authentication =
            new UsernamePasswordAuthenticationToken("cliente", "jwt");

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(authentication);
        when(clock.instant()).thenReturn(NOW);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void filtraAntesDelPuntajeLosEventosIniciadosOEnElInstanteExacto() {
        history(List.of("comprado"), Map.of("comprado", "MUSICA"));
        when(catalog.fetchAll()).thenReturn(List.of(
                event("pasado", "MUSICA", NOW.minusNanos(1)),
                event("exacto", "MUSICA", NOW),
                event("futuro", "MUSICA", NOW.plusNanos(1))));

        assertThat(service.personalized(5).orElseThrow())
                .extracting(CatalogEvent::eventId).containsExactly("futuro");
    }

    @Test
    void ordenaBinariamenteConCategoriasUnicasYExcluyeSoloIdsDelHistorial() {
        history(List.of("reciente", "anterior", "otra"),
                Map.of("reciente", "MUSICA", "anterior", "MUSICA", "otra", "TEATRO"));
        CatalogEvent sameInstantDifferentOffset = event("a", "TEATRO", NOW.plusSeconds(20));
        sameInstantDifferentOffset = new CatalogEvent(sameInstantDifferentOffset.eventId(), "nombre", "descripcion",
                "tipo", "TEATRO", List.of(), sameInstantDifferentOffset.startsAt().withOffsetSameInstant(
                ZoneOffset.ofHours(-3)), "lugar", "PUBLICADO");
        when(catalog.fetchAll()).thenReturn(List.of(
                event("reciente", "MUSICA", NOW.plusSeconds(1)),
                event("no-devuelto-por-ventas", "DESCONOCIDA", NOW.plusSeconds(2)),
                event("z", "MUSICA", NOW.plusSeconds(20)),
                sameInstantDifferentOffset,
                event("mas-tarde", "MUSICA", NOW.plusSeconds(30)),
                event("cero", "OTROS", NOW.plusSeconds(40))));

        assertThat(service.personalized(5).orElseThrow()).extracting(CatalogEvent::eventId)
                .containsExactly("a", "z", "mas-tarde", "no-devuelto-por-ventas", "cero");
        assertThat(service.personalized(2).orElseThrow()).extracting(CatalogEvent::eventId)
                .containsExactly("a", "z");
    }

    @Test
    void comparaCategoriasLiteralmenteSinImponerTaxonomiaLocal() {
        history(List.of("comprado"), Map.of("comprado", "CATEGORIA_NUEVA"));
        when(catalog.fetchAll()).thenReturn(List.of(
                event("sin-coincidencia", "OTRA_CATEGORIA", NOW.plusSeconds(1)),
                event("coincidencia", "CATEGORIA_NUEVA", NOW.plusSeconds(2))));

        assertThat(service.personalized(2).orElseThrow()).extracting(CatalogEvent::eventId)
                .containsExactly("coincidencia", "sin-coincidencia");
    }

    @Test
    void noPersonalizaSiSoloHayCerosOCoincidenciasExcluidasOIniciadas() {
        history(List.of("comprado"), Map.of("comprado", "MUSICA"));
        when(catalog.fetchAll()).thenReturn(List.of(
                event("comprado", "MUSICA", NOW.plusSeconds(1)),
                event("iniciado", "MUSICA", NOW),
                event("cero", "DESCONOCIDA", NOW.plusSeconds(2))));

        assertThat(service.personalized(5)).isEmpty();
    }

    @Test
    void noPersonalizaConHistorialVacioFallidoOResolucionNoCompleta() {
        when(catalog.fetchAll()).thenReturn(List.of(event("futuro", "MUSICA", NOW.plusSeconds(1))));
        when(sales.purchasedEvents(authentication)).thenReturn(List.of());
        assertThat(service.personalized(5)).isEmpty();
        verify(categories, never()).resolve(List.of());

        when(sales.purchasedEvents(authentication))
                .thenThrow(new SalesHistoryException(SalesHistoryException.Reason.HTTP));
        assertThat(service.personalized(5)).isEmpty();

        doReturn(List.of("comprado")).when(sales).purchasedEvents(authentication);
        for (CategoryResolution.Status status : CategoryResolution.Status.values()) {
            if (status != CategoryResolution.Status.COMPLETE) {
                when(categories.resolve(List.of("comprado"))).thenReturn(new CategoryResolution(status, Map.of()));
                assertThat(service.personalized(5)).isEmpty();
            }
        }
    }

    @Test
    void consultaElRelojEnCadaSeleccion() {
        history(List.of("comprado"), Map.of("comprado", "MUSICA"));
        when(catalog.fetchAll()).thenReturn(List.of(event("futuro", "MUSICA", NOW.plusSeconds(1))));
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(1));

        assertThat(service.personalized(5).orElseThrow()).extracting(CatalogEvent::eventId)
                .containsExactly("futuro");
        assertThat(service.personalized(5)).isEmpty();
        verify(clock, times(2)).instant();
    }

    @Test
    void fallbackConHistorialVacioOrdenaFiltraPorTiempoYSinInvocarBatch() {
        when(sales.purchasedEvents(authentication)).thenReturn(List.of());
        CatalogEvent tie = event("a", "OTROS", NOW.plusSeconds(2));
        tie = new CatalogEvent(tie.eventId(), tie.name(), tie.description(), tie.type(), tie.categoryId(),
                tie.participants(), tie.startsAt().withOffsetSameInstant(ZoneOffset.ofHours(-3)),
                tie.location(), tie.status());
        when(catalog.fetchAll()).thenReturn(List.of(
                event("exacto", "MUSICA", NOW), event("pasado", "TEATRO", NOW.minusNanos(1)),
                event("z", "MUSICA", NOW.plusSeconds(2)), tie,
                event("antes", "OTROS", NOW.plusNanos(1))));

        var result = service.fallback(5);
        assertThat(result.historyAvailable()).isTrue();
        assertThat(result.events()).extracting(CatalogEvent::eventId).containsExactly("antes", "a", "z");
        verifyNoInteractions(categories);
    }

    @Test
    void fallbackConHistorialFallidoOInvalidoNoExcluyeCompras() {
        when(catalog.fetchAll()).thenReturn(List.of(event("comprado", "MUSICA", NOW.plusSeconds(1))));
        for (SalesHistoryException.Reason reason : SalesHistoryException.Reason.values()) {
            doThrow(new SalesHistoryException(reason)).when(sales).purchasedEvents(authentication);
            var result = service.fallback(5);
            assertThat(result.historyAvailable()).isFalse();
            assertThat(result.events()).extracting(CatalogEvent::eventId).containsExactly("comprado");
        }
        verifyNoInteractions(categories);
    }

    @Test
    void fallbackConBatchFallidoOIncompletoExcluyeSoloIdsDevueltosPorVentas() {
        List<String> ids = List.of("comprado");
        when(sales.purchasedEvents(authentication)).thenReturn(ids);
        when(catalog.fetchAll()).thenReturn(List.of(
                event("comprado", "MUSICA", NOW.plusSeconds(1)),
                event("no-devuelto", "MUSICA", NOW.plusSeconds(2))));
        for (CategoryResolution.Status status : List.of(CategoryResolution.Status.INCOMPLETE,
                CategoryResolution.Status.AUTH_ERROR, CategoryResolution.Status.CLIENT_ERROR,
                CategoryResolution.Status.SERVER_ERROR, CategoryResolution.Status.HTTP_ERROR,
                CategoryResolution.Status.CONNECTION_ERROR, CategoryResolution.Status.INVALID_RESPONSE)) {
            when(categories.resolve(ids)).thenReturn(new CategoryResolution(status, Map.of()));
            var result = service.fallback(5);
            assertThat(result.historyAvailable()).isTrue();
            assertThat(result.events()).extracting(CatalogEvent::eventId).containsExactly("no-devuelto");
        }
    }

    @Test
    void fallbackSinCoincidenciasRespetaExclusionesOrdenYLimite() {
        history(List.of("comprado"), Map.of("comprado", "MUSICA"));
        when(catalog.fetchAll()).thenReturn(List.of(
                event("comprado", "MUSICA", NOW.plusSeconds(1)),
                event("posterior", "TEATRO", NOW.plusSeconds(3)),
                event("primero", "OTROS", NOW.plusSeconds(2))));

        assertThat(service.personalized(5)).isEmpty();
        var result = service.fallback(1);
        assertThat(result.historyAvailable()).isTrue();
        assertThat(result.events()).extracting(CatalogEvent::eventId).containsExactly("primero");
    }

    @Test
    void fallbackSinFuturosSinCatalogoOConTodosCompradosDevuelveListaVacia() {
        history(List.of("comprado"), Map.of("comprado", "MUSICA"));
        when(catalog.fetchAll()).thenReturn(
                List.of(event("pasado", "MUSICA", NOW.minusNanos(1)), event("exacto", "MUSICA", NOW)),
                List.of(),
                List.of(event("comprado", "MUSICA", NOW.plusSeconds(1))));

        for (int i = 0; i < 3; i++) {
            var result = service.fallback(5);
            assertThat(result.historyAvailable()).isTrue();
            assertThat(result.events()).isEmpty();
        }
    }

    @Test
    void fallbackEvaluaElRelojEnCadaSolicitud() {
        when(sales.purchasedEvents(authentication)).thenReturn(List.of());
        when(catalog.fetchAll()).thenReturn(List.of(event("futuro", "MUSICA", NOW.plusSeconds(1))));
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(1));

        assertThat(service.fallback(5).events()).extracting(CatalogEvent::eventId).containsExactly("futuro");
        assertThat(service.fallback(5).events()).isEmpty();
        verify(clock, times(2)).instant();
    }

    @Test
    void falloDelCatalogoNoSeConvierteEnFallback() {
        doThrow(new SalesHistoryException(SalesHistoryException.Reason.CONNECTION))
                .when(sales).purchasedEvents(authentication);
        when(catalog.fetchAll()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> service.fallback(5))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    private void history(List<String> ids, Map<String, String> resolved) {
        when(sales.purchasedEvents(authentication)).thenReturn(ids);
        when(categories.resolve(ids))
                .thenReturn(new CategoryResolution(CategoryResolution.Status.COMPLETE, resolved));
    }

    private CatalogEvent event(String id, String category, Instant start) {
        return new CatalogEvent(id, "nombre", "descripcion", "tipo", category, List.of(),
                start.atOffset(ZoneOffset.UTC), "lugar", "PUBLICADO");
    }
}
