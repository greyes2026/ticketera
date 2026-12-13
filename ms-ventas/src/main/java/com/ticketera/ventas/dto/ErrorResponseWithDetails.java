package com.ticketera.ventas.dto;

public class ErrorResponseWithDetails {
    private String code;
    private String message;
    private String correlationId;
    private InventoryUnavailableDetails details;

    public ErrorResponseWithDetails(String code, String message, String correlationId,
                                   InventoryUnavailableDetails details) {
        this.code = code;
        this.message = message;
        this.correlationId = correlationId;
        this.details = details;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public InventoryUnavailableDetails getDetails() {
        return details;
    }

    public void setDetails(InventoryUnavailableDetails details) {
        this.details = details;
    }
}
