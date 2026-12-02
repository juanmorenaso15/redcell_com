package com.redcell.soat.controller;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.redcell.soat.services.PolizaDocumentoService;

import lombok.RequiredArgsConstructor;

/** PDF originales de las pólizas: cualquier usuario con sesión puede consultarlos. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DocumentoController {

    public record DocumentoDTO(Long id, Long polizaId, String nombreOriginal, long tamanoBytes, String sha256,
            String subidoPor, LocalDateTime subidoEn) {
    }

    private final PolizaDocumentoService documentoService;

    @GetMapping("/polizas/{polizaId}/documentos")
    public ResponseEntity<List<DocumentoDTO>> listar(@PathVariable Long polizaId) {
        List<DocumentoDTO> documentos = documentoService.listar(polizaId).stream()
                .map(d -> new DocumentoDTO(d.getId(), d.getPolizaId(), d.getNombreOriginal(), d.getTamanoBytes(),
                        d.getSha256(), d.getSubidoPor(), d.getSubidoEn()))
                .toList();
        return ResponseEntity.ok(documentos);
    }

    @GetMapping("/documentos/{id}/archivo")
    public ResponseEntity<Resource> archivo(
            @PathVariable Long id,
            @RequestParam(defaultValue = "false") boolean descargar,
            Authentication auth) {
        PolizaDocumentoService.Descarga descarga = documentoService.descargar(id, auth.getName());
        ContentDisposition disposicion = (descargar ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(descarga.nombreSugerido())
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(descarga.tamanoBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposicion.toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(descarga.recurso());
    }
}
