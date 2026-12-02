package com.redcell.soat.services;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.redcell.soat.entity.HistorialRecordatorioSoat;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.repository.HistorialRecordatorioSoatRepository;
import com.redcell.soat.repository.PolizaRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Recordatorios de vencimiento por correo y, si hay un número de WhatsApp vinculado, por WhatsApp.
 * Corre cada día a las 8:00 y reintenta cada hora hasta las 17:00 lo que haya quedado pendiente;
 * el historial evita repetir un envío que ya salió.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RecordatorioSoatScheduler {

    private static final ZoneId ZONA_COLOMBIA = ZoneId.of("America/Bogota");

    private final PolizaRepository polizaRepository;
    private final HistorialRecordatorioSoatRepository historialRepository;
    private final NotificacionSoatService notificacionSoatService;
    private final EnvioWhatsappService envioWhatsappService;
    private final WhatsAppNotificationService whatsAppNotificationService;

    @Value("${whatsapp.automatico:true}")
    private boolean whatsappAutomatico;

    @Scheduled(cron = "${soat.recordatorios.cron:0 0 8 * * *}", zone = "America/Bogota")
    public void ejecutarRecordatoriosProgramados() {
        ejecutarRecordatorios(LocalDate.now(ZONA_COLOMBIA), null, false);
    }

    @Scheduled(cron = "${soat.recordatorios.reintento.cron:0 0 9-17 * * *}", zone = "America/Bogota")
    public void reintentarPendientes() {
        ejecutarRecordatorios(LocalDate.now(ZONA_COLOMBIA), null, false);
    }

    public Map<String, Object> ejecutarRecordatorios(
            LocalDate fechaReferencia,
            String tipoForzado,
            boolean ignorarHistorial) {

        LocalDate fechaBase = (fechaReferencia != null) ? fechaReferencia : LocalDate.now(ZONA_COLOMBIA);
        String tipoNormalizado = (tipoForzado != null && !tipoForzado.isBlank())
                ? tipoForzado.trim().toUpperCase()
                : null;

        // Un tipo inventado se saltaría el historial y reenviaría correos a todos los clientes.
        if (tipoNormalizado != null && etiquetaParaMensaje(tipoNormalizado).isEmpty()) {
            throw new NegocioException("Tipo de recordatorio inválido (usa MES_1, DIAS_5, DIA_1 u HOY)");
        }

        boolean whatsappDisponible = whatsappAutomatico && whatsAppNotificationService.estaConectado();
        log.info("Evaluando recordatorios SOAT -> fechaBase={}, tipoForzado={}, ignorarHistorial={}, whatsapp={}",
                fechaBase, tipoNormalizado, ignorarHistorial, whatsappDisponible ? "activo" : "no disponible");

        List<Poliza> polizasActivas = polizaRepository.findByActivoTrue();
        List<Map<String, Object>> detalles = new ArrayList<>();

        int encolados = 0;
        int omitidos = 0;

        for (Poliza poliza : polizasActivas) {
            if (poliza.getHasta() == null) {
                continue;
            }

            String tipoRecordatorio = (tipoNormalizado != null)
                    ? tipoNormalizado
                    : resolverEtapaRecordatorio(fechaBase, poliza.getHasta());

            if (tipoRecordatorio == null) {
                continue;
            }

            HistorialRecordatorioSoat historial = historialRepository
                    .findByPolizaIdAndTipoRecordatorioAndFechaVencimiento(
                            poliza.getId(),
                            tipoRecordatorio,
                            poliza.getHasta()
                    )
                    .orElseGet(() -> {
                        HistorialRecordatorioSoat nuevo = new HistorialRecordatorioSoat();
                        nuevo.setPolizaId(poliza.getId());
                        nuevo.setPlaca(poliza.getPlaca());
                        nuevo.setTipoRecordatorio(tipoRecordatorio);
                        nuevo.setFechaVencimiento(poliza.getHasta());
                        nuevo.setEnviadoWhatsapp(false);
                        nuevo.setEnviadoEmail(false);
                        return historialRepository.save(nuevo);
                    });

            boolean correoPendiente = (ignorarHistorial || !Boolean.TRUE.equals(historial.getEnviadoEmail()))
                    && poliza.getEmail() != null && !poliza.getEmail().isBlank();
            boolean whatsappPendiente = whatsappDisponible
                    && (ignorarHistorial || !Boolean.TRUE.equals(historial.getEnviadoWhatsapp()))
                    && whatsAppNotificationService.normalizarTelefono(poliza.getTelefono()) != null;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("polizaId", poliza.getId());
            item.put("placa", poliza.getPlaca());
            item.put("tipoRecordatorio", tipoRecordatorio);

            if (!correoPendiente && !whatsappPendiente) {
                omitidos++;
                item.put("enviadoEmail", Boolean.TRUE.equals(historial.getEnviadoEmail()));
                item.put("enviadoWhatsapp", Boolean.TRUE.equals(historial.getEnviadoWhatsapp()));
                item.put("estado", "OMITIDO_NADA_PENDIENTE");
                detalles.add(item);
                continue;
            }

            String etiquetaLegible = etiquetaParaMensaje(tipoRecordatorio);
            boolean correoEncolado = false;
            boolean whatsappEncolado = false;
            if (correoPendiente) {
                notificacionSoatService.encolarCorreo(
                        poliza.getId(), null, etiquetaLegible, tipoRecordatorio, poliza.getHasta());
                correoEncolado = true;
            }
            if (whatsappPendiente) {
                whatsappEncolado = envioWhatsappService.encolar(
                        poliza.getId(), null, etiquetaLegible, tipoRecordatorio, poliza.getHasta(), true);
            }

            if (correoEncolado || whatsappEncolado) {
                encolados++;
                item.put("estado", "ENCOLADO"
                        + (correoEncolado ? "_EMAIL" : "")
                        + (whatsappEncolado ? "_WHATSAPP" : ""));
            } else {
                omitidos++;
                item.put("estado", "YA_EN_COLA");
            }
            detalles.add(item);
        }

        Map<String, Object> resumen = new LinkedHashMap<>();
        resumen.put("fechaEvaluada", fechaBase);
        resumen.put("tipoForzado", tipoNormalizado);
        resumen.put("ignorarHistorial", ignorarHistorial);
        resumen.put("whatsappActivo", whatsappDisponible);
        resumen.put("totalEvaluadas", detalles.size());
        resumen.put("encolados", encolados);
        resumen.put("omitidos", omitidos);
        resumen.put("detalles", detalles);
        return resumen;
    }

    public String resolverEtapaRecordatorio(LocalDate hoy, LocalDate vence) {
        if (hoy.equals(vence.minusMonths(1))) {
            return "MES_1";
        }
        if (hoy.equals(vence.minusDays(5))) {
            return "DIAS_5";
        }
        if (hoy.equals(vence.minusDays(1))) {
            return "DIA_1";
        }
        if (hoy.equals(vence)) {
            return "HOY";
        }
        return null;
    }

    public LocalDate fechaProgramadaEtapa(String tipoRecordatorio, LocalDate vence) {
        if (tipoRecordatorio == null || vence == null) {
            return null;
        }
        return switch (tipoRecordatorio.toUpperCase()) {
            case "MES_1" -> vence.minusMonths(1);
            case "DIAS_5" -> vence.minusDays(5);
            case "DIA_1" -> vence.minusDays(1);
            case "HOY" -> vence;
            default -> null;
        };
    }

    public String etiquetaParaMensaje(String tipoRecordatorio) {
        if (tipoRecordatorio == null) {
            return "";
        }
        return switch (tipoRecordatorio.toUpperCase()) {
            case "MES_1" -> "Falta 1 mes para el vencimiento";
            case "DIAS_5" -> "Faltan 5 días para el vencimiento";
            case "DIA_1" -> "Falta 1 día para el vencimiento";
            case "HOY" -> "Vence hoy";
            default -> "";
        };
    }
}
