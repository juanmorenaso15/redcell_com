package com.redcell.soat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.entity.User;
import com.redcell.soat.repository.PolizaRepository;
import com.redcell.soat.repository.UserRepository;

/** Notas internas de cada póliza: guardar, validar, conservar al editar y pasar a la póliza renovada. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotasPolizaTest {

    static final String CLAVE = "Segura#123@";
    static final ObjectMapper JSON = new ObjectMapper();
    static final AtomicInteger SERIE = new AtomicInteger();
    static final Path ALMACEN = crearAlmacen();

    static Path crearAlmacen() {
        try {
            return Files.createTempDirectory("redcell-notas-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:h2:mem:notaspoliza;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        r.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        r.add("spring.datasource.username", () -> "sa");
        r.add("spring.datasource.password", () -> "");
        r.add("jwt.secret", () -> "s".repeat(64));
        r.add("app.pdf.directorio", () -> ALMACEN.toString());
        r.add("soat.recordatorios.cron", () -> "-");
        r.add("soat.limpieza.cron", () -> "-");
    }

    @LocalServerPort int puerto;
    @Autowired UserRepository usuarios;
    @Autowired PolizaRepository polizas;
    @Autowired PasswordEncoder encoder;

    final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, byte[] cuerpo) {
        String texto() {
            return new String(cuerpo, StandardCharsets.UTF_8);
        }
        JsonNode json() {
            try {
                return JSON.readTree(cuerpo);
            } catch (IOException e) {
                throw new IllegalStateException(texto(), e);
            }
        }
    }

    Res pedir(String metodo, String ruta, String token, byte[] cuerpo, String tipo, String... cabeceras) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
                .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(cuerpo));
        if (tipo != null) b.header("Content-Type", tipo);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (cabeceras.length > 0) b.headers(cabeceras);
        HttpResponse<byte[]> r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Res(r.statusCode(), r.body());
    }

    Res json(String metodo, String ruta, String token, Object cuerpo) throws Exception {
        return pedir(metodo, ruta, token, JSON.writeValueAsBytes(cuerpo), "application/json");
    }

    String token() throws Exception {
        int n = SERIE.incrementAndGet();
        User u = new User();
        u.setEmail("notas" + n + "@redcell.test");
        u.setUsername("notasuser" + n);
        u.setPassword(encoder.encode(CLAVE));
        u.setRol("OPERADOR");
        usuarios.save(u);
        Res r = pedir("POST", "/api/auth/login", null,
                JSON.writeValueAsBytes(Map.of("email", u.getEmail(), "password", CLAVE)),
                "application/json", "CF-Connecting-IP", "198.51.100." + n);
        assertThat(r.status()).isEqualTo(200);
        return r.json().get("token").asText();
    }

    static String placaNueva() {
        return "NTA%02dA".formatted(SERIE.incrementAndGet() % 100);
    }

    Poliza crearPoliza() {
        Poliza p = new Poliza();
        p.setPlaca(placaNueva());
        p.setTipoVehiculo("MOTO");
        p.setPropietario("Ana Pérez");
        p.setTipoDocumento("CC");
        p.setDocumento(1234567L);
        p.setDesde(LocalDate.now().minusMonths(1));
        p.setHasta(LocalDate.now().plusMonths(11));
        p.setActivo(true);
        return polizas.save(p);
    }

    Res subir(String token, byte[] contenido) throws Exception {
        String sep = "----notas" + SERIE.incrementAndGet();
        ByteArrayOutputStream cuerpo = new ByteArrayOutputStream();
        cuerpo.write(("--" + sep + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"soat.pdf\""
                + "\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        cuerpo.write(contenido);
        cuerpo.write(("\r\n--" + sep + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return pedir("POST", "/api/polizas/upload", token, cuerpo.toByteArray(), "multipart/form-data; boundary=" + sep);
    }

    String notasEnBase(Long id) {
        return polizas.findById(id).orElseThrow().getNotas();
    }

    // ---------- pruebas ----------

    @Test
    void sinSesionNoSePuedenGuardarNotas() throws Exception {
        Poliza p = crearPoliza();
        Res r = json("PATCH", "/api/polizas/" + p.getId() + "/notas", null, Map.of("notas", "hola"));
        assertThat(r.status()).isIn(401, 403);
        assertThat(notasEnBase(p.getId())).isNull();
    }

    @Test
    void guardaLasNotasYLasDevuelve() throws Exception {
        String t = token();
        Poliza p = crearPoliza();
        String texto = "El propietario real es Luis Gómez.\nLlamar después de las 5 p. m.";

        Res r = json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "  " + texto + "  "));

        assertThat(r.status()).as(r.texto()).isEqualTo(200);
        assertThat(r.json().get("notas").asText()).isEqualTo(texto);
        assertThat(r.json().get("id").asLong()).isEqualTo(p.getId());
        assertThat(notasEnBase(p.getId())).isEqualTo(texto);
    }

    @Test
    void unTextoVacioBorraLasNotas() throws Exception {
        String t = token();
        Poliza p = crearPoliza();
        json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "algo"));
        assertThat(notasEnBase(p.getId())).isEqualTo("algo");

        Res r = json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "   "));

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().get("notas").isNull()).isTrue();
        assertThat(notasEnBase(p.getId())).isNull();
    }

    @Test
    void rechazaNotasDemasiadoLargasSinTocarLasAnteriores() throws Exception {
        String t = token();
        Poliza p = crearPoliza();
        json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "original"));

        Res larga = json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "x".repeat(2001)));
        assertThat(larga.status()).isEqualTo(400);
        assertThat(larga.texto()).contains("2000");
        assertThat(notasEnBase(p.getId())).isEqualTo("original");

        Res justa = json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "x".repeat(2000)));
        assertThat(justa.status()).isEqualTo(200);
        assertThat(notasEnBase(p.getId())).hasSize(2000);
    }

    @Test
    void quitaCaracteresDeControlPeroConservaLosSaltosDeLinea() throws Exception {
        String t = token();
        Poliza p = crearPoliza();

        Res r = json("PATCH", "/api/polizas/" + p.getId() + "/notas", t,
                Map.of("notas", "linea 1\r\nlinea\u0000 2\u0007\tcon tab"));

        assertThat(r.status()).isEqualTo(200);
        assertThat(notasEnBase(p.getId())).isEqualTo("linea 1\nlinea 2\tcon tab");
    }

    @Test
    void unaPolizaInexistenteDaError() throws Exception {
        String t = token();
        Res r = json("PATCH", "/api/polizas/999999/notas", t, Map.of("notas", "x"));
        assertThat(r.status()).isEqualTo(400);
    }

    @Test
    void editarLaPolizaNoBorraLasNotas() throws Exception {
        String t = token();
        Poliza p = crearPoliza();
        json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "dato importante"));

        Res r = json("PUT", "/api/polizas/" + p.getId(), t, Map.of("propietario", "Otro Nombre"));

        assertThat(r.status()).as(r.texto()).isEqualTo(200);
        assertThat(r.json().get("notas").asText()).isEqualTo("dato importante");
        assertThat(notasEnBase(p.getId())).isEqualTo("dato importante");
    }

    @Test
    void laListaIncluyeLasNotas() throws Exception {
        String t = token();
        Poliza p = crearPoliza();
        json("PATCH", "/api/polizas/" + p.getId() + "/notas", t, Map.of("notas", "visible en la lista"));

        Res r = pedir("GET", "/api/polizas?size=200", t, null, null);

        assertThat(r.status()).isEqualTo(200);
        boolean encontrada = false;
        for (JsonNode fila : r.json().get("content")) {
            if (fila.get("id").asLong() == p.getId()) {
                assertThat(fila.get("notas").asText()).isEqualTo("visible en la lista");
                encontrada = true;
            }
        }
        assertThat(encontrada).as("la póliza aparece en la lista").isTrue();
    }

    @Test
    void alRenovarElSoatLasNotasPasanALaPolizaNueva() throws Exception {
        String t = token();
        String placa = placaNueva();
        byte[] pdf = PdfDocumentosTest.pdfDePoliza(placa);

        assertThat(subir(t, pdf).status()).isEqualTo(200);
        Poliza primera = polizas.findByPlacaAndActivoTrue(placa).orElseThrow();
        assertThat(primera.getNotas()).isNull();
        json("PATCH", "/api/polizas/" + primera.getId() + "/notas", t, Map.of("notas", "Propietario distinto al de la tarjeta"));

        assertThat(subir(t, pdf).status()).isEqualTo(200);

        Poliza nueva = polizas.findByPlacaAndActivoTrue(placa).orElseThrow();
        assertThat(nueva.getId()).isNotEqualTo(primera.getId());
        assertThat(nueva.getNotas()).isEqualTo("Propietario distinto al de la tarjeta");
        assertThat(notasEnBase(primera.getId())).isEqualTo("Propietario distinto al de la tarjeta");
    }
}
