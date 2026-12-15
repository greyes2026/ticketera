package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.Purchase;
import com.ticketera.ventas.domain.Ticket;
import com.ticketera.ventas.service.PurchasedEventHistoryService;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class PurchasedEventProjectionTest {
    @Autowired private PurchaseRepository repository;
    @Autowired private EntityManager entityManager;

    @Test
    void consultaSoloProyeccionOrdenadaSinCargarComprasNiTickets() {
        OffsetDateTime now = OffsetDateTime.parse("2026-01-02T10:00:00Z");
        save("client", "old", now.minusDays(1), false);
        save("client", "new", now, true);
        save("other-client", "other", now.plusDays(1), false);
        entityManager.flush();
        entityManager.clear();

        Statistics statistics = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        var page = repository.findPurchasedEvents("client", PageRequest.of(0, 1));

        assertEquals(List.of("new"), page.getContent().stream()
                .map(PurchaseRepository.PurchasedEvent::getEventId).toList());
        assertEquals(now.toInstant(), page.getContent().getFirst().getPurchasedAt().toInstant());
        assertTrue(page.hasNext());
        assertEquals(0, statistics.getEntityLoadCount());
        assertEquals(0, statistics.getCollectionLoadCount());
        assertEquals(1, statistics.getPrepareStatementCount());
    }

    @Test
    void deduplicaComprasRealesDeDistintasPaginasEnOrdenDeRecencia() {
        OffsetDateTime now = OffsetDateTime.parse("2026-01-02T10:00:00Z");
        save("client", "a", now, false);
        save("client", "a", now.minusHours(1), false);
        save("client", "a", now.minusHours(2), false);
        save("client", "b", now.minusHours(3), false);
        save("client", "c", now.minusHours(4), false);
        save("other-client", "other", now.plusHours(1), false);
        entityManager.flush();
        entityManager.clear();

        assertEquals(List.of("a", "b", "c"),
                new PurchasedEventHistoryService(repository, 2).findEventIds("client", 3));
    }

    private void save(String client, String eventId, OffsetDateTime purchasedAt, boolean withTicket) {
        Purchase purchase = new Purchase();
        purchase.setPurchaseId(UUID.randomUUID().toString());
        purchase.setClientId(client);
        purchase.setEventId(eventId);
        purchase.setConfigurationVersion(1);
        purchase.setTotalPaid(BigDecimal.ONE);
        purchase.setPurchasedAt(purchasedAt);
        if (withTicket) {
            Ticket ticket = new Ticket();
            ticket.setTicketId("ticket-" + eventId);
            ticket.setPurchase(purchase);
            ticket.setEventId(eventId);
            ticket.setConfigurationVersion(1);
            ticket.setZoneId("zone");
            ticket.setEventName("event");
            ticket.setEventDateTime(purchasedAt);
            ticket.setLocation("location");
            ticket.setPricePaid(BigDecimal.ONE);
            purchase.getTickets().add(ticket);
        }
        repository.save(purchase);
    }
}
