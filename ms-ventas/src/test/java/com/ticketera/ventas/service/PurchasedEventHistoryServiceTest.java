package com.ticketera.ventas.service;

import com.ticketera.ventas.persistence.PurchaseRepository;
import com.ticketera.ventas.persistence.PurchaseRepository.PurchasedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;

import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PurchasedEventHistoryServiceTest {
    private final PurchaseRepository repository = mock(PurchaseRepository.class);
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(HistoryConfiguration.class);

    @Test
    void recorrePaginasConDuplicadosHastaAlcanzarElLimite() {
        PurchasedEventHistoryService service = new PurchasedEventHistoryService(repository, 2);
        when(repository.findPurchasedEvents("client", PageRequest.of(0, 2)))
                .thenReturn(new SliceImpl<>(List.of(event("a"), event("a")), PageRequest.of(0, 2), true));
        when(repository.findPurchasedEvents("client", PageRequest.of(1, 2)))
                .thenReturn(new SliceImpl<>(List.of(event("a"), event("b")), PageRequest.of(1, 2), true));
        when(repository.findPurchasedEvents("client", PageRequest.of(2, 2)))
                .thenReturn(new SliceImpl<>(List.of(event("c"), event("d")), PageRequest.of(2, 2), true));

        assertEquals(List.of("a", "b", "c"), service.findEventIds("client", 3));
        verify(repository, times(3)).findPurchasedEvents(eq("client"), any());
    }

    @Test
    void devuelveVacioCuandoNoHayCompras() {
        when(repository.findPurchasedEvents("client", PageRequest.of(0, 20)))
                .thenReturn(new SliceImpl<>(List.of()));
        assertEquals(List.of(), new PurchasedEventHistoryService(repository, 20).findEventIds("client", 5));
    }

    @Test
    void devuelveMenosQueElLimiteAlAgotarElHistorial() {
        when(repository.findPurchasedEvents("client", PageRequest.of(0, 20)))
                .thenReturn(new SliceImpl<>(List.of(event("a"), event("a"), event("b"))));
        assertEquals(List.of("a", "b"),
                new PurchasedEventHistoryService(repository, 20).findEventIds("client", 5));
    }

    @Test
    void rechazaTamanoDePaginaNoPositivo() {
        assertThrows(IllegalArgumentException.class, () -> new PurchasedEventHistoryService(repository, 0));
        assertThrows(IllegalArgumentException.class, () -> new PurchasedEventHistoryService(repository, -1));
    }

    @Test
    void aplicaConfiguracionInicialYVariableDeEntorno() {
        assertPageSize(contextRunner, 20);
        assertPageSize(contextRunner.withPropertyValues("SALES_HISTORY_PAGE_SIZE=3"), 3);
        assertPageSize(contextRunner.withPropertyValues("sales.history.page-size=4"), 4);
    }

    private void assertPageSize(ApplicationContextRunner runner, int pageSize) {
        runner.run(context -> {
            PurchaseRepository configuredRepository = context.getBean(PurchaseRepository.class);
            when(configuredRepository.findPurchasedEvents("client", PageRequest.of(0, pageSize)))
                    .thenReturn(new SliceImpl<>(List.of()));
            context.getBean(PurchasedEventHistoryService.class).findEventIds("client", 5);
            verify(configuredRepository).findPurchasedEvents("client", PageRequest.of(0, pageSize));
        });
    }

    private PurchasedEvent event(String id) {
        return new PurchasedEvent() {
            public String getEventId() {
                return id;
            }

            public OffsetDateTime getPurchasedAt() {
                return null;
            }
        };
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PurchasedEventHistoryService.class)
    static class HistoryConfiguration {
        @Bean PurchaseRepository purchaseRepository() {
            return mock(PurchaseRepository.class);
        }
    }
}
