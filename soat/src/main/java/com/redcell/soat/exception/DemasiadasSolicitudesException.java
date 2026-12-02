package com.redcell.soat.exception;

import lombok.Getter;

/** Se superó un límite de frecuencia (HTTP 429). */
@Getter
public class DemasiadasSolicitudesException extends NegocioException {

    private final long segundosEspera;

    public DemasiadasSolicitudesException(long segundosEspera) {
        super("Demasiados intentos. Intenta de nuevo en " + describir(segundosEspera) + ".");
        this.segundosEspera = segundosEspera;
    }

    private static String describir(long segundos) {
        if (segundos < 120) {
            return segundos + " segundos";
        }
        long minutos = (segundos + 59) / 60;
        if (minutos < 120) {
            return minutos + " minutos";
        }
        return ((minutos + 59) / 60) + " horas";
    }
}
