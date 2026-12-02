package com.redcell.soat.security;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.redcell.soat.exception.DemasiadasSolicitudesException;

/**
 * Límite de frecuencia en memoria (ventana fija) por clave.
 * Sirve para una sola instancia de la API: los contadores se reinician al reiniciar
 * y no se comparten entre instancias.
 */
@Component
public class LimitadorSolicitudes {

    private record Ventana(long finMillis, int usos) {
    }

    /** Tope de claves en memoria; al llegar a él se descartan las que antes vencen. */
    private static final int MAX_CLAVES = 50_000;

    private final Map<String, Ventana> ventanas = new ConcurrentHashMap<>();

    /** Registra un uso de la clave; lanza una excepción si ya se agotó el cupo de la ventana. */
    public void exigir(String clave, int maximo, Duration duracion) {
        long ahora = System.currentTimeMillis();
        AtomicLong esperaMillis = new AtomicLong();

        if (ventanas.size() >= MAX_CLAVES) {
            hacerSitio(ahora);
        }

        ventanas.compute(clave, (k, actual) -> {
            if (actual == null || actual.finMillis() <= ahora) {
                return new Ventana(ahora + duracion.toMillis(), 1);
            }
            if (actual.usos() >= maximo) {
                esperaMillis.set(actual.finMillis() - ahora);
                return actual;
            }
            return new Ventana(actual.finMillis(), actual.usos() + 1);
        });

        if (esperaMillis.get() > 0) {
            throw new DemasiadasSolicitudesException((esperaMillis.get() + 999) / 1000);
        }
    }

    private void hacerSitio(long ahora) {
        ventanas.values().removeIf(v -> v.finMillis() <= ahora);
        if (ventanas.size() >= MAX_CLAVES) {
            ventanas.entrySet().stream()
                    .sorted(java.util.Comparator.comparingLong(e -> e.getValue().finMillis()))
                    .limit(MAX_CLAVES / 10)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(ventanas::remove);
        }
    }

    int tamano() {
        return ventanas.size();
    }

    @Scheduled(fixedDelay = 600_000)
    void depurarVencidas() {
        long ahora = System.currentTimeMillis();
        ventanas.values().removeIf(v -> v.finMillis() <= ahora);
    }
}
