package com.ticketera.identidad.audit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Cliente HTTP/1.1 sobre un socket crudo, controlado por la prueba: envía las cabeceras y el cuerpo por partes, a
 * su propio ritmo, y lee la línea de estado de la respuesta o el cierre de la conexión.
 */
final class SlowHttpClient implements AutoCloseable {

    /** Cómo terminó la espera de la respuesta. */
    record Response(String outcome, long elapsedMillis) {
    }

    private final Socket socket;
    private final OutputStream out;
    private final InputStream in;

    SlowHttpClient(int port) throws IOException {
        socket = new Socket(InetAddress.getLoopbackAddress(), port);
        socket.setTcpNoDelay(true);
        out = socket.getOutputStream();
        in = socket.getInputStream();
    }

    /** Cabeceras completas de una solicitud con cuerpo JSON del largo declarado. */
    void sendHeaders(String method, String path, int contentLength) throws IOException {
        send(method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n"
                + "Content-Length: " + contentLength + "\r\nConnection: close\r\n\r\n");
    }

    void send(String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /**
     * Espera hasta {@code max} la primera línea de la respuesta: devuelve la línea de estado, «cierre sin respuesta»
     * si el servidor cerró sin responder, o «sin respuesta al cortar» si venció la espera de la prueba.
     */
    Response awaitResponse(Duration max) throws IOException {
        long start = System.nanoTime();
        socket.setSoTimeout((int) max.toMillis());
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        try {
            int next;
            while ((next = in.read()) != -1 && next != '\n') {
                if (next != '\r') {
                    line.write(next);
                }
            }
            String text = line.toString(StandardCharsets.US_ASCII);
            return new Response(text.isEmpty() ? "cierre sin respuesta" : text,
                    RequestBudgetSupport.elapsedMillis(start));
        } catch (SocketTimeoutException exception) {
            return new Response("sin respuesta al cortar", RequestBudgetSupport.elapsedMillis(start));
        } catch (IOException exception) {
            return new Response("conexión reiniciada (" + exception.getClass().getSimpleName() + ")",
                    RequestBudgetSupport.elapsedMillis(start));
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
