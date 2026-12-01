package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.dto.PublicationAcceptedResponse;
import com.ticketera.eventos.dto.PublicationStatusResponse;
import com.ticketera.eventos.exception.EventNotFoundException;
import com.ticketera.eventos.exception.EventStateConflictException;
import com.ticketera.eventos.service.EventPublicationService;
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
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}")
public class PublicationController {

    private final EventPublicationService publicationService;
    private final JwtTokenProvider jwtTokenProvider;

    public PublicationController(
            EventPublicationService publicationService,
            JwtTokenProvider jwtTokenProvider) {
        this.publicationService = publicationService;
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
