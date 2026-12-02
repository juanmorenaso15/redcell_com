package com.redcell.soat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.SecretKey;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.entity.User;
import com.redcell.soat.repository.ConfiguracionTarifaRepository;
import com.redcell.soat.repository.PolizaRepository;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.services.JwtService;
import com.sun.net.httpserver.HttpServer;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityRegressionTest {

    static final String CLAVE = "Segura#123@";
    static final String SECRETO = "s".repeat(64);
    static final List<JsonNode> CORREOS = new CopyOnWriteArrayList<>();
    static final ObjectMapper JSON = new ObjectMapper();
    static final AtomicInteger SERIE = new AtomicInteger();
    static final HttpServer RESEND = iniciarResendFalso();

    static HttpServer iniciarResendFalso() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/emails", ex -> {
                CORREOS.add(JSON.readTree(ex.getRequestBody().readAllBytes()));
                ex.sendResponseHeaders(200, -1);
                ex.close();
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry r) {
        String pg = System.getProperty("pg.url");
        r.add("spring.datasource.url", () -> pg != null ? pg : "jdbc:h2:mem:redcell;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        r.add("spring.datasource.driver-class-name", () -> pg != null ? "org.postgresql.Driver" : "org.h2.Driver");
        r.add("spring.datasource.username", () -> pg != null ? "redcell_test" : "sa");
        r.add("spring.datasource.password", () -> "");
        r.add("jwt.secret", () -> SECRETO);
        r.add("resend.api-url", () -> "http://127.0.0.1:" + RESEND.getAddress().getPort() + "/emails");
        r.add("resend.api-key", () -> "clave-de-prueba");
        r.add("soat.recordatorios.cron", () -> "-");
        r.add("soat.limpieza.cron", () -> "-");
        r.add("spring.jpa.properties.hibernate.session_factory.statement_inspector", () -> CapturaSql.class.getName());
    }

    public static class CapturaSql implements org.hibernate.resource.jdbc.spi.StatementInspector {
        static final List<String> SENTENCIAS = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            SENTENCIAS.add(sql);
            return sql;
        }
    }

    @LocalServerPort int puerto;
    @Autowired UserRepository usuarios;
    @Autowired PolizaRepository polizas;
    @Autowired ConfiguracionTarifaRepository tarifas;
    @Autowired PasswordEncoder encoder;
    @Autowired JwtService jwt;
    @Autowired ApplicationContext contexto;

    final HttpClient http = HttpClient.newHttpClient();

    // ---------- utilidades ----------

    record Res(int status, String cuerpo, HttpResponse<String> raw) {
        JsonNode json() {
            try {
                return JSON.readTree(cuerpo);
            } catch (IOException e) {
                throw new IllegalStateException(cuerpo, e);
            }
        }
        String mensaje() {
            return json().path("message").asText();
        }
    }

    static String ipNueva() {
        int n = SERIE.incrementAndGet();
        return "198.51." + (n / 250) + "." + (n % 250 + 1);
    }

    User crear(String rol, boolean activo) {
        int n = SERIE.incrementAndGet();
        User u = new User();
        u.setEmail("u" + n + "@redcell.test");
        u.setUsername("usuario" + n);
        u.setPassword(encoder.encode(CLAVE));
        u.setRol(rol);
        u.setEstado(activo);
        return usuarios.save(u);
    }

    Res enviar(String metodo, String ruta, String token, Object cuerpo, String... cabeceras) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + puerto + ruta));
            String json = cuerpo == null ? null : (cuerpo instanceof String s ? s : JSON.writeValueAsString(cuerpo));
            b.method(metodo, json == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json));
            if (json != null) b.header("Content-Type", "application/json");
            if (token != null) b.header("Authorization", "Bearer " + token);
            if (cabeceras.length > 0) b.headers(cabeceras);
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Res(r.statusCode(), r.body(), r);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Res login(String email, String clave, String ip) {
        return enviar("POST", "/api/auth/login", null, Map.of("email", email, "password", clave),
                "CF-Connecting-IP", ip);
    }

    String token(User u) {
        Res r = login(u.getEmail(), CLAVE, ipNueva());
        assertThat(r.status()).as(r.cuerpo()).isEqualTo(200);
        return r.json().get("token").asText();
    }

    Res olvido(String email) {
        return enviar("POST", "/api/auth/forgot-password", null, Map.of("email", email),
                "CF-Connecting-IP", ipNueva());
    }

    Res restablecer(String email, String codigo, String nueva) {
        return enviar("POST", "/api/auth/reset-password", null,
                Map.of("email", email, "token", codigo, "newPassword", nueva), "CF-Connecting-IP", ipNueva());
    }

    JsonNode esperarCorreo(String destino) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            for (int j = CORREOS.size() - 1; j >= 0; j--) {
                if (CORREOS.get(j).path("to").get(0).asText().equals(destino)) return CORREOS.get(j);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No llegó correo a " + destino);
    }

    String codigoRecibido(String destino) throws InterruptedException {
        Matcher m = Pattern.compile("class=\"code\">(\\d{6})<").matcher(esperarCorreo(destino).get("html").asText());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    static String otroCodigo(String codigo) {
        return String.valueOf(100000 + ((Integer.parseInt(codigo) - 100000 + 1) % 900000));
    }

    // ---------- login ----------

    @Test
    void loginCorrectoEntregaTokenUtilizable() {
        User u = crear("ADMIN", true);
        Res perfil = enviar("GET", "/api/auth/perfil", token(u), null);
        assertThat(perfil.status()).isEqualTo(200);
        assertThat(perfil.cuerpo()).contains(u.getEmail()).doesNotContain("password").doesNotContain("resetToken");
    }

    @Test
    void loginNoRevelaQueCuentasExisten() {
        User u = crear("OPERADOR", true);
        String inexistente = "nadie" + SERIE.incrementAndGet() + "@redcell.test";
        String ip = ipNueva();
        for (int i = 0; i < 3; i++) {
            Res a = login(u.getEmail(), "mala", ip);
            Res b = login(inexistente, "mala", ip);
            assertThat(a.status()).isEqualTo(400);
            assertThat(b.status()).isEqualTo(400);
            assertThat(a.mensaje()).isEqualTo("Credenciales incorrectas");
            assertThat(b.mensaje()).isEqualTo("Credenciales incorrectas");
        }
        assertThat(login(u.getEmail(), CLAVE, ip).mensaje()).startsWith("Cuenta bloqueada temporalmente");
        assertThat(login(inexistente, "mala", ip).mensaje()).startsWith("Cuenta bloqueada temporalmente");
    }

    @Test
    void estadoYRolSoloSeInformanConLaClaveCorrecta() {
        User inactivo = crear("OPERADOR", false);
        User sinRol = crear(null, true);
        assertThat(login(inactivo.getEmail(), "mala", ipNueva()).mensaje()).isEqualTo("Credenciales incorrectas");
        assertThat(login(inactivo.getEmail(), CLAVE, ipNueva()).mensaje()).isEqualTo("Usuario inactivo o suspendido");
        assertThat(login(sinRol.getEmail(), CLAVE, ipNueva()).mensaje()).contains("rol válido");
    }

    @Test
    void peticionesSimultaneasNoSaltanElBloqueo() {
        User u = crear("OPERADOR", true);
        String ip = ipNueva();
        var pool = Executors.newFixedThreadPool(20);
        try {
            List<CompletableFuture<Res>> envios = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                envios.add(CompletableFuture.supplyAsync(() -> login(u.getEmail(), "mala", ip), pool));
            }
            List<String> mensajes = envios.stream().map(f -> f.join().mensaje()).toList();
            assertThat(mensajes.stream().filter("Credenciales incorrectas"::equals).count()).isEqualTo(3);
            assertThat(mensajes.stream().filter(m -> m.startsWith("Cuenta bloqueada")).count()).isEqualTo(17);
            assertThat(usuarios.findById(u.getId()).orElseThrow().getFailedAttempts()).isEqualTo(3);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void elBloqueoEscalaYSeReiniciaAlEntrar() {
        User u = crear("OPERADOR", true);
        String ip = ipNueva();
        for (int i = 0; i < 3; i++) login(u.getEmail(), "mala", ip);
        usuarios.actualizarIntentos(u.getId(), 3, LocalDateTime.now().minusSeconds(61));
        assertThat(login(u.getEmail(), "mala", ip).mensaje()).isEqualTo("Credenciales incorrectas");
        String bloqueo = login(u.getEmail(), CLAVE, ip).mensaje();
        Matcher m = Pattern.compile("(\\d+) segundos").matcher(bloqueo);
        assertThat(m.find()).isTrue();
        assertThat(Integer.parseInt(m.group(1))).isBetween(100, 120);

        usuarios.actualizarIntentos(u.getId(), 4, LocalDateTime.now().minusSeconds(121));
        assertThat(login(u.getEmail(), CLAVE, ip).status()).isEqualTo(200);
        User despues = usuarios.findById(u.getId()).orElseThrow();
        assertThat(despues.getFailedAttempts()).isZero();
        assertThat(despues.getLockTime()).isNull();

        // tras una hora sin fallos vuelve a tener los tres intentos
        usuarios.actualizarIntentos(u.getId(), 9, LocalDateTime.now().minusHours(2));
        login(u.getEmail(), "mala", ip);
        assertThat(usuarios.findById(u.getId()).orElseThrow().getFailedAttempts()).isEqualTo(1);
    }

    @Test
    void limitePorIpEnLogin() {
        String ip = ipNueva();
        for (int i = 0; i < 30; i++) {
            assertThat(login("ip" + i + "@redcell.test", "x", ip).status()).isEqualTo(400);
        }
        Res r = login("ip31@redcell.test", "x", ip);
        assertThat(r.status()).isEqualTo(429);
        assertThat(r.raw().headers().firstValue("Retry-After")).isPresent();
        assertThat(login("ip32@redcell.test", "x", ipNueva()).status()).isEqualTo(400);
    }

    // ---------- recuperación ----------

    @Test
    void recuperacionCompletaRevocaSesionesAnteriores() throws Exception {
        User u = crear("OPERADOR", true);
        User otro = crear("ADMIN", true);
        String viejo = token(u);
        assertThat(olvido(u.getEmail()).status()).isEqualTo(200);
        String codigo = codigoRecibido(u.getEmail());
        assertThat(usuarios.findById(u.getId()).orElseThrow().getResetToken()).doesNotContain(codigo).hasSize(64);

        // el código de una cuenta no sirve para otra
        assertThat(restablecer(otro.getEmail(), codigo, "Nueva#456@abc").status()).isEqualTo(400);
        // sin correo ya no se acepta
        assertThat(enviar("POST", "/api/auth/reset-password", null,
                Map.of("token", codigo, "newPassword", "Nueva#456@abc"), "CF-Connecting-IP", ipNueva()).status())
                .isEqualTo(400);
        assertThat(restablecer(u.getEmail(), codigo, CLAVE).mensaje()).contains("no puede ser igual");

        Res ok = restablecer(u.getEmail(), codigo, "Nueva#456@abc");
        assertThat(ok.status()).as(ok.cuerpo()).isEqualTo(200);
        assertThat(enviar("GET", "/api/auth/perfil", viejo, null).status()).isEqualTo(401);
        assertThat(login(u.getEmail(), CLAVE, ipNueva()).status()).isEqualTo(400);
        Res nuevo = login(u.getEmail(), "Nueva#456@abc", ipNueva());
        assertThat(nuevo.status()).isEqualTo(200);
        assertThat(enviar("GET", "/api/auth/perfil", nuevo.json().get("token").asText(), null).status())
                .isEqualTo(200);
        assertThat(restablecer(u.getEmail(), codigo, "Otra#789@abcd").status()).isEqualTo(400);
    }

    @Test
    void elCodigoMuereAlQuintoFallo() throws Exception {
        User u = crear("OPERADOR", true);
        olvido(u.getEmail());
        String codigo = codigoRecibido(u.getEmail());
        for (int i = 0; i < 5; i++) {
            assertThat(restablecer(u.getEmail(), otroCodigo(codigo), "Nueva#456@abc").status()).isEqualTo(400);
        }
        assertThat(usuarios.findById(u.getId()).orElseThrow().getResetToken()).isNull();
        assertThat(restablecer(u.getEmail(), codigo, "Nueva#456@abc").status()).isEqualTo(400);
    }

    @Test
    void cuatroFallosTodaviaPermitenElCodigoCorrecto() throws Exception {
        User u = crear("OPERADOR", true);
        olvido(u.getEmail());
        String codigo = codigoRecibido(u.getEmail());
        for (int i = 0; i < 4; i++) restablecer(u.getEmail(), otroCodigo(codigo), "Nueva#456@abc");
        assertThat(restablecer(u.getEmail(), codigo, "Nueva#456@abc").status()).isEqualTo(200);
    }

    @Test
    void codigoVencidoODeCuentaDesactivadaNoSirve() throws Exception {
        User vencido = crear("OPERADOR", true);
        olvido(vencido.getEmail());
        String c1 = codigoRecibido(vencido.getEmail());
        String huella = usuarios.findById(vencido.getId()).orElseThrow().getResetToken();
        usuarios.guardarCodigoRecuperacion(vencido.getId(), huella, LocalDateTime.now().minusSeconds(1));
        assertThat(restablecer(vencido.getEmail(), c1, "Nueva#456@abc").status()).isEqualTo(400);

        User admin = crear("ADMIN", true);
        User baja = crear("OPERADOR", true);
        olvido(baja.getEmail());
        String c2 = codigoRecibido(baja.getEmail());
        assertThat(enviar("PATCH", "/api/auth/usuarios/" + baja.getId() + "/estado?activo=false", token(admin), null)
                .status()).isEqualTo(200);
        assertThat(usuarios.findById(baja.getId()).orElseThrow().getResetToken()).isNull();
        assertThat(restablecer(baja.getEmail(), c2, "Nueva#456@abc").status()).isEqualTo(400);
    }

    @Test
    void olvidoRespondeIgualExistaONoYLimitaReenvios() throws Exception {
        User u = crear("OPERADOR", true);
        String nadie = "fantasma" + SERIE.incrementAndGet() + "@redcell.test";
        Res a = olvido(u.getEmail());
        Res b = olvido(nadie);
        assertThat(a.status()).isEqualTo(200);
        assertThat(b.status()).isEqualTo(200);
        assertThat(a.cuerpo()).isEqualTo(b.cuerpo());
        assertThat(olvido(u.getEmail()).status()).isEqualTo(429);
        assertThat(olvido(nadie).status()).isEqualTo(429);
        esperarCorreo(u.getEmail());
        Thread.sleep(300);
        assertThat(CORREOS).noneMatch(c -> c.path("to").get(0).asText().equals(nadie));
    }

    @Test
    void contrasenasLargasORotasSeRechazan() {
        assertThat(restablecer("a@b.com", "123456", "Aa1@" + "x".repeat(61)).status()).isEqualTo(400);
        assertThat(restablecer("a@b.com", "123456", "Aa1@ conespacio").status()).isEqualTo(400);
        assertThat(login("a@b.com", "x".repeat(129), ipNueva()).mensaje()).contains("demasiado larga");
        Res enorme = login("a@b.com", "x".repeat(200_000), ipNueva());
        assertThat(enorme.status()).isEqualTo(400);
        assertThat(enorme.mensaje()).isEqualTo("La solicitud no tiene un formato válido");
    }

    // ---------- tokens y roles ----------

    @Test
    void tokensFalsosOAntiguosSeRechazan() {
        User u = crear("ADMIN", true);
        SecretKey ajena = Keys.hmacShaKeyFor("z".repeat(64).getBytes(StandardCharsets.UTF_8));
        String falso = Jwts.builder().issuer("redcell-soat").claim("userId", u.getId()).claim("rol", "ADMIN")
                .signWith(ajena).compact();
        SecretKey propia = Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8));
        String formatoViejo = Jwts.builder().claim("userId", u.getId()).claim("rol", "ADMIN").signWith(propia).compact();
        String sinHuella = Jwts.builder().issuer("redcell-soat").claim("userId", u.getId()).signWith(propia).compact();
        for (String t : List.of(falso, formatoViejo, sinHuella, "basura", "")) {
            assertThat(enviar("GET", "/api/auth/perfil", t, null).status()).as(t).isEqualTo(401);
        }
        assertThat(enviar("GET", "/api/polizas", null, null).status()).isEqualTo(401);
    }

    @Test
    void elRolSaleDeLaBaseNoDelToken() {
        User u = crear("ADMIN", true);
        String t = token(u);
        assertThat(enviar("GET", "/api/auth/usuarios", t, null).status()).isEqualTo(200);
        u.setRol("OPERADOR");
        usuarios.save(u);
        assertThat(enviar("GET", "/api/auth/usuarios", t, null).status()).isEqualTo(403);
        u.setRol(null);
        usuarios.save(u);
        assertThat(enviar("GET", "/api/auth/perfil", t, null).status()).isEqualTo(401);
        u.setRol("role_admin");
        usuarios.save(u);
        assertThat(enviar("GET", "/api/auth/usuarios", t, null).status()).isEqualTo(200);
        u.setEstado(false);
        usuarios.save(u);
        assertThat(enviar("GET", "/api/auth/perfil", t, null).status()).isEqualTo(401);
    }

    @Test
    void operadorNoTieneFuncionesDeAdministrador() {
        String t = token(crear("OPERADOR", true));
        Map<String, Object> registro = Map.of("email", "x@y.com", "username", "intruso1",
                "password", CLAVE, "rol", "ADMIN");
        assertThat(enviar("POST", "/api/auth/register", t, registro).status()).isEqualTo(403);
        assertThat(enviar("GET", "/api/auth/usuarios", t, null).status()).isEqualTo(403);
        assertThat(enviar("PATCH", "/api/auth/usuarios/1/estado?activo=false", t, null).status()).isEqualTo(403);
        assertThat(enviar("POST", "/api/configuracion-tarifas", t, Map.of("nombre", "x", "valor", 1)).status())
                .isEqualTo(403);
        assertThat(enviar("PUT", "/api/configuracion-tarifas/1", t, Map.of("valor", 1)).status()).isEqualTo(403);
        assertThat(enviar("DELETE", "/api/configuracion-tarifas/1", t, null).status()).isEqualTo(403);
        assertThat(enviar("POST", "/api/polizas/recordatorios/ejecutar?tipo=HOY", t, null).status()).isEqualTo(403);
        assertThat(enviar("GET", "/api/configuracion-tarifas", t, null).status()).isEqualTo(200);
    }

    @Test
    void registroValidaDuplicadosYPolitica() {
        User admin = crear("ADMIN", true);
        User a = crear("OPERADOR", true);
        User b = crear("OPERADOR", true);
        String t = token(admin);
        Res cruzado = enviar("POST", "/api/auth/register", t, Map.of("email", a.getEmail(),
                "username", b.getUsername(), "password", CLAVE, "rol", "OPERADOR"));
        assertThat(cruzado.mensaje()).isEqualTo("El email o nombre de usuario ya está en uso");
        Res ok = enviar("POST", "/api/auth/register", t, Map.of("email", "Nuevo.Registro@RedCell.test",
                "username", "nuevoreg", "password", "RedCell#2026@", "rol", "OPERADOR"));
        assertThat(ok.status()).as(ok.cuerpo()).isEqualTo(200);
        assertThat(login("nuevo.registro@redcell.test", "RedCell#2026@", ipNueva()).status()).isEqualTo(200);
    }

    @Test
    void adminNoSePuedeDesactivarASiMismo() {
        User admin = crear("ADMIN", true);
        assertThat(enviar("PATCH", "/api/auth/usuarios/" + admin.getId() + "/estado?activo=false", token(admin), null)
                .mensaje()).isEqualTo("No puedes desactivar tu propia cuenta");
    }

    @Test
    void cambiarCorreoExigeContrasenaActual() {
        User u = crear("OPERADOR", true);
        User ocupado = crear("OPERADOR", true);
        String t = token(u);
        // cambiar solo el usuario (con el mismo correo) no pide contraseña
        assertThat(enviar("PUT", "/api/auth/perfil", t,
                Map.of("username", u.getUsername() + "x", "email", u.getEmail())).status()).isEqualTo(200);
        String nuevo = "cambiado" + SERIE.incrementAndGet() + "@redcell.test";
        Res sin = enviar("PUT", "/api/auth/perfil", t, Map.of("username", "otronombre1", "email", nuevo));
        assertThat(sin.status()).isEqualTo(400);
        assertThat(sin.mensaje()).contains("contraseña actual");
        // el fallo no deja cambios a medias
        assertThat(usuarios.findById(u.getId()).orElseThrow().getUsername()).isEqualTo(u.getUsername() + "x");
        assertThat(enviar("PUT", "/api/auth/perfil", t,
                Map.of("email", nuevo, "currentPassword", "incorrecta")).mensaje())
                .isEqualTo("La contraseña actual no es correcta");
        assertThat(enviar("PUT", "/api/auth/perfil", t,
                Map.of("email", ocupado.getEmail(), "currentPassword", CLAVE)).mensaje())
                .contains("ya está registrado");
        usuarios.guardarCodigoRecuperacion(u.getId(), "h".repeat(64), LocalDateTime.now().plusMinutes(5));
        assertThat(enviar("PUT", "/api/auth/perfil", t, Map.of("email", nuevo, "currentPassword", CLAVE)).status())
                .isEqualTo(200);
        User guardado = usuarios.findById(u.getId()).orElseThrow();
        assertThat(guardado.getEmail()).isEqualTo(nuevo);
        assertThat(guardado.getResetToken()).isNull();
        assertThat(enviar("GET", "/api/auth/perfil", t, null).status()).isEqualTo(200);
    }

    @Test
    void reautenticacionTieneLimite() {
        String t = token(crear("OPERADOR", true));
        Res ultimo = null;
        for (int i = 0; i < 6; i++) {
            ultimo = enviar("PUT", "/api/auth/perfil", t,
                    Map.of("email", "zz@redcell.test", "currentPassword", "mala"));
        }
        assertThat(ultimo.status()).isEqualTo(429);
    }

    // ---------- pólizas, tarifas y correos ----------

    Poliza poliza() {
        Poliza p = new Poliza();
        p.setPlaca("ABC" + (10 + SERIE.incrementAndGet() % 80) + "D");
        p.setTipoVehiculo("MOTO");
        p.setCilindraje(125);
        p.setPropietario("JUAN PEREZ");
        p.setEmail("cliente" + SERIE.incrementAndGet() + "@correo.test");
        p.setTelefono("3001234567");
        p.setHasta(LocalDate.now().plusDays(40));
        return polizas.save(p);
    }

    @Test
    void edicionDePolizaValidaSinRomperElFormulario() {
        String t = token(crear("OPERADOR", true));
        Poliza p = poliza();
        // cuerpo como el que envía el frontend, con vacíos y teléfono enmascarado
        String completo = """
                {"placa":"%s","tipoVehiculo":"","marcaLinea":"","cilindraje":0,"aseguradora":"","edadVehiculo":0,
                 "capacidadToneladas":0,"desde":"","hasta":"","propietario":"","tipoDocumento":"","documento":0,
                 "usoPlataforma":15000,"telefono":"*****1234","email":""}""".formatted(p.getPlaca());
        Res r = enviar("PUT", "/api/polizas/" + p.getId(), t, completo);
        assertThat(r.status()).as(r.cuerpo()).isEqualTo(200);
        // cuerpo parcial de "aplicar tarifa"
        assertThat(enviar("PUT", "/api/polizas/" + p.getId(), t, Map.of("usoPlataforma", 20000)).status())
                .isEqualTo(200);
        assertThat(polizas.findById(p.getId()).orElseThrow().getUsoPlataforma()).isEqualByComparingTo("20000");

        assertThat(enviar("PUT", "/api/polizas/" + p.getId(), t, Map.of("placa", "<img src=x>")).status())
                .isEqualTo(400);
        assertThat(enviar("PUT", "/api/polizas/" + p.getId(), t, Map.of("email", "no-es-correo")).status())
                .isEqualTo(400);
        assertThat(enviar("PUT", "/api/polizas/" + p.getId(), t, Map.of("cilindraje", -1)).status()).isEqualTo(400);

        // un correo antiguo mal formado no bloquea otras ediciones
        Poliza vieja = polizas.findById(p.getId()).orElseThrow();
        vieja.setEmail("dato antiguo");
        polizas.save(vieja);
        assertThat(enviar("PUT", "/api/polizas/" + p.getId(), t,
                Map.of("email", "dato antiguo", "usoPlataforma", 1000)).status()).isEqualTo(200);
    }

    @Test
    void notificarSoloAlDestinoRegistradoYConHtmlEscapado() throws Exception {
        String operador = token(crear("OPERADOR", true));
        Poliza p = poliza();
        p.setPropietario("<a href=\"https://malo.test\">Pague aqui</a>");
        polizas.save(p);
        String ruta = "/api/polizas/" + p.getId() + "/notificar";
        assertThat(enviar("POST", ruta, operador, Map.of("email", "atacante@malo.test")).status()).isEqualTo(403);
        assertThat(enviar("POST", ruta, operador, Map.of("telefono", "3119999999", "whatsapp", true)).status())
                .isEqualTo(403);
        Res ok = enviar("POST", ruta, operador,
                Map.of("email", p.getEmail().toUpperCase(), "gmail", true, "whatsapp", false));
        assertThat(ok.status()).as(ok.cuerpo()).isEqualTo(202);
        String html = esperarCorreo(p.getEmail().toUpperCase()).get("html").asText();
        assertThat(html).contains("&lt;a href=").doesNotContain("<a href=\"https://malo.test\"");

        String admin = token(crear("ADMIN", true));
        assertThat(enviar("POST", ruta, admin, Map.of("email", "gerencia@redcell.test")).status()).isEqualTo(202);
        assertThat(enviar("POST", ruta, admin, null).status()).isEqualTo(202);
    }

    @Test
    void ejecucionManualDeRecordatorios() {
        String admin = token(crear("ADMIN", true));
        assertThat(enviar("POST", "/api/polizas/recordatorios/ejecutar?tipo=inventado", admin, null).status())
                .isEqualTo(400);
        assertThat(enviar("POST", "/api/polizas/recordatorios/ejecutar?tipo=mes_1&fecha=2020-01-01", admin, null)
                .status()).isEqualTo(200);
    }

    @Test
    void tarifasEditarNoActivaYNoSePuedeSobrescribirPorId() {
        String t = token(crear("ADMIN", true));
        long a = enviar("POST", "/api/configuracion-tarifas", t,
                Map.of("nombre", "A", "valor", 10000, "activo", true)).json().get("id").asLong();
        Res rb = enviar("POST", "/api/configuracion-tarifas", t, Map.of("nombre", "B", "valor", 20000, "id", a));
        long b = rb.json().get("id").asLong();
        assertThat(b).isNotEqualTo(a);
        assertThat(rb.json().get("activo").asBoolean()).isFalse();
        assertThat(enviar("PUT", "/api/configuracion-tarifas/" + b, t, Map.of("nombre", "B2", "valor", 21000))
                .status()).isEqualTo(200);
        assertThat(tarifas.findById(a).orElseThrow().getActivo()).isTrue();
        assertThat(tarifas.findById(b).orElseThrow().getActivo()).isFalse();
        assertThat(enviar("PUT", "/api/configuracion-tarifas/" + b, t, Map.of("activo", true)).status())
                .isEqualTo(200);
        assertThat(tarifas.findById(a).orElseThrow().getActivo()).isFalse();
        assertThat(tarifas.findById(b).orElseThrow().getNombre()).isEqualTo("B2");
        assertThat(enviar("POST", "/api/configuracion-tarifas", t, Map.of("nombre", "C", "valor", -5)).status())
                .isEqualTo(400);
        assertThat(enviar("POST", "/api/configuracion-tarifas", t, Map.of("valor", 5)).status()).isEqualTo(400);
    }

    // ---------- PDF ----------

    static byte[] pdf(int paginas, int lineas, String linea) throws IOException {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int p = 0; p < paginas; p++) {
                PDPage pagina = new PDPage();
                d.addPage(pagina);
                try (PDPageContentStream c = new PDPageContentStream(d, pagina)) {
                    c.beginText();
                    c.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 4);
                    c.setLeading(4.5f);
                    c.newLineAtOffset(20, 760);
                    for (int i = 0; i < lineas; i++) {
                        c.showText(linea);
                        c.newLine();
                    }
                    c.endText();
                }
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    Res subir(String token, String nombre, byte[] contenido) throws Exception {
        String sep = "----prueba" + SERIE.incrementAndGet();
        ByteArrayOutputStream cuerpo = new ByteArrayOutputStream();
        cuerpo.write(("--" + sep + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + nombre
                + "\"\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        cuerpo.write(contenido);
        cuerpo.write(("\r\n--" + sep + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + puerto + "/api/polizas/upload"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + sep)
                .POST(HttpRequest.BodyPublishers.ofByteArray(cuerpo.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), r.body(), r);
    }

    @Test
    void subidaDePdf() throws Exception {
        String t = token(crear("OPERADOR", true));
        Res ok = subir(t, "poliza_" + "nombre-muy-largo-".repeat(25) + ".pdf",
                pdf(1, 1, "LA PREVISORA S.A. PLACA XYZ98A MOTO CILINDRAJE 125 MODELO 2022"));
        assertThat(ok.status()).as(ok.cuerpo()).isEqualTo(200);
        assertThat(ok.mensaje()).contains("XYZ98A");
        assertThat(subir(t, "falso.pdf", "<html>no soy pdf</html>".getBytes()).mensaje())
                .isEqualTo("Solo se permiten archivos en formato PDF");
        Res roto = subir(t, "roto.pdf", "%PDF-1.7\nbasura sin estructura".getBytes());
        assertThat(roto.status()).isEqualTo(400);
        assertThat(roto.mensaje()).startsWith("No se pudo leer el PDF");
        Res gigante = subir(t, "gigante.pdf", pdf(5, 160, "PREVISORA " + "ABCDEFGHI ".repeat(10)));
        assertThat(gigante.status()).as(gigante.cuerpo()).isEqualTo(400);
        assertThat(gigante.mensaje()).contains("demasiado texto");
        assertThat(subir(t, "otro.pdf", pdf(1, 1, "documento cualquiera")).mensaje())
                .isEqualTo("Aseguradora no reconocida.");
        // El servidor corta la subida en cuanto ve que supera el límite; el cliente puede ver 400 o la conexión cerrada.
        try {
            assertThat(subir(t, "enorme.pdf", new byte[11 * 1024 * 1024 + 100]).status()).isEqualTo(400);
        } catch (IOException cortada) {
            assertThat(cortada).isNotNull();
        }
    }

    // ---------- plataforma ----------

    @Test
    void erroresNoFiltranDetallesNiSeDisfrazan() {
        String t = token(crear("ADMIN", true));
        Res json = enviar("POST", "/api/auth/login", null, "{\"email\": [", "CF-Connecting-IP", ipNueva());
        assertThat(json.status()).isEqualTo(400);
        assertThat(json.cuerpo()).doesNotContain("Exception").doesNotContain("com.");
        assertThat(enviar("GET", "/api/polizas/abc", t, null).status()).isEqualTo(400);
        assertThat(enviar("GET", "/api/no-existe", t, null).status()).isEqualTo(404);
        assertThat(enviar("DELETE", "/api/health", null, null).status()).isEqualTo(405);
        assertThat(enviar("GET", "/api/polizas/999999", t, null).mensaje()).startsWith("Póliza no encontrada");
        assertThat(enviar("GET", "/api/polizas?q=" + "a".repeat(500) + "&vigencia=VIGENTE", t, null).status())
                .isEqualTo(200);
        assertThat(enviar("GET", "/api/polizas/alertas-recordatorios", t, null).status()).isEqualTo(200);
    }

    @Test
    void corsYCabecerasDeSeguridad() {
        for (String origen : List.of("https://redcell-web.pulsegym2026.workers.dev", "http://localhost:5173")) {
            Res r = enviar("OPTIONS", "/api/auth/login", null, null,
                    "Origin", origen, "Access-Control-Request-Method", "POST");
            if (r.status() == 200) {
                assertThat(r.raw().headers().firstValue("Access-Control-Allow-Origin")).hasValue(origen);
                assertThat(r.raw().headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
            } else {
                // el .env de la copia de pruebas reemplaza la lista por defecto
                assertThat(System.getProperty("redcell.dotenv")).isNotNull();
            }
        }
        for (String origen : List.of("https://malo.workers.dev", "https://x.vercel.app", "https://x.onrender.com")) {
            assertThat(enviar("OPTIONS", "/api/auth/login", null, null,
                    "Origin", origen, "Access-Control-Request-Method", "POST").status()).isEqualTo(403);
        }
        Res salud = enviar("GET", "/api/health", null, null);
        assertThat(salud.status()).isEqualTo(200);
        assertThat(salud.raw().headers().firstValue("Strict-Transport-Security")).isPresent();
        assertThat(salud.raw().headers().firstValue("Content-Security-Policy")).isPresent();
        assertThat(salud.raw().headers().firstValue("X-Frame-Options")).hasValue("DENY");
    }


    // ---------- hallazgos de la revisión adversarial ----------

    @Test
    void busquedaPorTextoConvierteElDocumentoEnTexto() {
        String t = token(crear("OPERADOR", true));
        Poliza p = poliza();
        p.setDocumento(1234567890L);
        polizas.save(p);
        CapturaSql.SENTENCIAS.clear();
        Res r = enviar("GET", "/api/polizas?q=34567&soloActivas=true", t, null);
        assertThat(r.status()).as(r.cuerpo()).isEqualTo(200);
        assertThat(r.cuerpo()).contains("\"documento\":1234567890");
        List<String> busqueda = CapturaSql.SENTENCIAS.stream()
                .filter(q -> q.contains("documento") && q.contains("like")).toList();
        assertThat(busqueda).isNotEmpty();
        // PostgreSQL no tiene lower(bigint): el documento debe llegar convertido a texto
        assertThat(busqueda).allSatisfy(q -> {
            assertThat(q).containsPattern("cast\\(\\w+\\.documento as");
            assertThat(q).doesNotContainPattern("lower\\(\\w+\\.documento\\)");
        });
    }

    @Test
    void quienAdivinaCodigosNoAgotaElCupoDeLaVictima() throws Exception {
        User u = crear("OPERADOR", true);
        String atacante = ipNueva();
        for (int i = 0; i < 20; i++) {
            enviar("POST", "/api/auth/reset-password", null,
                    Map.of("email", u.getEmail(), "token", "000000", "newPassword", "Nueva#456@abc"),
                    "CF-Connecting-IP", atacante);
        }
        assertThat(enviar("POST", "/api/auth/reset-password", null,
                Map.of("email", u.getEmail(), "token", "000000", "newPassword", "Nueva#456@abc"),
                "CF-Connecting-IP", atacante).status()).isEqualTo(429);
        // la dueña de la cuenta, desde otra IP, sigue pudiendo recuperarla
        assertThat(olvido(u.getEmail()).status()).isEqualTo(200);
        String codigo = codigoRecibido(u.getEmail());
        assertThat(restablecer(u.getEmail(), codigo, "Nueva#456@abc").status()).isEqualTo(200);
    }

    @Test
    void elCodigoNoSobreviveAUnCambioDeCorreo() throws Exception {
        User u = crear("OPERADOR", true);
        olvido(u.getEmail());
        String codigo = codigoRecibido(u.getEmail());
        String nuevo = "otro" + SERIE.incrementAndGet() + "@redcell.test";
        User guardado = usuarios.findById(u.getId()).orElseThrow();
        guardado.setEmail(nuevo);   // el código sigue guardado: simula la carrera con la edición del perfil
        usuarios.save(guardado);
        assertThat(restablecer(nuevo, codigo, "Nueva#456@abc").status()).isEqualTo(400);
        assertThat(restablecer(u.getEmail(), codigo, "Nueva#456@abc").status()).isEqualTo(400);
    }

    @Test
    void elBloqueoNuncaPasaDeDosMinutos() {
        User u = crear("OPERADOR", true);
        String ip = ipNueva();
        usuarios.actualizarIntentos(u.getId(), 12, LocalDateTime.now().minusSeconds(5));
        Matcher m = Pattern.compile("(\\d+) segundos").matcher(login(u.getEmail(), CLAVE, ip).mensaje());
        assertThat(m.find()).isTrue();
        assertThat(Integer.parseInt(m.group(1))).isLessThanOrEqualTo(120);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ellimitadorTieneTopeDeMemoria() throws Exception {
        var limitador = contexto.getBean(com.redcell.soat.security.LimitadorSolicitudes.class);
        for (int i = 0; i < 52_000; i++) {
            limitador.exigir("prueba-memoria:" + i, 5, java.time.Duration.ofDays(1));
        }
        var campo = limitador.getClass().getDeclaredField("ventanas");
        campo.setAccessible(true);
        assertThat(((Map<String, ?>) campo.get(limitador)).size()).isLessThanOrEqualTo(50_000);
    }

    @Test
    void laVigenciaConfigurableDelTokenSeValida() {
        assertThatThrownBy(() -> new JwtService(SECRETO, 0)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtService(SECRETO, 99_999)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sinUsuarioPorDefectoNiSecretosDebiles() {
        assertThat(contexto.getBeanNamesForType(UserDetailsService.class)).isEmpty();
        assertThatThrownBy(() -> new JwtService("corto", 10)).isInstanceOf(IllegalStateException.class);
    }
}
