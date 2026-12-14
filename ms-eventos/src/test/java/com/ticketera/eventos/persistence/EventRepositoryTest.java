package com.ticketera.eventos.persistence;

import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.EventCategory;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Prueba optativa contra la base descartable ticketera_eventos_it, que debe existir previamente.
 * Se activa con EVENTOS_IT_ENABLED=true; la variable no permite elegir otra base.
 */
@EnabledIfEnvironmentVariable(named = "EVENTOS_IT_ENABLED", matches = "true")
@DataJpaTest(properties = {
        "spring.datasource.url=" + EventRepositoryTest.DATABASE_URL,
        "spring.flyway.url=" + EventRepositoryTest.DATABASE_URL,
        "spring.flyway.user=${spring.datasource.username}",
        "spring.flyway.password=${spring.datasource.password}",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class EventRepositoryTest {

    static final String DATABASE = "ticketera_eventos_it";
    static final String DATABASE_URL = "jdbc:postgresql://localhost:5432/" + DATABASE;

    @Autowired
    private EventRepository eventRepository;
    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void categoriesIncludeHistoricalAndUnpublishedEventsInOneProjectedQuery() {
        OffsetDateTime now = OffsetDateTime.now();
        save("borrador", "BORRADOR", "MUSICA", now.plusDays(1));
        save("finalizado", "FINALIZADO", "DEPORTES", now.minusDays(30));
        save("publicado-pasado", "PUBLICADO", "TEATRO", now.minusDays(1));
        save("error", "ERROR_PUBLICACION", "CONFERENCIAS", now.plusDays(1));
        save("no-solicitado", "PUBLICADO", "OTROS", now.plusDays(1));
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        List<EventCategory> categories = eventRepository.findCategoriesByEventIds(
                List.of("borrador", "finalizado", "publicado-pasado", "error", "inexistente"));

        assertEquals(4, categories.size());
        assertEquals(Set.of(
                new EventCategory("borrador", "MUSICA"),
                new EventCategory("finalizado", "DEPORTES"),
                new EventCategory("publicado-pasado", "TEATRO"),
                new EventCategory("error", "CONFERENCIAS")), Set.copyOf(categories));
        assertEquals(1, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
    }

    @Test
    void publicListingFiltersPaginatesAndOrdersByStartDate() {
        OffsetDateTime now = OffsetDateTime.now();
        save("tercero", "PUBLICADO", "MUSICA", now.plusDays(3));
        save("primero", "PUBLICADO", "MUSICA", now.plusDays(1));
        save("segundo", "PUBLICADO", "MUSICA", now.plusDays(2));
        save("pasado", "PUBLICADO", "MUSICA", now.minusDays(1));
        save("borrador", "BORRADOR", "MUSICA", now.plusDays(1));
        entityManager.flush();
        entityManager.clear();
        Sort sort = Sort.by("startsAt").ascending();

        Page<Event> first = eventRepository.findPublicPublishedEvents(now, PageRequest.of(0, 2, sort));
        Page<Event> second = eventRepository.findPublicPublishedEvents(now, PageRequest.of(1, 2, sort));

        assertEquals(List.of("primero", "segundo"), first.map(Event::getEventId).getContent());
        assertEquals(List.of("tercero"), second.map(Event::getEventId).getContent());
        assertEquals(3, first.getTotalElements());
        assertEquals(2, first.getTotalPages());
        assertEquals("Descripción de primero", first.getContent().get(0).getDescription());
    }

    private void save(String eventId, String status, String categoryId, OffsetDateTime startsAt) {
        Event event = new Event(eventId, "Evento " + eventId, "Descripción de " + eventId, "CONCIERTO",
                categoryId, "Salta", startsAt, "owner-1");
        event.setStatus(status);
        entityManager.persist(event);
    }

    @TestConfiguration
    static class DisposableDatabaseGuard {

        @Bean
        FlywayMigrationStrategy migrateOnlyDisposableDatabase(DataSource dataSource) {
            return flyway -> {
                requireDisposableDatabase(dataSource);
                requireDisposableDatabase(flyway.getConfiguration().getDataSource());
                flyway.migrate();
            };
        }

        private static void requireDisposableDatabase(DataSource dataSource) {
            String database = new JdbcTemplate(dataSource).queryForObject("SELECT current_database()", String.class);
            if (!DATABASE.equals(database)) {
                throw new IllegalStateException("La prueba solo puede usar " + DATABASE + ", no " + database + ".");
            }
        }
    }
}
