package com.ticketera.identidad.common;

import com.ticketera.identidad.auth.ApiErrorResponse;
import com.ticketera.identidad.auth.EmailAlreadyRegisteredException;
import com.ticketera.identidad.auth.InvalidCredentialsException;
import com.ticketera.identidad.auth.InvalidLoginRequestException;
import com.ticketera.identidad.auth.InvalidRegistrationException;
import com.ticketera.identidad.auth.InvalidUserRequestException;
import com.ticketera.identidad.auth.UnknownRoleRouteException;
import com.ticketera.identidad.auth.UserNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    static final String INVALID_REQUEST = "INVALID_REQUEST";
    static final String INVALID_REQUEST_MESSAGE = "Solicitud inválida.";
    static final String EMAIL_ALREADY_REGISTERED = "EMAIL_ALREADY_REGISTERED";
    static final String EMAIL_ALREADY_REGISTERED_MESSAGE =
            "Ya existe una cuenta registrada con ese correo electrónico.";
    static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    static final String INVALID_CREDENTIALS_MESSAGE = "Correo electrónico o contraseña inválidos.";
    static final String USER_NOT_FOUND = "USER_NOT_FOUND";
    static final String USER_NOT_FOUND_MESSAGE = "Cliente no encontrado.";
    static final String NOT_FOUND = "NOT_FOUND";
    static final String NOT_FOUND_MESSAGE = "Recurso no encontrado.";

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleUserNotFound(HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, USER_NOT_FOUND, USER_NOT_FOUND_MESSAGE, request);
    }

    /** Solo para las rutas de administración de roles con un rol distinto de EVENT_OWNER. */
    @ExceptionHandler(UnknownRoleRouteException.class)
    public ResponseEntity<ApiErrorResponse> handleUnknownRoleRoute(HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, NOT_FOUND, NOT_FOUND_MESSAGE, request);
    }

    @ExceptionHandler(EmailAlreadyRegisteredException.class)
    public ResponseEntity<ApiErrorResponse> handleEmailAlreadyRegistered(HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, EMAIL_ALREADY_REGISTERED, EMAIL_ALREADY_REGISTERED_MESSAGE, request);
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidCredentials(HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS, INVALID_CREDENTIALS_MESSAGE, request);
    }

    @ExceptionHandler({
            InvalidRegistrationException.class,
            InvalidLoginRequestException.class,
            InvalidUserRequestException.class,
            HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class
    })
    public ResponseEntity<ApiErrorResponse> handleInvalidRequest(HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, INVALID_REQUEST, INVALID_REQUEST_MESSAGE, request);
    }

    private ResponseEntity<ApiErrorResponse> error(HttpStatus status, String code, String message,
                                                   HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(new ApiErrorResponse(code, message, CorrelationIdFilter.currentCorrelationId(request)));
    }
}
