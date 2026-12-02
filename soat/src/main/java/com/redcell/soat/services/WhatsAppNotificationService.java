package com.redcell.soat.services;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redcell.soat.exception.NegocioException;

import lombok.extern.slf4j.Slf4j;

/**
 * Cliente del servicio de WhatsApp (pg-ms-whastapp-config), que corre en la red interna y exige
 * una clave. Los envíos pueden tardar (Selenium), por eso tienen un tiempo de espera largo; las
 * consultas de estado, uno corto.
 */
@Service
@Slf4j
public class WhatsAppNotificationService {

    private static final Pattern NUMERO_OCULTO = Pattern.compile("[*#xX]");
    private static final long VIGENCIA_ESTADO_MS = 15_000;

    private final RestTemplate envios = crearCliente(5_000, 120_000);
    private final RestTemplate consultas = crearCliente(3_000, 8_000);
    private final ObjectMapper objectMapper;

    @Value("${whatsapp.service.url:http://localhost:8095}")
    private String whatsappServiceUrl;

    @Value("${whatsapp.service.api-key:}")
    private String apiKey;

    @Value("${whatsapp.default-country-code:57}")
    private String defaultCountryCode;

    private volatile long estadoConsultadoEn;
    private volatile boolean ultimoEstadoConectado;

