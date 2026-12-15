package com.ticketera.eventos.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ticketera.eventos.config.EventApiSecurityConfiguration;
import com.ticketera.eventos.domain.Event;
import com.ticketera.eventos.dto.EventCategory;
import com.ticketera.eventos.persistence.EventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = InternalEventController.class,
        properties = "service.token=" + InternalEventControllerTest.SERVICE_TOKEN)
@Import(EventApiSecurityConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class InternalEventControllerTest {

    static final String SERVICE_TOKEN = "token-interno-de-prueba";
    private static final String CATEGORIES = "/api/v1/internal/events/categories";
    private static final String EXISTENCE = "/api/v1/internal/events/evt-1/existence";
    private static final String VALID_BODY = "{\"eventIds\":[\"evt-1\"]}";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EventRepository eventRepository;

    @Test
    void returnsResolvedCategoriesAndOmitsUnresolvedEvents() throws Exception {
        when(eventRepository.findCategoriesByEventIds(
                Set.of("evt-1", "evt-2", "sin-categoria", "categoria-vacia", "inexistente")))
                .thenReturn(List.of(
                        new EventCategory("evt-1", "MUSICA"),
                        new EventCategory("evt-2", "DEPORTES"),
                        new EventCategory("sin-categoria", null),
                        new EventCategory("categoria-vacia", "")));

        mockMvc.perform(authorized().contentType("application/json;charset=UTF-8").content("""
                        {"eventIds":["evt-1","evt-2","sin-categoria","categoria-vacia","inexistente"]}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$.categories.length()").value(2))
                .andExpect(jsonPath("$.categories[0].length()").value(2))
                .andExpect(jsonPath("$.categories[0].eventId").value("evt-1"))
                .andExpect(jsonPath("$.categories[0].categoryId").value("MUSICA"))
                .andExpect(jsonPath("$.categories[1].eventId").value("evt-2"))
                .andExpect(jsonPath("$.categories[1].categoryId").value("DEPORTES"));
    }

    @Test
    void acceptsTwentyIdsAndReturnsEmptyListWhenNoneExist() throws Exception {
        when(eventRepository.findCategoriesByEventIds(any())).thenReturn(List.of());

        mockMvc.perform(authorized().contentType("application/json").content(bodyWithIds(20)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories").isArray())
                .andExpect(jsonPath("$.categories").isEmpty());
        verify(eventRepository).findCategoriesByEventIds(
                IntStream.range(0, 20).mapToObj(i -> "evt-" + i).collect(Collectors.toSet()));
    }

    static Stream<String> invalidBodies() {
        return Stream.of("", "{", "null", "[]", "\"evt-1\"", VALID_BODY + " basura",
                "{}", "{\"eventIds\":null}", "{\"eventIds\":\"evt-1\"}", "{\"eventIds\":{}}",
                "{\"eventIds\":[]}", bodyWithIds(21),
                "{\"eventIds\":[null]}", "{\"eventIds\":[\"\"]}", "{\"eventIds\":[\"   \"]}",
                "{\"eventIds\":[123]}", "{\"eventIds\":[\"evt-1\",\"evt-1\"]}");
    }

    @ParameterizedTest
    @MethodSource("invalidBodies")
    void invalidBodyReturnsBadRequest(String body) throws Exception {
        mockMvc.perform(authorized().contentType("application/json").content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Solicitud inválida."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
        verifyNoInteractions(eventRepository);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "token-incorrecto"})
    void missingOrInvalidTokenReturnsUnauthorized(String token) throws Exception {
        mockMvc.perform(withToken(post(CATEGORIES), token).contentType("application/json").content(VALID_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
        verifyNoInteractions(eventRepository);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"token-incorrecto"})
    void unauthorizedTakesPrecedenceOverContentTypeAndBody(String token) throws Exception {
        for (String contentType : List.of("text/plain", "application/x-www-form-urlencoded", "no-es-un-tipo")) {
            mockMvc.perform(withToken(post(CATEGORIES), token).header("Content-Type", contentType).content("{"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        mockMvc.perform(withToken(post(CATEGORIES), token).content("{"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(withToken(post(CATEGORIES), token).contentType("application/json").content("{"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(eventRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "application/xml", "application/x-www-form-urlencoded", "no-es-un-tipo"})
    void validTokenWithNonJsonContentTypeReturnsUnsupportedMediaType(String contentType) throws Exception {
        for (String body : List.of(VALID_BODY, "{")) {
            mockMvc.perform(authorized().header("Content-Type", contentType).content(body))
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"))
                    .andExpect(jsonPath("$.correlationId").isNotEmpty());
        }
        verifyNoInteractions(eventRepository);
    }

    @Test
    void validTokenWithoutContentTypeReturnsUnsupportedMediaType() throws Exception {
        mockMvc.perform(authorized().content(VALID_BODY))
                .andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(eventRepository);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void unconfiguredTokenRejectsEveryRequest(String configuredToken) throws Exception {
        MockMvc unconfigured = MockMvcBuilders.standaloneSetup(
                new InternalEventController(eventRepository, new ObjectMapper(), configuredToken)).build();

        for (String token : new String[]{null, "", "   ", SERVICE_TOKEN}) {
            unconfigured.perform(withToken(post(CATEGORIES), token)
                            .contentType("application/json").content(VALID_BODY))
                    .andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(eventRepository);
    }

    @Test
    void repositoryFailureReturnsInternalErrorWithoutDetails() throws Exception {
        when(eventRepository.findCategoriesByEventIds(any())).thenThrow(new IllegalStateException("detalle interno"));

        mockMvc.perform(authorized().contentType("application/json").content(VALID_BODY))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("Error interno."));
    }

    @Test
    void tokensAreNotLogged(CapturedOutput output) throws Exception {
        when(eventRepository.findCategoriesByEventIds(any())).thenReturn(List.of());
        mockMvc.perform(authorized().contentType("application/json").content(VALID_BODY)).andExpect(status().isOk());
        mockMvc.perform(withToken(post(CATEGORIES), "token-incorrecto")
                .contentType("application/json").content(VALID_BODY)).andExpect(status().isUnauthorized());

        assertFalse(output.getAll().contains(SERVICE_TOKEN));
        assertFalse(output.getAll().contains("token-incorrecto"));
    }

    @Test
    void existenceRouteKeepsItsContract() throws Exception {
        when(eventRepository.findByEventId("evt-1")).thenReturn(Optional.of(new Event()), Optional.empty());

        mockMvc.perform(withToken(get(EXISTENCE), SERVICE_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value("evt-1"))
                .andExpect(jsonPath("$.exists").value(true));
        mockMvc.perform(withToken(get(EXISTENCE), SERVICE_TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"token-incorrecto"})
    void existenceRouteStillRequiresServiceToken(String token) throws Exception {
        mockMvc.perform(withToken(get(EXISTENCE), token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(eventRepository);
    }

    private static MockHttpServletRequestBuilder authorized() {
        return withToken(post(CATEGORIES), SERVICE_TOKEN);
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return token == null ? request : request.header("X-Service-Token", token);
    }

    private static String bodyWithIds(int count) {
        return IntStream.range(0, count).mapToObj(i -> "\"evt-" + i + "\"")
                .collect(Collectors.joining(",", "{\"eventIds\":[", "]}"));
    }
}
