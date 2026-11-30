package com.ticketera.eventos.web;

import com.ticketera.eventos.config.JwtTokenProvider;
import com.ticketera.eventos.dto.CreateEventRequest;
import com.ticketera.eventos.dto.ErrorResponse;
import com.ticketera.eventos.dto.EventResponse;
import com.ticketera.eventos.dto.PaginatedResponse;
import com.ticketera.eventos.exception.*;
import com.ticketera.eventos.service.EventService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {
    
    private final EventService eventService;
    private final JwtTokenProvider jwtTokenProvider;
    
    public EventController(EventService eventService, JwtTokenProvider jwtTokenProvider) {
        this.eventService = eventService;
        this.jwtTokenProvider = jwtTokenProvider;
    }
    
    @PostMapping
    public ResponseEntity<?> createEvent(@RequestBody CreateEventRequest request,
                                        @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String correlationId = UUID.randomUUID().toString();
        
        try {
            String token = extractToken(authHeader);
            if (token == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId));
            }
            
            String userId = jwtTokenProvider.extractUserId(token);
            List<String> roles = jwtTokenProvider.extractRoles(token);
            
            if (userId == null || roles == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId));
            }
            
            if (!roles.contains("EVENT_OWNER")) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(new ErrorResponse("FORBIDDEN", "Permisos insuficientes.", correlationId));
            }
            
            EventResponse response = eventService.createEvent(request, userId);
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
            
        } catch (InvalidRequestException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId));
        }
    }
    
    @GetMapping("/{eventId}")
    public ResponseEntity<?> getEventDetail(@PathVariable String eventId,
                                           @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String correlationId = UUID.randomUUID().toString();
        
        try {
            String userId = null;
            List<String> roles = null;
            
            if (authHeader != null) {
                String token = extractToken(authHeader);
                if (token != null) {
                    userId = jwtTokenProvider.extractUserId(token);
                    roles = jwtTokenProvider.extractRoles(token);
                }
            }
            
            EventResponse response = eventService.getEventDetail(eventId, userId, roles);
            return ResponseEntity.ok(response);
            
        } catch (EventNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorResponse("EVENT_NOT_FOUND", "Evento no encontrado.", correlationId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId));
        }
    }
    
    @PutMapping("/{eventId}")
    public ResponseEntity<?> updateEvent(@PathVariable String eventId,
                                        @RequestBody CreateEventRequest request,
                                        @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String correlationId = UUID.randomUUID().toString();
        
        try {
            String token = extractToken(authHeader);
            if (token == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId));
            }
            
            String userId = jwtTokenProvider.extractUserId(token);
            List<String> roles = jwtTokenProvider.extractRoles(token);
            
            if (userId == null || roles == null) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(new ErrorResponse("UNAUTHORIZED", "Credenciales inválidas o ausentes.", correlationId));
            }
            
            EventResponse response = eventService.updateEvent(eventId, request, userId);
            return ResponseEntity.ok(response);
            
        } catch (com.ticketera.eventos.exception.EventStateConflictException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new ErrorResponse("EVENT_STATE_CONFLICT", e.getMessage(), correlationId));
        } catch (EventNotFoundException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorResponse("EVENT_NOT_FOUND", "Evento no encontrado.", correlationId));
        } catch (InvalidRequestException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId));
        }
    }
    
    @GetMapping
    public ResponseEntity<?> listEvents(@RequestParam(value = "page", required = false) Integer page,
                                       @RequestParam(value = "size", required = false) Integer size,
                                       @RequestHeader(value = "Authorization", required = false) String authHeader) {
        String correlationId = UUID.randomUUID().toString();
        
        try {
            String userId = null;
            List<String> roles = null;
            
            if (authHeader != null) {
                String token = extractToken(authHeader);
                if (token != null) {
                    userId = jwtTokenProvider.extractUserId(token);
                    roles = jwtTokenProvider.extractRoles(token);
                }
            }
            
            Page<EventResponse> eventPage = eventService.listEvents(page, size, userId, roles);
            PaginatedResponse<EventResponse> response = new PaginatedResponse<>(
                    eventPage.getContent(),
                    eventPage.getNumber() + 1,
                    eventPage.getSize(),
                    eventPage.getTotalElements(),
                    eventPage.getTotalPages()
            );
            return ResponseEntity.ok(response);
            
        } catch (InvalidRequestException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(new ErrorResponse("INVALID_REQUEST", "Solicitud inválida.", correlationId));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorResponse("INTERNAL_ERROR", "Error interno.", correlationId));
        }
    }
    
    private String extractToken(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        return authHeader.substring(7);
    }
}
