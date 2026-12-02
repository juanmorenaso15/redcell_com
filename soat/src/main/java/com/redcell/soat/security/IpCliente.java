package com.redcell.soat.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Obtiene la IP del cliente para limitar la frecuencia de peticiones.
 * <p>
 * En Render todo el tráfico público pasa por Cloudflare, que fija la cabecera
 * {@code CF-Connecting-IP}. No se usa {@code X-Forwarded-For} porque el cliente puede
 * falsificar su primer valor. Si la API se publica sin ese proxy delante, hay que dejar
 * {@code CLIENT_IP_HEADER} vacío para usar la IP de la conexión.
 */
@Component
public class IpCliente {

    private static final Pattern IP_LITERAL = Pattern.compile("[0-9a-fA-F:.]{3,45}");

    private final String cabecera;

    public IpCliente(@Value("${app.security.client-ip-header:}") String cabecera) {
        this.cabecera = cabecera.trim();
    }

    public String resolver(HttpServletRequest request) {
        String ip = null;
        if (!cabecera.isEmpty()) {
            String valor = request.getHeader(cabecera);
            if (valor != null && IP_LITERAL.matcher(valor.trim()).matches()) {
                ip = valor.trim();
            }
        }
        return agrupar(ip != null ? ip : request.getRemoteAddr());
    }

    /** Un cliente IPv6 suele controlar todo un /64, así que se cuenta por ese prefijo. */
    private String agrupar(String ip) {
        if (ip == null || ip.indexOf(':') < 0) {
            return String.valueOf(ip);
        }
        try {
            // Un texto con ':' se interpreta como dirección literal: no hay consulta DNS.
            byte[] bytes = InetAddress.getByName(ip).getAddress();
            return bytes.length == 16 ? HexFormat.of().formatHex(Arrays.copyOf(bytes, 8)) + "/64" : ip;
        } catch (UnknownHostException e) {
            return ip;
        }
    }
}
