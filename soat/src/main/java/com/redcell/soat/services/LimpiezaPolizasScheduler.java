package com.redcell.soat.services;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.redcell.soat.repository.PolizaDocumentoRepository;
import com.redcell.soat.repository.PolizaRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Cada semana elimina las pólizas reemplazadas (activo = false) junto con su PDF: ya existe la
 * póliza activa con su propio PDF. Después borra los archivos que no tengan registro.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LimpiezaPolizasScheduler {

    private static final ZoneId ZONA_COLOMBIA = ZoneId.of("America/Bogota");

    private final PolizaRepository polizaRepository;
    private final PolizaDocumentoRepository documentoRepository;
    private final AlmacenPdfService almacenPdf;

    /**
     * Lo llama el reloj de Spring. Tiene que ser transaccional él mismo: la llamada de abajo es interna y no
     * pasa por el proxy, así que el {@code @Transactional} de {@link #limpiarPolizasInactivas()} no se aplicaba
     * y el borrado fallaba con «Executing an update/delete query» sin borrar nada.
     */
    @Scheduled(cron = "${soat.limpieza.cron:0 59 23 * * SUN}", zone = "America/Bogota")
    @Transactional
    public void limpiarPolizasInactivasProgramado() {
        limpiarPolizasInactivas();
    }

    @Transactional
    public Map<String, Object> limpiarPolizasInactivas() {
        LocalDateTime ejecucion = LocalDateTime.now(ZONA_COLOMBIA);

        // Las filas de documentos caen por CASCADE al borrar la póliza; los archivos se borran
        // solo cuando esta transacción se confirma.
        List<String> archivos = documentoRepository.rutasDePolizasInactivas();
        int polizasEliminadas = polizaRepository.deletePolizasInactivas();
        almacenPdf.borrarAlConfirmar(archivos);

        int huerfanos = almacenPdf.barrerHuerfanos(documentoRepository::existsByRutaRelativa, Duration.ofDays(1));

        log.info("Limpieza semanal ({}): pólizas inactivas eliminadas={}, PDF de esas pólizas={}, archivos huérfanos={}",
                ejecucion, polizasEliminadas, archivos.size(), huerfanos);

        Map<String, Object> resumen = new LinkedHashMap<>();
        resumen.put("fechaEjecucion", ejecucion);
        resumen.put("polizasEliminadas", polizasEliminadas);
        resumen.put("pdfEliminados", archivos.size());
        resumen.put("archivosHuerfanos", huerfanos);
        return resumen;
    }
}
