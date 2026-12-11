package com.ticketera.ventas.persistence;

import com.ticketera.ventas.domain.IdempotencyKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class IdempotencyKeyRepositoryTest {

    @Autowired
    private IdempotencyKeyRepository repository;

    @Test
    void borradoCondicionalRespetaEstadoEIdentidadDeLaReserva() {
        String clientId = UUID.randomUUID().toString();
        String originalKey = "original-" + UUID.randomUUID();
        String otherKey = "other-" + UUID.randomUUID();

        IdempotencyKey original = save(clientId, originalKey, "PROCESSING");
        IdempotencyKey completed = save(clientId, "completed-" + UUID.randomUUID(), "SUCCESS");
        IdempotencyKey otherReservation = save(clientId, otherKey, "PROCESSING");

        assertEquals(0, repository.deleteProcessingReservation(
                completed.getId(), clientId, completed.getKey()));
        assertEquals(0, repository.deleteProcessingReservation(
                original.getId(), clientId, otherKey));
        assertEquals("SUCCESS", repository.findById(completed.getId()).orElseThrow().getResponseStatus());
        assertTrue(repository.findById(otherReservation.getId()).isPresent());

        assertEquals(1, repository.deleteProcessingReservation(
                original.getId(), clientId, originalKey));
        assertTrue(repository.findById(original.getId()).isEmpty());

        IdempotencyKey laterReservation = save(clientId, originalKey, "PROCESSING");
        assertNotEquals(original.getId(), laterReservation.getId());
        assertEquals(0, repository.deleteProcessingReservation(
                original.getId(), clientId, originalKey));
        assertTrue(repository.findById(laterReservation.getId()).isPresent());
    }

    @Test
    void recuperacionMasivaEliminaSoloReservasProcessing() {
        String clientId = UUID.randomUUID().toString();

        IdempotencyKey abandoned1 = save(
                clientId, "abandoned-1", "PROCESSING");
        IdempotencyKey abandoned2 = save(
                clientId, "abandoned-2", "PROCESSING");
        IdempotencyKey completed = save(
                clientId, "completed", "SUCCESS");
        IdempotencyKey rejected = save(
                clientId, "rejected", "SALE_NOT_OPEN");

        int deleted = repository.deleteAllProcessingReservations();

        assertEquals(2, deleted);

        assertTrue(repository.findById(abandoned1.getId()).isEmpty());
        assertTrue(repository.findById(abandoned2.getId()).isEmpty());

        assertEquals(
                "SUCCESS",
                repository.findById(completed.getId()).orElseThrow().getResponseStatus());

        assertEquals(
                "SALE_NOT_OPEN",
                repository.findById(rejected.getId()).orElseThrow().getResponseStatus());
    }

    private IdempotencyKey save(String clientId, String key, String status) {
        IdempotencyKey reservation = new IdempotencyKey();
        reservation.setClientId(clientId);
        reservation.setKey(key);
        reservation.setRequestContent("{}");
        reservation.setResponseStatus(status);
        return repository.saveAndFlush(reservation);
    }
}
