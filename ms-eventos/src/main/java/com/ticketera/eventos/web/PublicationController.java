package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.dto.PublicationAcceptedResponse;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.exception.SalesCloseException;
import com.ticketera.eventos.service.EventPublicationService;
import com.ticketera.eventos.service.UnpublicationService;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}")
public class PublicationController {

    private final EventPublicationService publicationService;
    private final UnpublicationService unpublicationService;
    private final JwtTokenProvider jwtTokenProvider;

    public PublicationController(
            EventPublicationService publicationService,
            UnpublicationService unpublicationService,
            JwtTokenProvider jwtTokenProvider) {
        this.publicationService = publicationService;
        this.unpublicationService = unpublicationService;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @PostMapping("/publications")
    public ResponseEntity<?> publish(
            @PathVariable String eventId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String correlationId = UUID.randomUUID().toString();
        AuthenticatedUser user = authenticate(authorization);
        if (user == null) {
            return unauthorized(correlationId);
        }

        try {
            PublicationAcceptedResponse response =
                    publicationService.publish(eventId, user.userId(), user.roles());
            if ("PUBLICADO".equals(response.status())) {
                return ResponseEntity.ok(response);
            }
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
        } catch (EventNotFoundException e) {
            return notFound(correlationId);
        } catch (EventStateConflictException e) {
            return conflict(correlationId, e.getMessage());
        }
    }

    @PostMapping("/publication-retries")
    public ResponseEntity<?> retry(
            @PathVariable String eventId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String correlationId = UUID.randomUUID().toString();
        AuthenticatedUser user = authenticate(authorization);
        if (user == null) {
            return unauthorized(correlationId);
        }

        try {
            return ResponseEntity.accepted()
                    .body(publicationService.retry(eventId, user.userId(), user.roles()));
        } catch (EventNotFoundException e) {
            return notFound(correlationId);
        } catch (EventStateConflictException e) {
            return conflict(correlationId, e.getMessage());
        }
    }

    @GetMapping("/publication-status")
    public ResponseEntity<?> getStatus(
            @PathVariable String eventId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String correlationId = UUID.randomUUID().toString();
        AuthenticatedUser user = authenticate(authorization);
        if (user == null) {
            return unauthorized(correlationId);
        }

        try {
            PublicationStatusResponse response =
                    publicationService.getStatus(eventId, user.userId(), user.roles());
            return ResponseEntity.ok(response);
        } catch (EventNotFoundException e) {
            return notFound(correlationId);
        }
    }

    @PostMapping("/unpublication")
    public ResponseEntity<?> unpublish(
            @PathVariable String eventId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        String correlationId = UUID.randomUUID().toString();
        AuthenticatedUser user = authenticate(authorization);
        if (user == null) {
            return unauthorized(correlationId);
        }

        try {
            unpublicationService.prepareUnpublication(eventId, user.userId(), user.roles());

            PublicationStatusResponse publicationStatus =
                    publicationService.getStatus(eventId, user.userId(), user.roles());
            String status = publicationStatus.status();
            Integer configurationVersion = publicationStatus.configurationVersion();

            if ("BORRADOR".equals(status)) {
                return ResponseEntity.ok(Map.of("eventId", eventId, "status", status));
            }

            if (("ERROR_PUBLICACION".equals(status) || "PUBLICADO".equals(status))
                    && configurationVersion == null) {
                throw new EventStateConflictException(
                        "Versión de configuración no disponible para despublicar el evento.");
            }

            if ("ERROR_PUBLICACION".equals(status)) {
                unpublicationService.unpublishFromError(eventId, user.userId(), user.roles());
                return ResponseEntity.ok(Map.of(
                        "eventId", eventId,
                        "configurationVersion", configurationVersion,
                        "status", "BORRADOR"));
            }

            if ("PUBLICADO".equals(status)) {
                SalesCloseResponse salesResponse = unpublicationService.callSalesClose(eventId, configurationVersion, authorization);

                validateSalesResponse(salesResponse, eventId, configurationVersion);

                unpublicationService.persistUnpublication(eventId, user.userId(), user.roles(), "PUBLICADO", configurationVersion);

                return ResponseEntity.ok(Map.of(
                        "eventId", eventId,
                        "configurationVersion", configurationVersion,
                        "status", "BORRADOR"));
            }

            return conflict(correlationId, "El evento no puede ser despublicado desde estado " + status);

        } catch (EventNotFoundException e) {
            return notFound(correlationId);
        } catch (EventStateConflictException e) {
            return conflict(correlationId, e.getMessage());
        } catch (SalesCloseException e) {
            return handleSalesCloseException(e, correlationId);
        } catch (Exception e) {
            return internalError(correlationId, "Error interno.");
        }
    }

    private void validateSalesResponse(SalesCloseResponse response, String eventId, Integer expectedVersion) {
        if (response == null || !"CLOSED".equals(response.status())) {
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Respuesta de Ventas inválida: status no es CLOSED");
        }
        if (!Objects.equals(response.eventId(), eventId)) {
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Respuesta de Ventas inválida: eventId no coincide");
        }
        if (!Objects.equals(response.configurationVersion(), expectedVersion)) {
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Respuesta de Ventas inválida: configurationVersion no coincide");
        }
    }

    private ResponseEntity<ErrorResponse> handleSalesCloseException(SalesCloseException e, String correlationId) {
        return switch (e.getCode()) {
            case "EVENT_HAS_SALES" -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("EVENT_HAS_SALES", e.getMessage(), correlationId));
            case "EVENT_STATE_CONFLICT" -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("EVENT_STATE_CONFLICT", e.getMessage(), correlationId));
            case "EVENT_CONFIGURATION_CONFLICT" -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("EVENT_CONFIGURATION_CONFLICT", e.getMessage(), correlationId));
            case "EVENT_SALES_NOT_FOUND" -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorResponse("EVENT_SALES_NOT_FOUND", e.getMessage(), correlationId));
            case "SALES_CLOSE_UNCONFIRMED" -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("SALES_CLOSE_UNCONFIRMED", e.getMessage(), correlationId));
            default -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new ErrorResponse("SALES_CLOSE_UNCONFIRMED", e.getMessage(), correlationId));
        };
    }

    private ResponseEntity<ErrorResponse> internalError(String correlationId, String message) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse("INTERNAL_ERROR", message, correlationId));
    }

    private AuthenticatedUser authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return null;
        }
        String token = authorization.substring(7);
        try {
            String userId = jwtTokenProvider.extractUserId(token);
            List<String> roles = jwtTokenProvider.extractRoles(token);
            if (userId == null || roles == null) {
                return null;
            }
            return new AuthenticatedUser(userId, roles);
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    private ResponseEntity<ErrorResponse> unauthorized(String correlationId) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ErrorResponse(
                        "UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId));
    }

    private ResponseEntity<ErrorResponse> notFound(String correlationId) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse("EVENT_NOT_FOUND", "Evento no encontrado.", correlationId));
    }

    private ResponseEntity<ErrorResponse> conflict(String correlationId, String message) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse("EVENT_STATE_CONFLICT", message, correlationId));
    }

    private record AuthenticatedUser(String userId, List<String> roles) {
    }
}
