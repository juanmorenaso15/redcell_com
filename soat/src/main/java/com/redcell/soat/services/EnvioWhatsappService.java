package com.redcell.soat.services;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import com.redcell.soat.entity.HistorialRecordatorioSoat;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.repository.HistorialRecordatorioSoatRepository;
import com.redcell.soat.repository.PolizaRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * Envío de WhatsApp por el servicio propio. Todos los envíos pasan por una cola de un solo hilo
 * con una pausa aleatoria entre mensajes: enviar muchos seguidos, a ritmo de máquina, es lo que
 * hace que WhatsApp bloquee un número.
 */
@Slf4j
@Service
public class EnvioWhatsappService {

    private final PolizaRepository polizaRepository;
    private final HistorialRecordatorioSoatRepository historialRepository;
    private final WhatsAppNotificationService whatsapp;
    private final NotificacionSoatService notificaciones;
    private final Executor executor;

    @Value("${whatsapp.pausa-minima-segundos:25}")
    private int pausaMinima;

    @Value("${whatsapp.pausa-maxima-segundos:60}")
    private int pausaMaxima;

    /** Envíos programados que ya están en cola, para no encolar dos veces el mismo en un reintento. */
    private final Set<String> enCola = ConcurrentHashMap.newKeySet();

    public EnvioWhatsappService(
            PolizaRepository polizaRepository,
            HistorialRecordatorioSoatRepository historialRepository,
            WhatsAppNotificationService whatsapp,
            NotificacionSoatService notificaciones,
            @Qualifier("whatsappExecutor") Executor executor) {
        this.polizaRepository = polizaRepository;
        this.historialRepository = historialRepository;
        this.whatsapp = whatsapp;
        this.notificaciones = notificaciones;
        this.executor = executor;
    }

    /**
     * Encola el mensaje de la póliza. Con {@code tipo} y {@code fechaVencimiento} (recordatorio
     * programado) deja constancia en el historial al enviarlo. Devuelve false si ese envío ya
     * estaba en cola o la cola está llena.
     */
    public boolean encolar(Long polizaId, String telefonoOverride, String etiquetaPlazo, String tipo,
            LocalDate fechaVencimiento, boolean conPausa) {
        boolean programado = tipo != null && fechaVencimiento != null;
        String clave = polizaId + "|" + tipo + "|" + fechaVencimiento;
        if (programado && !enCola.add(clave)) {
            return false;
        }
        try {
            executor.execute(() -> procesar(polizaId, telefonoOverride, etiquetaPlazo, tipo, fechaVencimiento,
                    conPausa, programado ? clave : null));
            return true;
        } catch (RejectedExecutionException e) {
            log.error("Cola de WhatsApp llena: el mensaje de la póliza {} se reintentará más tarde", polizaId);
            if (programado) {
                enCola.remove(clave);
            }
            return false;
        }
    }

    private void procesar(Long polizaId, String telefonoOverride, String etiquetaPlazo, String tipo,
            LocalDate fechaVencimiento, boolean conPausa, String claveEnCola) {
        try {
            Poliza poliza = polizaRepository.findById(polizaId).orElse(null);
            if (poliza == null) {
                log.warn("No se encontró la póliza {} para enviar el WhatsApp", polizaId);
                return;
            }
            if (conPausa) {
                dormir(WhatsAppNotificationService.pausaEntre(pausaMinima, pausaMaxima));
            }
            String telefono = (telefonoOverride != null && !telefonoOverride.isBlank())
                    ? telefonoOverride
                    : poliza.getTelefono();
            boolean enviado = whatsapp.enviarMensaje(telefono, notificaciones.construirMensajePoliza(poliza, etiquetaPlazo));
            if (enviado && tipo != null && fechaVencimiento != null) {
                asegurarFilaDeHistorial(poliza, tipo, fechaVencimiento);
                historialRepository.marcarWhatsappEnviado(poliza.getId(), tipo, fechaVencimiento, LocalDateTime.now());
            }
        } catch (Exception e) {
            log.error("Error enviando WhatsApp de la póliza {}: {}", polizaId, e.getMessage(), e);
        } finally {
            if (claveEnCola != null) {
                enCola.remove(claveEnCola);
            }
        }
    }

    private void asegurarFilaDeHistorial(Poliza poliza, String tipo, LocalDate fechaVencimiento) {
        if (historialRepository.findByPolizaIdAndTipoRecordatorioAndFechaVencimiento(poliza.getId(), tipo, fechaVencimiento)
                .isPresent()) {
            return;
        }
        HistorialRecordatorioSoat nuevo = new HistorialRecordatorioSoat();
        nuevo.setPolizaId(poliza.getId());
        nuevo.setPlaca(poliza.getPlaca());
        nuevo.setTipoRecordatorio(tipo);
        nuevo.setFechaVencimiento(fechaVencimiento);
        nuevo.setEnviadoWhatsapp(false);
        nuevo.setEnviadoEmail(false);
        try {
            historialRepository.save(nuevo);
        } catch (DataIntegrityViolationException yaExiste) {
            // otro hilo la creó a la vez: sirve la existente
        }
    }

    private void dormir(Duration espera) {
        try {
            Thread.sleep(espera.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
