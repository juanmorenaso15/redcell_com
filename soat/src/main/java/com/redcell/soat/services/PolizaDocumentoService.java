package com.redcell.soat.services;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.redcell.soat.entity.Poliza;
import com.redcell.soat.entity.PolizaDocumento;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.repository.PolizaDocumentoRepository;
import com.redcell.soat.repository.PolizaRepository;
import com.redcell.soat.security.Correos;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Registro y consulta de los PDF originales de las pólizas. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolizaDocumentoService {

    public record Descarga(Resource recurso, long tamanoBytes, String nombreSugerido) {
    }

    private final AlmacenPdfService almacen;
    private final PolizaDocumentoRepository documentoRepository;
    private final PolizaRepository polizaRepository;
    private final PolizaService polizaService;

    /**
     * Guarda la póliza y su PDF original. El archivo se escribe primero; si la transacción no llega
     * a confirmarse, se borra, así no quedan archivos sin registro.
     */
    @Transactional
    public Poliza guardarPolizaConPdf(Poliza poliza, byte[] contenido, String nombreOriginal, String usuario) {
        AlmacenPdfService.Guardado guardado = almacen.guardar(contenido);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int estado) {
                if (estado != STATUS_COMMITTED) {
                    almacen.borrar(guardado.rutaRelativa());
                }
            }
        });

        Poliza guardada = polizaService.guardarOActualizarPoliza(poliza);

        PolizaDocumento documento = new PolizaDocumento();
        documento.setPolizaId(guardada.getId());
        documento.setNombreOriginal(sanearNombre(nombreOriginal));
        documento.setRutaRelativa(guardado.rutaRelativa());
        documento.setSha256(guardado.sha256());
        documento.setTamanoBytes(guardado.tamanoBytes());
        documento.setSubidoPor(limitar(usuario, 120));
        documento.setSubidoEn(LocalDateTime.now());
        documentoRepository.save(documento);
        return guardada;
    }

    public List<PolizaDocumento> listar(Long polizaId) {
        polizaService.obtenerPorId(polizaId);
        return documentoRepository.findByPolizaIdOrderBySubidoEnDescIdDesc(polizaId);
    }

    public Descarga descargar(Long documentoId, String usuario) {
        PolizaDocumento documento = documentoRepository.findById(documentoId)
                .orElseThrow(() -> new NegocioException("Documento no encontrado"));
        Path archivo = almacen.archivoExistente(documento.getRutaRelativa());

        String placa = polizaRepository.findById(documento.getPolizaId()).map(Poliza::getPlaca).orElse("");
        String nombre = "soat-" + placa.replaceAll("[^A-Za-z0-9-]", "") + ".pdf";
        log.info("Descarga del documento {} (póliza {}) por {}", documentoId, documento.getPolizaId(),
                Correos.enmascarar(usuario));
        try {
            return new Descarga(new FileSystemResource(archivo), Files.size(archivo), nombre);
        } catch (java.io.IOException e) {
            throw new NegocioException("El archivo PDF ya no está disponible en el servidor");
        }
    }

    /** Sin rutas, sin caracteres de control y con un largo razonable. */
    static String sanearNombre(String nombre) {
        String limpio = nombre == null ? "" : nombre;
        limpio = limpio.substring(Math.max(limpio.lastIndexOf('/'), limpio.lastIndexOf('\\')) + 1);
        limpio = limpio.replaceAll("\\p{Cntrl}", "").trim();
        if (limpio.isEmpty()) {
            return "poliza.pdf";
        }
        return limitar(limpio, 255);
    }

    private static String limitar(String texto, int maximo) {
        String valor = texto == null ? "" : texto;
        return valor.length() <= maximo ? valor : valor.substring(0, maximo);
    }

    static byte[] bytes(String texto) {
        return texto.getBytes(StandardCharsets.UTF_8);
    }
}
