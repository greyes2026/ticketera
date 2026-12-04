package com.ticketera.identidad.audit;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Par TCP local controlado por la prueba: acepta conexiones y nunca envía ni lee nada. No simula una falla de red;
 * la conexión TCP se establece y el cliente AMQP queda esperando {@code connection.start}, que no llega.
 */
final class SilentAmqpPeer implements AutoCloseable {

    private final ServerSocket server;
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();
    private final AtomicInteger acceptedCount = new AtomicInteger();
    private final Thread acceptor;

    SilentAmqpPeer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        acceptor = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    accepted.add(server.accept());
                    acceptedCount.incrementAndGet();
                } catch (IOException exception) {
                    return;
                }
            }
        }, "par-amqp-silencioso");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    String host() {
        return server.getInetAddress().getHostAddress();
    }

    int port() {
        return server.getLocalPort();
    }

    /** Conexiones TCP aceptadas desde que se creó el par. */
    int acceptedCount() {
        return acceptedCount.get();
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : accepted) {
            socket.close();
        }
    }
}
