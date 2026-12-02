package com.redcell.soat.dto;

/** Regla de contraseñas, la misma que muestra el frontend. */
final class PasswordPolicy {

    /** 8 a 64 caracteres ASCII visibles (sin espacios) con mayúscula, minúscula, número y símbolo. */
    static final String REGEX = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%*?&])[\\x21-\\x7E]{8,64}$";

    static final String MENSAJE = "La contraseña debe contener al menos una mayúscula, una minúscula, un número "
            + "y un carácter especial (@$!%*?&), sin espacios ni tildes";

    private PasswordPolicy() {
    }
}
