package com.redcell.soat.exception;

/**
 * Error de negocio cuyo mensaje está pensado para mostrarse al usuario.
 * Es la única excepción (junto con sus subclases) cuyo texto sale en la respuesta HTTP.
 */
public class NegocioException extends RuntimeException {

    public NegocioException(String mensaje) {
        super(mensaje);
    }
}
