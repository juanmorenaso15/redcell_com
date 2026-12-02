package com.redcell.soat;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.AbstractList;
import java.util.List;

import org.springframework.test.context.DynamicPropertyRegistry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;

import jakarta.mail.internet.MimeMessage;

/**
 * Servidor SMTP en memoria para las pruebas: la aplicación envía correo de verdad por SMTP y aquí se
 * leen los mensajes recibidos como {@code {"to":[...], "subject":..., "html":...}}.
 */
final class CorreoDePrueba {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final int PUERTO = puertoLibre();
    static final GreenMail SERVIDOR = new GreenMail(new ServerSetup(PUERTO, "127.0.0.1", ServerSetup.PROTOCOL_SMTP))
            .withConfiguration(GreenMailConfiguration.aConfig().withDisabledAuthentication());

    static {
        SERVIDOR.start();
    }

    /** Vista en vivo de los correos recibidos (el más antiguo primero). */
    static final List<JsonNode> CORREOS = new AbstractList<>() {
        @Override
        public JsonNode get(int indice) {
            return convertir(SERVIDOR.getReceivedMessages()[indice]);
        }

        @Override
        public int size() {
            return SERVIDOR.getReceivedMessages().length;
        }
    };

    private CorreoDePrueba() {
    }

    static void propiedades(DynamicPropertyRegistry r) {
        r.add("spring.mail.host", () -> "127.0.0.1");
        r.add("spring.mail.port", () -> String.valueOf(PUERTO));
        r.add("spring.mail.username", () -> "redcellarmenia@gmail.com");
        r.add("spring.mail.password", () -> "clave-de-prueba");
        r.add("spring.mail.properties.mail.smtp.auth", () -> "false");
        r.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
        r.add("spring.mail.properties.mail.smtp.starttls.required", () -> "false");
    }

    private static int puertoLibre() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode convertir(MimeMessage mensaje) {
        try {
            ObjectNode nodo = JSON.createObjectNode();
            nodo.putArray("to").add(mensaje.getAllRecipients()[0].toString());
            nodo.put("subject", mensaje.getSubject());
            nodo.put("from", mensaje.getFrom()[0].toString());
            Object contenido = mensaje.getContent();
            nodo.put("html", contenido instanceof String texto ? texto : "");
            return nodo;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