    public WhatsAppNotificationService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    private static RestTemplate crearCliente(int conexionMs, int lecturaMs) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(conexionMs);
        fabrica.setReadTimeout(lecturaMs);
        return new RestTemplate(fabrica);
    }

    public boolean estaConfigurado() {
        return apiKey != null && !apiKey.isBlank();
    }

    // ---------------------------------------------------------------- envío

    @SuppressWarnings("unchecked")
    public boolean enviarMensaje(String telefonoRaw, String mensaje) {
        String telefono = normalizarTelefono(telefonoRaw);
        if (telefono == null) {
            log.warn("Teléfono inválido, oculto o vacío para WhatsApp; no se envía");
            return false;
        }
        if (!estaConfigurado()) {
            log.warn("WHATSAPP_API_KEY no está configurada; no se envía WhatsApp");
            return false;
        }

        try {
            Map<String, String> payload = new HashMap<>();
            payload.put("telefono", telefono);
            payload.put("mensaje", mensaje);

            ResponseEntity<Map> respuesta = envios.exchange(
                    url("/enviar"), HttpMethod.POST, new HttpEntity<>(payload, cabeceras(true)), Map.class);

            Map<String, Object> cuerpo = respuesta.getBody();
            boolean ok = respuesta.getStatusCode().is2xxSuccessful()
                    && cuerpo != null && Boolean.TRUE.equals(cuerpo.get("success"));
            if (ok) {
                log.info("WhatsApp enviado a ...{}", ultimos4(telefono));
            } else {
                log.warn("WhatsApp no enviado a ...{} (estado {})", ultimos4(telefono), respuesta.getStatusCode());
            }
            return ok;
        } catch (HttpStatusCodeException e) {
            log.warn("WhatsApp no enviado a ...{} (el servicio respondió {})", ultimos4(telefono), e.getStatusCode());
            return false;
        } catch (Exception e) {
            log.error("Error comunicándose con el servicio de WhatsApp para ...{}: {}", ultimos4(telefono),
                    e.getClass().getSimpleName());
            return false;
        }
    }

    // ------------------------------------------------- administración de la sesión

    /** Estado del servicio de WhatsApp; vacío si no responde. */
    public Optional<JsonNode> estado() {
        if (!estaConfigurado()) {
            return Optional.empty();
        }
        try {
            ResponseEntity<String> r = consultas.exchange(
                    url("/status"), HttpMethod.GET, new HttpEntity<>(cabeceras(false)), String.class);
            JsonNode json = objectMapper.readTree(r.getBody());
            ultimoEstadoConectado = json.path("logged_in").asBoolean(false);
            estadoConsultadoEn = System.currentTimeMillis();
            return Optional.of(json);
        } catch (Exception e) {
            log.warn("El servicio de WhatsApp no respondió al consultar el estado: {}", e.getClass().getSimpleName());
            ultimoEstadoConectado = false;
            estadoConsultadoEn = System.currentTimeMillis();
            return Optional.empty();
        }
    }

    /** Verdadero si hay un número vinculado y listo para enviar (con un breve caché). */
    public boolean estaConectado() {
        if (System.currentTimeMillis() - estadoConsultadoEn > VIGENCIA_ESTADO_MS) {
            estado();
        }
        return ultimoEstadoConectado;
    }

    /** Imagen PNG del QR para vincular, o vacío si no hay (por ejemplo, porque ya hay sesión). */
    public Optional<byte[]> qr() {
        if (!estaConfigurado()) {
            return Optional.empty();
        }
        try {
            ResponseEntity<byte[]> r = consultas.exchange(
                    url("/qr"), HttpMethod.GET, new HttpEntity<>(cabeceras(false)), byte[].class);
            return Optional.ofNullable(r.getBody());
        } catch (HttpStatusCodeException e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new NegocioException("El servicio de WhatsApp no responde");
        }
    }

    /** Pide el código de 8 caracteres para vincular con el número de teléfono (alternativa al QR). */
    public String solicitarCodigo(String telefono) {
        JsonNode respuesta = llamarAdministracion(HttpMethod.POST, "/codigo", Map.of("telefono", telefono));
        String codigo = respuesta.path("codigo").asText("");
        if (codigo.isBlank()) {
            throw new NegocioException("No se pudo obtener el código de vinculación");
        }
        return codigo;
    }

    public void reiniciarSesion() {
        llamarAdministracion(HttpMethod.POST, "/reiniciar-sesion", null);
        estadoConsultadoEn = 0;
    }

    private JsonNode llamarAdministracion(HttpMethod metodo, String ruta, Object cuerpo) {
        if (!estaConfigurado()) {
            throw new NegocioException("El servicio de WhatsApp no está configurado");
        }
        try {
            // La solicitud de código navega por WhatsApp Web y puede tardar: se usa el tiempo largo.
            ResponseEntity<String> r = envios.exchange(
                    url(ruta), metodo, new HttpEntity<>(cuerpo, cabeceras(cuerpo != null)), String.class);
            return objectMapper.readTree(r.getBody() == null ? "{}" : r.getBody());
        } catch (HttpStatusCodeException e) {
            // El microservicio responde con mensajes propios, pensados para mostrarse (p. ej. "ya hay sesión activa").
            String mensaje = mensajeDelServicio(e);
            throw new NegocioException(mensaje != null ? mensaje : "El servicio de WhatsApp rechazó la solicitud");
        } catch (Exception e) {
            throw new NegocioException("El servicio de WhatsApp no responde");
        }
    }

    private String mensajeDelServicio(HttpStatusCodeException e) {
        try {
            String texto = objectMapper.readTree(e.getResponseBodyAsString()).path("error").asText("");
            return texto.isBlank() || texto.length() > 200 ? null : texto;
        } catch (Exception ignorada) {
            return null;
        }
    }

    // ------------------------------------------------------------- utilidades

    private String url(String ruta) {
        return whatsappServiceUrl.replaceAll("/+$", "") + ruta;
    }

    private HttpHeaders cabeceras(boolean json) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-API-Key", apiKey);
        if (json) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return headers;
    }

    /**
     * Número en formato internacional solo con dígitos, o null si no sirve para enviar: vacío, con
     * dígitos ocultos por el PDF ("*****1234"), demasiado corto o un fijo sin indicativo.
     */
    public String normalizarTelefono(String telefonoRaw) {
        if (telefonoRaw == null || telefonoRaw.isBlank() || NUMERO_OCULTO.matcher(telefonoRaw).find()) {
            return null;
        }
        String digits = telefonoRaw.replaceAll("\\D", "");
        if (digits.length() == 10 && digits.startsWith("3")) {
            digits = defaultCountryCode + digits;
        }
        return digits.length() >= 11 && digits.length() <= 15 ? digits : null;
    }

    private static String ultimos4(String telefono) {
        return telefono.substring(Math.max(0, telefono.length() - 4));
    }

    /** Espera entre mensajes: se usa la configuración de la cola, no este servicio. */
    static Duration pausaEntre(int minimoSegundos, int maximoSegundos) {
        int min = Math.max(0, minimoSegundos);
        int max = Math.max(min, maximoSegundos);
        return Duration.ofSeconds(min + (long) (Math.random() * (max - min + 1)));
    }
}
