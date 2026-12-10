package com.ticketera.eventos.client;

import com.ticketera.eventos.dto.SalesCloseRequest;
import com.ticketera.eventos.dto.SalesCloseResponse;
import com.ticketera.eventos.exception.SalesCloseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

@Service
public class SalesCloseClient {

    private static final Logger logger = LoggerFactory.getLogger(SalesCloseClient.class);

    private final RestClient restClient;
    private final String salesBaseUrl;
    private final String serviceToken;

    public SalesCloseClient(
            RestClient restClient,
            @Value("${sales.base-url}") String salesBaseUrl,
            @Value("${service.token:}") String serviceToken) {
        this.restClient = restClient;
        this.salesBaseUrl = salesBaseUrl;
        this.serviceToken = serviceToken;
    }

    public SalesCloseResponse close(String eventId, Integer configurationVersion, String authorizationHeader) {
        validateCredentials(authorizationHeader);
        SalesCloseRequest request = new SalesCloseRequest(configurationVersion);

        try {
            URI url = UriComponentsBuilder.fromUriString(salesBaseUrl)
                    .pathSegment("api", "v1", "internal", "events", "{eventId}", "sales-close")
                    .encode()
                    .buildAndExpand(eventId)
                    .toUri();
            SalesCloseResponse response = restClient
                    .post()
                    .uri(url)
                    .header("Authorization", authorizationHeader)
                    .header("X-Service-Token", serviceToken)
                    .body(request)
                    .retrieve()
                    .onStatus(
                            HttpStatusCode::isError,
                            (request_obj, response_obj) -> handleErrorResponse(response_obj))
                    .body(SalesCloseResponse.class);

            if (response != null) {
                return response;
            }
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "No se recibió respuesta válida de Ventas");
        } catch (RestClientException e) {
            logger.warn("Error de red o timeout al contactar Ventas para evento {}", eventId);
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "No se pudo completar la comunicación con Ventas");
        }
    }

    private void validateCredentials(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Credenciales inválidas: Authorization header ausente");
        }
        if (serviceToken == null || serviceToken.isBlank()) {
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Credenciales del servicio no configuradas");
        }
    }

    private void handleErrorResponse(org.springframework.http.client.ClientHttpResponse response) {
        try {
            int statusCode = response.getStatusCode().value();
            logger.debug("Ventas respondió con código: {}", statusCode);

            if (statusCode == 409) {
                String body = new String(response.getBody().readAllBytes());
                if (body.contains("EXISTING_SALES")) {
                    throw new SalesCloseException("EVENT_HAS_SALES", "El evento tiene ventas activas");
                } else if (body.contains("CONFIGURATION_VERSION_MISMATCH")) {
                    throw new SalesCloseException(
                            "EVENT_CONFIGURATION_CONFLICT",
                            "La versión de configuración no coincide");
                }
                throw new SalesCloseException("SALES_CLOSE_UNCONFIRMED", "Conflicto en Ventas (409)");
            } else if (statusCode == 404) {
                throw new SalesCloseException(
                        "EVENT_SALES_NOT_FOUND",
                        "El evento no existe en Ventas");
            } else if (statusCode >= 500 || statusCode == 503) {
                throw new SalesCloseException(
                        "SALES_CLOSE_UNCONFIRMED",
                        "Error en servidor de Ventas (5xx)");
            }

            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Error HTTP " + statusCode + " de Ventas");
        } catch (Exception e) {
            if (e instanceof SalesCloseException) {
                throw (SalesCloseException) e;
            }
            throw new SalesCloseException(
                    "SALES_CLOSE_UNCONFIRMED",
                    "Error procesando respuesta de Ventas: " + e.getMessage());
        }
    }
}
