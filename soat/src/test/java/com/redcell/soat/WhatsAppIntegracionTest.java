package com.redcell.soat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redcell.soat.entity.HistorialRecordatorioSoat;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.entity.User;
import com.redcell.soat.repository.HistorialRecordatorioSoatRepository;
import com.redcell.soat.repository.PolizaRepository;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.services.RecordatorioSoatScheduler;
import com.redcell.soat.services.WhatsAppNotificationService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Servicio de WhatsApp y Resend simulados: se comprueba lo que el backend envía y cómo reacciona. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WhatsAppIntegracionTest {

    static final String CLAVE = "Segura#123@";
    static final String CLAVE_WHATSAPP = "clave-whatsapp-de-prueba-con-mas-de-24";
    static final ObjectMapper JSON = new ObjectMapper();
    static final AtomicInteger SERIE = new AtomicInteger();

    // --- servicio de WhatsApp simulado
    record Envio(String clave, JsonNode cuerpo) {
    }

    static final List<Envio> ENVIOS = new CopyOnWriteArrayList<>();
    static final List<String> CLAVES_RECIBIDAS = new CopyOnWriteArrayList<>();
    static volatile boolean conectado = true;
    static volatile int estadoEnvio = 200;
    static volatile int estadoCodigo = 200;
    static final HttpServer WHATSAPP = servidor(WhatsAppIntegracionTest::atenderWhatsapp);

    // --- Resend simulado
    static final List<JsonNode> CORREOS = new CopyOnWriteArrayList<>();
    static final HttpServer RESEND = servidor(ex -> {
        CORREOS.add(JSON.readTree(ex.getRequestBody().readAllBytes()));
        responder(ex, 200, "{}");
    });

    interface Atencion {
        void atender(HttpExchange ex) throws IOException;
    }

    static HttpServer servidor(Atencion atencion) {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/", ex -> {
                try {
                    atencion.atender(ex);
                } catch (Exception e) {
                    responder(ex, 500, "{}");
                }
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void responder(HttpExchange ex, int estado, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(estado, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }

    static void atenderWhatsapp(HttpExchange ex) throws IOException {
        String clave = ex.getRequestHeaders().getFirst("X-API-Key");
        CLAVES_RECIBIDAS.add(String.valueOf(clave));
        if (!CLAVE_WHATSAPP.equals(clave)) {
            responder(ex, 401, "{}");
            return;
        }
        String ruta = ex.getRequestURI().getPath();
        switch (ruta) {
            case "/status" -> responder(ex, 200, "{\"logged_in\":" + conectado + ",\"iniciado\":true,"
                    + "\"reiniciando\":false,\"qr_disponible\":" + !conectado + "}");
            case "/qr" -> {
                if (conectado) {
                    responder(ex, 404, "{}");
                } else {
                    ex.getResponseHeaders().add("Content-Type", "image/png");
                    byte[] png = { (byte) 0x89, 'P', 'N', 'G', 1, 2, 3 };
                    ex.sendResponseHeaders(200, png.length);
                    ex.getResponseBody().write(png);
                    ex.close();
                }
            }
            case "/codigo" -> responder(ex, estadoCodigo, estadoCodigo == 200
                    ? "{\"codigo\":\"ABCD-1234\"}" : "{\"error\":\"Ya hay una sesion activa, no se necesita codigo\"}");
            case "/reiniciar-sesion" -> responder(ex, 200, "{\"ok\":true}");
            case "/enviar" -> {
                ENVIOS.add(new Envio(clave, JSON.readTree(ex.getRequestBody().readAllBytes())));
                responder(ex, estadoEnvio, estadoEnvio == 200 ? "{\"success\":true}" : "{\"success\":false,\"error\":\"x\"}");
            }
            default -> responder(ex, 404, "{}");
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:h2:mem:wa;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        r.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        r.add("spring.datasource.username", () -> "sa");
        r.add("spring.datasource.password", () -> "");
        r.add("jwt.secret", () -> "s".repeat(64));
        r.add("whatsapp.service.url", () -> "http://127.0.0.1:" + WHATSAPP.getAddress().getPort());
        r.add("whatsapp.service.api-key", () -> CLAVE_WHATSAPP);
        r.add("whatsapp.pausa-minima-segundos", () -> "0");
        r.add("whatsapp.pausa-maxima-segundos", () -> "0");
        r.add("whatsapp.automatico", () -> "true");
        r.add("resend.api-url", () -> "http://127.0.0.1:" + RESEND.getAddress().getPort() + "/emails");
        r.add("resend.api-key", () -> "clave-resend");
        r.add("app.pdf.directorio", () -> System.getProperty("java.io.tmpdir") + "/redcell-wa-test-pdf");
        r.add("soat.recordatorios.cron", () -> "-");
        r.add("soat.recordatorios.reintento.cron", () -> "-");
        r.add("soat.limpieza.cron", () -> "-");
    }

    @LocalServerPort int puerto;
    @Autowired UserRepository usuarios;
    @Autowired PolizaRepository polizas;
    @Autowired HistorialRecordatorioSoatRepository historial;
    @Autowired RecordatorioSoatScheduler scheduler;
    @Autowired WhatsAppNotificationService whatsapp;
    @Autowired PasswordEncoder encoder;

    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void reiniciar() {
        conectado = true;
        estadoEnvio = 200;
        estadoCodigo = 200;
        whatsapp.estado();   // refresca el estado en caché
    }

    // ---------- utilidades ----------

    record Res(int status, byte[] cuerpo, HttpResponse<byte[]> raw) {
        JsonNode json() {
            try {
                return JSON.readTree(cuerpo);
            } catch (IOException e) {
                throw new IllegalStateException(new String(cuerpo), e);
            }
        }
    }

    Res pedir(String metodo, String ruta, String token, Object cuerpo) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
                .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(cuerpo)));
        if (cuerpo != null) b.header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.header("CF-Connecting-IP", "203.0.113." + (SERIE.incrementAndGet() % 250 + 1));
        HttpResponse<byte[]> r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Res(r.statusCode(), r.body(), r);
    }

    String token(String rol) throws Exception {
        int n = SERIE.incrementAndGet();
        User u = new User();
        u.setEmail("wa" + n + "@redcell.test");
        u.setUsername("wauser" + n);
        u.setPassword(encoder.encode(CLAVE));
        u.setRol(rol);
        usuarios.save(u);
        Res r = pedir("POST", "/api/auth/login", null, Map.of("email", u.getEmail(), "password", CLAVE));
        assertThat(r.status()).isEqualTo(200);
        return r.json().get("token").asText();
    }

    static void esperar(String que, BooleanSupplier condicion) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (condicion.getAsBoolean()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("No ocurrió a tiempo: " + que);
    }

    LocalDate fechaUnica() {
        return LocalDate.of(2031, 1, 1).plusDays(SERIE.incrementAndGet());
    }

    Poliza poliza(LocalDate hasta, String telefono, String email) {
        Poliza p = new Poliza();
        p.setPlaca("WAP" + (10 + SERIE.incrementAndGet() % 80) + "B");
        p.setPropietario("MARIA PEREZ");
        p.setTipoVehiculo("MOTO");
        p.setCilindraje(125);
        p.setHasta(hasta);
        p.setTelefono(telefono);
        p.setEmail(email);
        return polizas.save(p);
    }

    HistorialRecordatorioSoat filaDeHistorial(Poliza p) {
        return historial.findByPolizaIdAndTipoRecordatorioAndFechaVencimiento(p.getId(), "HOY", p.getHasta()).orElseThrow();
    }

    long enviosA(String telefono) {
        return ENVIOS.stream().filter(e -> telefono.equals(e.cuerpo().path("telefono").asText())).count();
    }

    long correosA(String correo) {
        return CORREOS.stream().filter(c -> correo.equals(c.path("to").get(0).asText())).count();
    }

    // ---------- administración de la sesión ----------

    @Test
    void soloUnAdminAdministraWhatsApp() throws Exception {
        String operador = token("OPERADOR");
        for (String[] ruta : new String[][] { { "GET", "/api/whatsapp/estado" }, { "GET", "/api/whatsapp/qr" },
                { "POST", "/api/whatsapp/codigo" }, { "POST", "/api/whatsapp/reiniciar" } }) {
            assertThat(pedir(ruta[0], ruta[1], operador, "POST".equals(ruta[0]) ? Map.of("telefono", "573001234567") : null)
                    .status()).as(ruta[1]).isEqualTo(403);
            assertThat(pedir(ruta[0], ruta[1], null, null).status()).as(ruta[1]).isEqualTo(401);
        }
    }

    @Test
    void elAdminVeElEstadoElQrYVinculaPorCodigo() throws Exception {
        String admin = token("ADMIN");
        conectado = true;
        JsonNode estado = pedir("GET", "/api/whatsapp/estado", admin, null).json();
        assertThat(estado.get("conectado").asBoolean()).isTrue();
        assertThat(estado.get("disponible").asBoolean()).isTrue();
        assertThat(estado.get("automatico").asBoolean()).isTrue();
        assertThat(pedir("GET", "/api/whatsapp/qr", admin, null).status()).isEqualTo(400);   // ya hay sesión

        conectado = false;
        Res qr = pedir("GET", "/api/whatsapp/qr", admin, null);
        assertThat(qr.status()).isEqualTo(200);
        assertThat(qr.raw().headers().firstValue("Content-Type").orElse("")).isEqualTo("image/png");
        assertThat(qr.raw().headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(qr.cuerpo()[1]).isEqualTo((byte) 'P');

        Res codigo = pedir("POST", "/api/whatsapp/codigo", admin, Map.of("telefono", "573001234567"));
        assertThat(codigo.json().get("codigo").asText()).isEqualTo("ABCD-1234");
        assertThat(pedir("POST", "/api/whatsapp/codigo", admin, Map.of("telefono", "12ab")).status()).isEqualTo(400);

        estadoCodigo = 409;   // el servicio explica por qué no (mensaje propio) y se muestra tal cual
        Res conflicto = pedir("POST", "/api/whatsapp/codigo", admin, Map.of("telefono", "573001234567"));
        assertThat(conflicto.status()).isEqualTo(400);
        assertThat(conflicto.json().get("message").asText()).contains("sesion activa");

        assertThat(pedir("POST", "/api/whatsapp/reiniciar", admin, null).status()).isEqualTo(200);
        assertThat(CLAVES_RECIBIDAS).allMatch(CLAVE_WHATSAPP::equals);   // siempre con la clave
    }

    // ---------- recordatorios automáticos ----------

    @Test
    void elRecordatorioSaleAutomaticoPorCorreoYWhatsAppYNoSeRepite() throws Exception {
        LocalDate hoy = fechaUnica();
        String correo = "cliente" + SERIE.incrementAndGet() + "@correo.test";
        Poliza p = poliza(hoy, "3001234567", correo);

        Map<String, Object> resumen = scheduler.ejecutarRecordatorios(hoy, null, false);
        assertThat(resumen.get("whatsappActivo")).isEqualTo(true);
        assertThat((int) resumen.get("encolados")).isEqualTo(1);

        esperar("WhatsApp y correo enviados", () -> enviosA("573001234567") == 1 && correosA(correo) == 1);
        esperar("historial con ambos canales", () -> {
            HistorialRecordatorioSoat h = filaDeHistorial(p);
            return Boolean.TRUE.equals(h.getEnviadoWhatsapp()) && Boolean.TRUE.equals(h.getEnviadoEmail());
        });
        Envio envio = ENVIOS.stream().filter(e -> "573001234567".equals(e.cuerpo().path("telefono").asText())).findFirst().orElseThrow();
        assertThat(envio.clave()).isEqualTo(CLAVE_WHATSAPP);
        assertThat(envio.cuerpo().get("mensaje").asText()).contains(p.getPlaca()).contains("Vence hoy");

        // el reintento horario no vuelve a enviar lo que ya salió
        Map<String, Object> segundo = scheduler.ejecutarRecordatorios(hoy, null, false);
        assertThat((int) segundo.get("encolados")).isZero();
        Thread.sleep(400);
        assertThat(enviosA("573001234567")).isEqualTo(1);
        assertThat(correosA(correo)).isEqualTo(1);

        // un administrador puede forzar el reenvío
        scheduler.ejecutarRecordatorios(hoy, null, true);
        esperar("reenvío forzado", () -> enviosA("573001234567") == 2);
    }

    @Test
    void sinNumeroVinculadoSoloSaleElCorreo() throws Exception {
        conectado = false;
        whatsapp.estado();
        LocalDate hoy = fechaUnica();
        String correo = "sinwa" + SERIE.incrementAndGet() + "@correo.test";
        Poliza p = poliza(hoy, "3009876543", correo);

        Map<String, Object> resumen = scheduler.ejecutarRecordatorios(hoy, null, false);
        assertThat(resumen.get("whatsappActivo")).isEqualTo(false);
        esperar("correo enviado", () -> correosA(correo) == 1);
        Thread.sleep(300);
        assertThat(enviosA("573009876543")).isZero();
        assertThat(filaDeHistorial(p).getEnviadoWhatsapp()).isFalse();   // sigue pendiente para el envío manual
    }

    @Test
    void losNumerosOcultosOInvalidosNoSeEnvian() throws Exception {
        LocalDate hoy = fechaUnica();
        String correo = "oculto" + SERIE.incrementAndGet() + "@correo.test";
        for (String telefono : List.of("*****1234", "1234", "6067401234", "XXXX4567", "")) {
            poliza(hoy, telefono, correo);
        }
        long antes = ENVIOS.size();
        scheduler.ejecutarRecordatorios(hoy, null, false);
        esperar("correos", () -> correosA(correo) == 5);
        Thread.sleep(300);
        assertThat(ENVIOS.size()).isEqualTo(antes);
        assertThat(whatsapp.normalizarTelefono("+57 300 123 4567")).isEqualTo("573001234567");
        assertThat(whatsapp.normalizarTelefono("573001234567")).isEqualTo("573001234567");
        assertThat(whatsapp.normalizarTelefono("*****4567")).isNull();
    }

    @Test
    void siElEnvioFallaQuedaPendienteYSeReintenta() throws Exception {
        LocalDate hoy = fechaUnica();
        Poliza p = poliza(hoy, "3011112222", null);

        estadoEnvio = 422;
        scheduler.ejecutarRecordatorios(hoy, null, false);
        esperar("intento fallido", () -> enviosA("573011112222") == 1);
        Thread.sleep(300);
        assertThat(filaDeHistorial(p).getEnviadoWhatsapp()).isFalse();

        estadoEnvio = 200;   // el reintento de la hora siguiente lo envía
        scheduler.ejecutarRecordatorios(hoy, null, false);
        esperar("reintento", () -> enviosA("573011112222") == 2);
        esperar("marcado como enviado", () -> Boolean.TRUE.equals(filaDeHistorial(p).getEnviadoWhatsapp()));
    }

    // ---------- envío manual ----------

    @Test
    void elEnvioManualPorWhatsAppExigeUnNumeroVinculado() throws Exception {
        String operador = token("OPERADOR");
        Poliza p = poliza(fechaUnica(), "3022223333", "m" + SERIE.incrementAndGet() + "@correo.test");
        String ruta = "/api/polizas/" + p.getId() + "/notificar";

        Res ok = pedir("POST", ruta, operador, Map.of("whatsapp", true, "gmail", false));
        assertThat(ok.status()).isEqualTo(202);
        esperar("envío manual", () -> enviosA("573022223333") == 1);

        conectado = false;
        whatsapp.estado();
        Res sinSesion = pedir("POST", ruta, operador, Map.of("whatsapp", true, "gmail", false));
        assertThat(sinSesion.status()).isEqualTo(400);
        assertThat(sinSesion.json().get("message").asText()).contains("no está conectado");
    }
}
