package com.redcell.soat.security;

import java.util.Locale;

public final class Correos {

    private Correos() {
    }

    public static String normalizar(String correo) {
        return correo == null ? "" : correo.trim().toLowerCase(Locale.ROOT);
    }

    /** Para logs: "juan.perez@dominio.com" -> "j***@dominio.com". */
    public static String enmascarar(String correo) {
        if (correo == null || correo.isBlank()) {
            return "(vacío)";
        }
        String limpio = correo.trim();
        int arroba = limpio.indexOf('@');
        return arroba < 1 ? "***" : limpio.charAt(0) + "***" + limpio.substring(arroba);
    }
}
