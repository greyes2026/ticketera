package com.ticketera.recomendaciones.sales;

public class SalesHistoryException extends RuntimeException {
    public enum Reason {
        HTTP, CONNECTION, INVALID_RESPONSE
    }

    private final Reason reason;

    public SalesHistoryException(Reason reason) {
        super("No se pudo obtener un historial utilizable de Ventas: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
