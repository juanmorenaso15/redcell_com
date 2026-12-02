package com.redcell.soat.security;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

/**
 * Serializa las operaciones sobre una misma cuenta (login, uso del código OTP) para que
 * peticiones simultáneas no se salten los contadores de intentos. Válido para una sola instancia.
 */
@Component
public class CandadosPorClave {

    private final ReentrantLock[] candados = new ReentrantLock[64];

    public CandadosPorClave() {
        for (int i = 0; i < candados.length; i++) {
            candados[i] = new ReentrantLock();
        }
    }

    public <T> T ejecutar(String clave, Supplier<T> accion) {
        ReentrantLock candado = candados[Math.floorMod(clave.hashCode(), candados.length)];
        candado.lock();
        try {
            return accion.get();
        } finally {
            candado.unlock();
        }
    }
}
