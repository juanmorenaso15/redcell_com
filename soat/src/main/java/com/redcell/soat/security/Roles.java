package com.redcell.soat.security;

import java.util.Locale;
import java.util.Optional;

public final class Roles {

    public static final String ADMIN = "ADMIN";
    public static final String OPERADOR = "OPERADOR";

    private Roles() {
    }

    /** Devuelve ADMIN u OPERADOR; vacío si el valor guardado no es un rol conocido. */
    public static Optional<String> normalizar(String rol) {
        if (rol == null) {
            return Optional.empty();
        }
        String limpio = rol.trim().toUpperCase(Locale.ROOT);
        if (limpio.startsWith("ROLE_")) {
            limpio = limpio.substring("ROLE_".length());
        }
        return ADMIN.equals(limpio) || OPERADOR.equals(limpio) ? Optional.of(limpio) : Optional.empty();
    }
}
