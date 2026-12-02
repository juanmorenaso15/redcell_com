package com.redcell.soat.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

/** Registro del PDF original de una póliza. El archivo está en disco, en {@code rutaRelativa}. */
@Data
@Entity
@Table(name = "poliza_documentos")
public class PolizaDocumento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "poliza_id", nullable = false)
    private Long polizaId;

    @Column(name = "nombre_original", nullable = false)
    private String nombreOriginal;

    @Column(name = "ruta_relativa", nullable = false, unique = true)
    private String rutaRelativa;

    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "tamano_bytes", nullable = false)
    private Long tamanoBytes;

    @Column(name = "subido_por", nullable = false, length = 120)
    private String subidoPor;

    @Column(name = "subido_en", nullable = false)
    private LocalDateTime subidoEn = LocalDateTime.now();
}
