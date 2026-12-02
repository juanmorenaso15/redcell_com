package com.redcell.soat.services;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.redcell.soat.exception.NegocioException;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

/**
 * Guarda los PDF originales en disco. Los nombres los genera el servidor (UUID): nada que venga
 * del usuario forma parte de la ruta, y aun así toda ruta se comprueba contra el directorio base.
 */
@Slf4j
@Service
public class AlmacenPdfService {

    public record Guardado(String rutaRelativa, String sha256, long tamanoBytes) {
    }

    private final Path base;

    public AlmacenPdfService(@Value("${app.pdf.directorio:./data/pdfs}") String directorio) {
        this.base = Path.of(directorio).toAbsolutePath().normalize();
    }

    @PostConstruct
    void crearDirectorio() throws IOException {
        Files.createDirectories(base);
    }

    public Guardado guardar(byte[] contenido) {
        LocalDate hoy = LocalDate.now();
        String relativa = "%d/%02d/%s.pdf".formatted(hoy.getYear(), hoy.getMonthValue(), UUID.randomUUID());
        Path destino = resolver(relativa);
        try {
            Files.createDirectories(destino.getParent());
            // Se escribe en un temporal y se mueve: nunca queda un PDF a medias con el nombre final.
            Path temporal = Files.createTempFile(destino.getParent(), "subida-", ".tmp");
            try {
                Files.write(temporal, contenido);
                Files.move(temporal, destino, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporal);
            }
        } catch (IOException e) {
            log.error("No se pudo guardar el PDF en el almacenamiento", e);
            throw new NegocioException("No se pudo guardar el PDF en el servidor. Intenta de nuevo.");
        }
        return new Guardado(relativa, sha256(contenido), contenido.length);
    }

    /** Ruta absoluta de un archivo guardado; rechaza cualquier ruta que salga del directorio base. */
    public Path resolver(String rutaRelativa) {
        if (rutaRelativa == null || rutaRelativa.isBlank() || rutaRelativa.indexOf('\0') >= 0) {
            throw new NegocioException("Ruta de archivo no válida");
        }
        Path ruta = base.resolve(rutaRelativa).normalize();
        if (!ruta.startsWith(base) || ruta.equals(base)) {
            throw new NegocioException("Ruta de archivo no válida");
        }
        return ruta;
    }

    /** Archivo regular dentro del almacén (no sigue enlaces simbólicos); vacío si no existe. */
    public Path archivoExistente(String rutaRelativa) {
        Path ruta = resolver(rutaRelativa);
        if (!Files.isRegularFile(ruta, LinkOption.NOFOLLOW_LINKS)) {
            throw new NegocioException("El archivo PDF ya no está disponible en el servidor");
        }
        return ruta;
    }

    /** Borrado tolerante: si no se puede, se avisa en el log y se sigue. */
    public boolean borrar(String rutaRelativa) {
        try {
            return Files.deleteIfExists(resolver(rutaRelativa));
        } catch (IOException | NegocioException e) {
            log.warn("No se pudo borrar el archivo {}: {}", rutaRelativa, e.getMessage());
            return false;
        }
    }

    /**
     * Borra los archivos cuando la transacción en curso se confirma; sin transacción, de inmediato.
     * Así un borrado de la base que se revierta no deja registros apuntando a archivos inexistentes.
     */
    public void borrarAlConfirmar(Collection<String> rutas) {
        if (rutas.isEmpty()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    rutas.forEach(AlmacenPdfService.this::borrar);
                }
            });
        } else {
            rutas.forEach(this::borrar);
        }
    }

    /** Borra los archivos del almacén que ninguna fila de la base referencia y tienen más de {@code antiguedad}. */
    public int barrerHuerfanos(Predicate<String> existeEnBase, Duration antiguedad) {
        Instant limite = Instant.now().minus(antiguedad);
        int borrados = 0;
        try (Stream<Path> archivos = Files.walk(base)) {
            for (Path archivo : (Iterable<Path>) archivos.filter(Files::isRegularFile)::iterator) {
                BasicFileAttributes atributos = Files.readAttributes(archivo, BasicFileAttributes.class);
                if (atributos.lastModifiedTime().toInstant().isAfter(limite)) {
                    continue;
                }
                String relativa = base.relativize(archivo).toString().replace('\\', '/');
                boolean temporal = relativa.endsWith(".tmp");
                if ((temporal || !existeEnBase.test(relativa)) && Files.deleteIfExists(archivo)) {
                    borrados++;
                }
            }
        } catch (IOException e) {
            log.warn("No se pudo revisar el almacén de PDF: {}", e.getMessage());
        }
        return borrados;
    }

    static String sha256(byte[] contenido) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contenido));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
