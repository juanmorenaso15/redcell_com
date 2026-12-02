package com.redcell.soat.services;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Date;
import java.util.HexFormat;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.redcell.soat.entity.User;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

@Service
public class JwtService {

    private static final String EMISOR = "redcell-soat";
    /** Huella de la contraseña vigente: al cambiarla, los tokens anteriores dejan de servir. */
    private static final String CLAIM_CREDENCIAL = "pv";
    private static final int MINIMO_BYTES_SECRETO = 32;

    private final byte[] secreto;
    private final SecretKey claveFirma;
    private final Duration vigencia;

    public JwtService(
            @Value("${jwt.secret}") String secretoTexto,
            @Value("${jwt.expiration-minutes:600}") long minutosVigencia) {
        this.secreto = secretoTexto.getBytes(StandardCharsets.UTF_8);
        if (secreto.length < MINIMO_BYTES_SECRETO) {
            throw new IllegalStateException(
                    "JWT_SECRET es demasiado corto: usa al menos " + MINIMO_BYTES_SECRETO + " caracteres aleatorios");
        }
        this.claveFirma = Keys.hmacShaKeyFor(secreto);
        if (minutosVigencia < 5 || minutosVigencia > 7 * 24 * 60) {
            throw new IllegalStateException("jwt.expiration-minutes debe estar entre 5 y 10080 (7 días)");
        }
        this.vigencia = Duration.ofMinutes(minutosVigencia);
    }

    public String generateToken(User user) {
        long ahora = System.currentTimeMillis();
        return Jwts.builder()
                .issuer(EMISOR)
                .claim("userId", user.getId())
                .claim("username", user.getUsername())
                .claim("rol", user.getRol())
                .claim(CLAIM_CREDENCIAL, huellaCredencial(user))
                .issuedAt(new Date(ahora))
                .expiration(new Date(ahora + vigencia.toMillis()))
                .signWith(claveFirma)
                .compact();
    }

    /** Claims de un token con firma, emisor y vigencia correctos; vacío en cualquier otro caso. */
    public Optional<Claims> leerClaims(String token) {
        try {
            return Optional.of(Jwts.parser()
                    .verifyWith(claveFirma)
                    .requireIssuer(EMISOR)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Verdadero si la contraseña del usuario no ha cambiado desde que se emitió el token. */
    public boolean correspondeACredencialVigente(Claims claims, User user) {
        Object huella = claims.get(CLAIM_CREDENCIAL);
        return huella instanceof String texto && coinciden(texto, huellaCredencial(user));
    }

    /** HMAC-SHA256 con el secreto del servidor. El contexto separa los distintos usos. */
    public String huella(String contexto, String valor) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secreto, "HmacSHA256"));
            mac.update(contexto.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return HexFormat.of().formatHex(mac.doFinal(valor.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo calcular HMAC-SHA256", e);
        }
    }

    public static boolean coinciden(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private String huellaCredencial(User user) {
        return huella("credencial:" + user.getId(), user.getPassword()).substring(0, 32);
    }
}
