package com.ticketera.eventos.web;

import com.ticketera.eventos.catalog.CatalogCacheSettings;
import com.ticketera.eventos.catalog.CatalogGenerationReader;
import com.ticketera.eventos.catalog.PublicCatalogCache;
import com.ticketera.eventos.catalog.PublicCatalogReader;
import com.ticketera.eventos.catalog.PublicCatalogSnapshotLoader;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.dto.EventCategory;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.persistence.EventRepository;
import com.ticketera.eventos.service.EventService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.security.KeyPair;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Usa el JwtTokenProvider real: un JWT aceptado por una ruta de usuario no autoriza la ruta interna. */
@WebMvcTest(controllers = {EventController.class, InternalEventController.class},
        properties = {"service.token=" + InternalEventJwtSeparationTest.SERVICE_TOKEN, "catalog.cache.enabled=false"})
@Import({EventApiSecurityConfiguration.class, JwtTokenProvider.class,
        PublicCatalogReader.class, CatalogCacheSettings.class})
class InternalEventJwtSeparationTest {

    static final String SERVICE_TOKEN = "token-interno-de-prueba";
    private static final KeyPair TRUSTED_KEYS = Jwts.SIG.RS256.keyPair().build();
    private static final KeyPair OTHER_KEYS = Jwts.SIG.RS256.keyPair().build();

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventService eventService;
    @MockitoBean
    private EventRepository eventRepository;
    // Caché deshabilitada: los GET delegan en EventService como antes de la 2.5.
    @MockitoBean
    private CatalogGenerationReader catalogGenerationReader;
    @MockitoBean
    private PublicCatalogSnapshotLoader publicCatalogSnapshotLoader;
    @MockitoBean
    private PublicCatalogCache publicCatalogCache;

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        registry.add("jwt.public-key",
                () -> Base64.getEncoder().encodeToString(TRUSTED_KEYS.getPublic().getEncoded()));
    }

    @Test
    void jwtAcceptedByUserRouteDoesNotReplaceServiceToken() throws Exception {
        String jwt = jwtSignedWith(TRUSTED_KEYS);
        when(eventService.updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER")))
                .thenReturn(new EventResponse("evt-1", "PUBLICADO"));

        mockMvc.perform(updateDescription(jwt)).andExpect(status().isOk());
        verify(eventService).updateDescription("evt-1", "Nueva", "owner-1", List.of("EVENT_OWNER"));

        for (MockHttpServletRequestBuilder request : List.of(
                categories().header("Authorization", "Bearer " + jwt),
                categories().header("Authorization", "Bearer " + jwt).header("X-Service-Token", "incorrecto"),
                categories().header("X-Service-Token", jwt))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        verifyNoInteractions(eventRepository);
    }

    @Test
    void userRouteRejectsJwtSignedWithAnotherKey() throws Exception {
        mockMvc.perform(updateDescription(jwtSignedWith(OTHER_KEYS))).andExpect(status().isUnauthorized());
        verifyNoInteractions(eventService);
    }

    @Test
    void serviceTokenAloneAuthorizesCategories() throws Exception {
        when(eventRepository.findCategoriesByEventIds(Set.of("evt-1")))
                .thenReturn(List.of(new EventCategory("evt-1", "MUSICA")));

        mockMvc.perform(categories().header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[0].categoryId").value("MUSICA"));
    }

    private static MockHttpServletRequestBuilder updateDescription(String jwt) {
        return patch("/api/v1/events/evt-1/description")
                .header("Authorization", "Bearer " + jwt)
                .contentType("application/json").content("{\"description\":\"Nueva\"}");
    }

    private static MockHttpServletRequestBuilder categories() {
        return post("/api/v1/internal/events/categories")
                .contentType("application/json").content("{\"eventIds\":[\"evt-1\"]}");
    }

    private static String jwtSignedWith(KeyPair keys) {
        return Jwts.builder()
                .subject("owner-1")
                .claim("roles", List.of("EVENT_OWNER"))
                .expiration(new Date(System.currentTimeMillis() + 600_000))
                .signWith(keys.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }
}
