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
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
import com.redcell.soat.entity.PolizaDocumento;
import com.redcell.soat.entity.User;
import com.redcell.soat.repository.PolizaDocumentoRepository;
import com.redcell.soat.repository.PolizaRepository;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.services.AlmacenPdfService;
import com.redcell.soat.services.LimpiezaPolizasScheduler;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PdfDocumentosTest {

    static final String CLAVE = "Segura#123@";
    static final ObjectMapper JSON = new ObjectMapper();
    static final AtomicInteger SERIE = new AtomicInteger();
    static final Path ALMACEN = crearAlmacen();

    static Path crearAlmacen() {
        try {
            return Files.createTempDirectory("redcell-pdf-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:h2:mem:pdfdocs;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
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
    @Autowired PolizaDocumentoRepository documentos;
    @Autowired AlmacenPdfService almacen;
    @Autowired LimpiezaPolizasScheduler limpieza;
    @Autowired PasswordEncoder encoder;

    final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, byte[] cuerpo, HttpResponse<byte[]> raw) {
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
        String cabecera(String nombre) {
            return raw.headers().firstValue(nombre).orElse("");
        }
    }

    String token() throws Exception {
        int n = SERIE.incrementAndGet();
        User u = new User();
        u.setEmail("pdf" + n + "@redcell.test");
        u.setUsername("pdfuser" + n);
        u.setPassword(encoder.encode(CLAVE));
        u.setRol("OPERADOR");
        usuarios.save(u);
        Res r = pedir("POST", "/api/auth/login", null, JSON.writeValueAsBytes(Map.of("email", u.getEmail(), "password", CLAVE)),
                "application/json", "CF-Connecting-IP", "198.51.100." + n);
        assertThat(r.status()).isEqualTo(200);
        return r.json().get("token").asText();
    }

    Res pedir(String metodo, String ruta, String token, byte[] cuerpo, String tipo, String... cabeceras) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta))
                .method(metodo, cuerpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(cuerpo));
        if (tipo != null) b.header("Content-Type", tipo);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (cabeceras.length > 0) b.headers(cabeceras);
        HttpResponse<byte[]> r = http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        return new Res(r.statusCode(), r.body(), r);
    }

    static byte[] pdf(String texto) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage pagina = new PDPage();
            d.addPage(pagina);
            try (PDPageContentStream c = new PDPageContentStream(d, pagina)) {
                c.beginText();
                c.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 8);
                c.newLineAtOffset(20, 760);
                c.showText(texto);
                c.endText();
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    static String placaNueva() {
        return "TST%02dA".formatted(SERIE.incrementAndGet() % 100);
    }

    static byte[] pdfDePoliza(String placa) throws IOException {
        return pdf("LA PREVISORA S.A. PLACA " + placa + " MOTO CILINDRAJE 125 MODELO 2022");
    }

    Res subir(String token, String nombre, byte[] contenido) throws Exception {
        String sep = "----pdf" + SERIE.incrementAndGet();
        ByteArrayOutputStream cuerpo = new ByteArrayOutputStream();
        cuerpo.write(("--" + sep + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + nombre
                + "\"\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        cuerpo.write(contenido);
        cuerpo.write(("\r\n--" + sep + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return pedir("POST", "/api/polizas/upload", token, cuerpo.toByteArray(), "multipart/form-data; boundary=" + sep);
    }

    static String sha256(byte[] datos) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(datos));
    }

    Poliza activa(String placa) {
        return polizas.findByPlacaAndActivoTrue(placa).orElseThrow();
    }

    // ---------- pruebas ----------

    @Test
    void laSubidaGuardaElArchivoYSuRegistro() throws Exception {
        String t = token();
        String placa = placaNueva();
        byte[] original = pdfDePoliza(placa);
        Res subida = subir(t, "carpeta/sub/mi poliza.pdf", original);
        assertThat(subida.status()).as(subida.texto()).isEqualTo(200);

        Poliza poliza = activa(placa);
        Res lista = pedir("GET", "/api/polizas/" + poliza.getId() + "/documentos", t, null, null);
        assertThat(lista.status()).isEqualTo(200);
        assertThat(lista.json()).hasSize(1);
        JsonNode doc = lista.json().get(0);
        assertThat(doc.get("nombreOriginal").asText()).isEqualTo("mi poliza.pdf");   // sin la ruta del cliente
        assertThat(doc.get("sha256").asText()).isEqualTo(sha256(original));
        assertThat(doc.get("tamanoBytes").asLong()).isEqualTo(original.length);
        assertThat(doc.get("subidoPor").asText()).endsWith("@redcell.test");
        assertThat(doc.has("rutaRelativa")).isFalse();    // la ruta del servidor no sale en la API

        Res ver = pedir("GET", "/api/documentos/" + doc.get("id").asLong() + "/archivo", t, null, null);
        assertThat(ver.status()).isEqualTo(200);
        assertThat(ver.cuerpo()).isEqualTo(original);
        assertThat(ver.cabecera("Content-Type")).isEqualTo("application/pdf");
        assertThat(ver.cabecera("Content-Disposition")).startsWith("inline").contains("soat-" + placa + ".pdf");
        assertThat(ver.cabecera("Cache-Control")).contains("no-store");
        assertThat(ver.cabecera("X-Content-Type-Options")).isEqualTo("nosniff");

        Res bajar = pedir("GET", "/api/documentos/" + doc.get("id").asLong() + "/archivo?descargar=true", t, null, null);
        assertThat(bajar.cabecera("Content-Disposition")).startsWith("attachment");

        PolizaDocumento fila = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(poliza.getId()).get(0);
        assertThat(Files.readAllBytes(almacen.resolver(fila.getRutaRelativa()))).isEqualTo(original);
    }

    @Test
    void sinSesionOConDatosInexistentes() throws Exception {
        String t = token();
        assertThat(pedir("GET", "/api/documentos/1/archivo", null, null, null).status()).isEqualTo(401);
        assertThat(pedir("GET", "/api/polizas/1/documentos", null, null, null).status()).isEqualTo(401);
        Res noExiste = pedir("GET", "/api/documentos/987654/archivo", t, null, null);
        assertThat(noExiste.status()).isEqualTo(400);
        assertThat(noExiste.json().get("message").asText()).isEqualTo("Documento no encontrado");
        assertThat(pedir("GET", "/api/polizas/987654/documentos", t, null, null).status()).isEqualTo(400);
    }

    @Test
    void siFaltaElArchivoSeInformaSinDetallesInternos() throws Exception {
        String t = token();
        String placa = placaNueva();
        subir(t, "p.pdf", pdfDePoliza(placa));
        PolizaDocumento doc = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(activa(placa).getId()).get(0);
        Files.delete(almacen.resolver(doc.getRutaRelativa()));
        Res r = pedir("GET", "/api/documentos/" + doc.getId() + "/archivo", t, null, null);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.texto()).contains("ya no está disponible").doesNotContain(ALMACEN.toString());
    }

    @Test
    void unaRutaMaliciosaEnLaBaseNoSeLee() throws Exception {
        String t = token();
        String placa = placaNueva();
        subir(t, "p.pdf", pdfDePoliza(placa));
        Poliza poliza = activa(placa);
        for (String ruta : List.of("../../../../../../etc/passwd", "/etc/passwd", "2026/../../fuera.pdf", "..")) {
            PolizaDocumento doc = new PolizaDocumento();
            doc.setPolizaId(poliza.getId());
            doc.setNombreOriginal("x.pdf");
            doc.setRutaRelativa(ruta);
            doc.setSha256("0".repeat(64));
            doc.setTamanoBytes(1L);
            doc.setSubidoPor("prueba");
            documentos.save(doc);
            Res r = pedir("GET", "/api/documentos/" + doc.getId() + "/archivo", t, null, null);
            assertThat(r.status()).as(ruta).isEqualTo(400);
            assertThat(r.texto()).as(ruta).doesNotContain("root:");
        }
    }

    @Test
    void eliminarLaPolizaBorraSuArchivoYSuRegistro() throws Exception {
        String t = token();
        String placa = placaNueva();
        subir(t, "p.pdf", pdfDePoliza(placa));
        Poliza poliza = activa(placa);
        PolizaDocumento doc = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(poliza.getId()).get(0);
        Path archivo = almacen.resolver(doc.getRutaRelativa());
        assertThat(archivo).exists();

        assertThat(pedir("DELETE", "/api/polizas/" + poliza.getId(), t, null, null).status()).isEqualTo(200);
        assertThat(archivo).doesNotExist();
        assertThat(documentos.findById(doc.getId())).isEmpty();
    }

    @Test
    void laLimpiezaSemanalQuitaLasInactivasConSuPdfYDejaLaActiva() throws Exception {
        String t = token();
        String placa = placaNueva();
        subir(t, "primera.pdf", pdfDePoliza(placa));
        Poliza primera = activa(placa);
        PolizaDocumento docViejo = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(primera.getId()).get(0);
        byte[] segundoPdf = pdfDePoliza(placa);
        subir(t, "segunda.pdf", segundoPdf);

        Poliza segunda = activa(placa);
        assertThat(segunda.getId()).isNotEqualTo(primera.getId());
        assertThat(polizas.findById(primera.getId()).orElseThrow().getActivo()).isFalse();
        Path archivoViejo = almacen.resolver(docViejo.getRutaRelativa());
        assertThat(archivoViejo).exists();   // hasta la limpieza semanal se conserva

        Map<String, Object> resumen = limpieza.limpiarPolizasInactivas();
        assertThat((int) resumen.get("polizasEliminadas")).isGreaterThanOrEqualTo(1);
        assertThat(polizas.findById(primera.getId())).isEmpty();
        assertThat(documentos.findById(docViejo.getId())).isEmpty();
        assertThat(archivoViejo).doesNotExist();

        List<PolizaDocumento> vigentes = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(segunda.getId());
        assertThat(vigentes).hasSize(1);
        Res ver = pedir("GET", "/api/documentos/" + vigentes.get(0).getId() + "/archivo", t, null, null);
        assertThat(ver.cuerpo()).isEqualTo(segundoPdf);
    }

    @Test
    void elMetodoQueEjecutaElRelojBorraLasInactivasConSuPdf() throws Exception {
        // El reloj de Spring llama a limpiarPolizasInactivasProgramado(), no a limpiarPolizasInactivas().
        // Se prueba aparte porque la llamada directa de la prueba anterior tiene su propia transacción
        // y no habría notado que el reloj fallaba sin borrar nada.
        String t = token();
        String placa = placaNueva();
        subir(t, "primera.pdf", pdfDePoliza(placa));
        Poliza primera = activa(placa);
        PolizaDocumento docViejo = documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(primera.getId()).get(0);
        subir(t, "segunda.pdf", pdfDePoliza(placa));
        Poliza segunda = activa(placa);
        Path archivoViejo = almacen.resolver(docViejo.getRutaRelativa());
        assertThat(polizas.findById(primera.getId()).orElseThrow().getActivo()).isFalse();
        assertThat(archivoViejo).exists();

        limpieza.limpiarPolizasInactivasProgramado();

        assertThat(polizas.findById(primera.getId())).isEmpty();
        assertThat(documentos.findById(docViejo.getId())).isEmpty();
        assertThat(archivoViejo).doesNotExist();
        assertThat(polizas.findById(segunda.getId())).isPresent();
        assertThat(documentos.findByPolizaIdOrderBySubidoEnDescIdDesc(segunda.getId())).hasSize(1);
    }

    @Test
    void elBarridoQuitaSoloLosArchivosHuerfanosAntiguos() throws Exception {
        Path carpeta = ALMACEN.resolve("2020/01");
        Files.createDirectories(carpeta);
        Path viejo = Files.write(carpeta.resolve("huerfano-viejo.pdf"), new byte[] { 1 });
        Path temporalViejo = Files.write(carpeta.resolve("subida-1.tmp"), new byte[] { 1 });
        Path reciente = Files.write(carpeta.resolve("huerfano-reciente.pdf"), new byte[] { 1 });
        FileTime hace3Dias = FileTime.from(Instant.now().minusSeconds(3 * 86400));
        Files.setLastModifiedTime(viejo, hace3Dias);
        Files.setLastModifiedTime(temporalViejo, hace3Dias);

        limpieza.limpiarPolizasInactivas();
        assertThat(viejo).doesNotExist();
        assertThat(temporalViejo).doesNotExist();
        assertThat(reciente).exists();
    }

    @Test
    void soloSeGuardanPdfDeVerdad() throws Exception {
        String t = token();
        Res r = subir(t, "falso.pdf", "<html>no soy un pdf</html>".getBytes(StandardCharsets.UTF_8));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().get("message").asText()).isEqualTo("Solo se permiten archivos en formato PDF");
        assertThat(AlmacenPdfService.class).isNotNull();
        assertThat(documentos.findAll()).noneMatch(d -> d.getNombreOriginal().equals("falso.pdf"));
    }

    @Test
    void unaSubidaQueFallaNoDejaArchivosSueltos() throws Exception {
        String t = token();
        long antes;
        try (var archivos = Files.walk(ALMACEN)) {
            antes = archivos.filter(Files::isRegularFile).count();
        }
        // PDF válido pero de una aseguradora desconocida: se rechaza antes de guardar nada
        Res r = subir(t, "otra.pdf", pdf("documento cualquiera sin aseguradora"));
        assertThat(r.status()).isEqualTo(400);
        try (var archivos = Files.walk(ALMACEN)) {
            assertThat(archivos.filter(Files::isRegularFile).count()).isEqualTo(antes);
        }
    }

    // ---------- SOAT de AXA con el diseño nuevo: fechas por columnas y capacidad de cientos ----------

    /** Réplica con datos inventados: los años, los meses y los días se dibujan por separado (expedición, desde, hasta). */
    static byte[] pdfAxaConFechasPorColumnas(String placa) throws IOException {
        PDType1Font fuente = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage pagina = new PDPage();
            d.addPage(pagina);
            try (PDPageContentStream c = new PDPageContentStream(d, pagina)) {
                c.setFont(fuente, 8);
                String[][] lineas = {
                    {"20", "780", "AXA COLPATRIA  www.axacolpatria.co"},
                    {"70", "740", "2026"}, {"148", "740", "2026"}, {"224", "740", "2027"},
                    {"88", "740", "03"}, {"166", "740", "03"}, {"242", "740", "03"},
                    {"102", "740", "18"}, {"180", "740", "19"}, {"257", "740", "18"},
                    {"20", "700", "3660000003"}, {"80", "700", placa}, {"150", "700", "VEH.PARTICULARES 6 O MAS"},
                    {"300", "700", "Particular"}, {"402", "700", "2755"}, {"472", "700", "2024"},
                    {"20", "680", "7"}, {"60", "680", "TOYOTA"}, {"60", "668", "FORTUNER WAGON"},
                    {"20", "640", "TESTM000004 TESTCHASIS00000004 TESTCHASIS00000004 615"},
                    {"20", "620", "RIOS CASTRO, LUIS ALBERTO 3009876543 CC 79000111 ARMENIA"},
                    {"20", "600", "1306 26 10000003 3660000003 CALI"},
                    {"20", "580", "621 $700.600,00 $364.300,00 $2.400,00"},
                    {"20", "560", "$1.067.300,00"},
                };
                for (String[] l : lineas) {
                    c.beginText();
                    c.newLineAtOffset(Float.parseFloat(l[0]), Float.parseFloat(l[1]));
                    c.showText(l[2]);
                    c.endText();
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void unSoatDeAxaConFechasPorColumnasQuedaGuardadoConSuVigenciaYSuCapacidad() throws Exception {
        String t = token();
        String placa = placaNueva();
        Res subida = subir(t, "axa.pdf", pdfAxaConFechasPorColumnas(placa));
        assertThat(subida.status()).as(subida.texto()).isEqualTo(200);

        Poliza p = activa(placa);
        assertThat(p.getDesde()).isEqualTo(java.time.LocalDate.of(2026, 3, 19));
        assertThat(p.getHasta()).isEqualTo(java.time.LocalDate.of(2027, 3, 18));
        assertThat(p.getCapacidadToneladas()).isEqualByComparingTo("615");
        assertThat(p.getTotalPagar()).isNotNull();

        // El formulario de edición devuelve las 615 toneladas tal cual y el servidor las acepta.
        Res editar = pedir("PUT", "/api/polizas/" + p.getId(), t,
                JSON.writeValueAsBytes(Map.of("capacidadToneladas", 615)), "application/json");
        assertThat(editar.status()).as(editar.texto()).isEqualTo(200);
        assertThat(activa(placa).getCapacidadToneladas()).isEqualByComparingTo("615");
    }
}
