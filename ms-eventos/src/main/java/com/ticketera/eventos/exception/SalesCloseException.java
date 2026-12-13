package com.ticketera.eventos.exception;

public class SalesCloseException extends RuntimeException {
    private final String code;

    public SalesCloseException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
