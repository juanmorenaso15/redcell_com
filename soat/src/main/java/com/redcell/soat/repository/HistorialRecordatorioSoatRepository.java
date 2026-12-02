package com.redcell.soat.repository;

import java.time.LocalDate;
import java.util.Optional;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.redcell.soat.entity.HistorialRecordatorioSoat;

public interface HistorialRecordatorioSoatRepository extends JpaRepository<HistorialRecordatorioSoat, Long> {

    Optional<HistorialRecordatorioSoat> findByPolizaIdAndTipoRecordatorioAndFechaVencimiento(
            Long polizaId,
            String tipoRecordatorio,
            LocalDate fechaVencimiento
    );

    // Cada canal (correo y WhatsApp) marca solo su propia casilla: dos envíos simultáneos no se pisan.
    @Transactional
    @Modifying
    @Query("update HistorialRecordatorioSoat h set h.enviadoWhatsapp = true, h.enviadoEn = :ahora "
            + "where h.polizaId = :polizaId and h.tipoRecordatorio = :tipo and h.fechaVencimiento = :fecha")
    int marcarWhatsappEnviado(@Param("polizaId") Long polizaId, @Param("tipo") String tipo,
            @Param("fecha") LocalDate fecha, @Param("ahora") LocalDateTime ahora);

    @Transactional
    @Modifying
    @Query("update HistorialRecordatorioSoat h set h.enviadoEmail = true, h.enviadoEn = :ahora "
            + "where h.polizaId = :polizaId and h.tipoRecordatorio = :tipo and h.fechaVencimiento = :fecha")
    int marcarEmailEnviado(@Param("polizaId") Long polizaId, @Param("tipo") String tipo,
            @Param("fecha") LocalDate fecha, @Param("ahora") LocalDateTime ahora);
}