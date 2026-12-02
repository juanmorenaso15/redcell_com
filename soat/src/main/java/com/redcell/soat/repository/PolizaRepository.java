package com.redcell.soat.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.redcell.soat.entity.Poliza;

public interface PolizaRepository extends JpaRepository<Poliza, Long>, JpaSpecificationExecutor<Poliza> {

    List<Poliza> findByPlaca(String placa);

    Optional<Poliza> findByPlacaAndActivoTrue(String placa);

    List<Poliza> findByActivoTrue();

    // Solo la columna de notas: no pisa una edición de la póliza hecha al mismo tiempo.
    // clearAutomatically: la póliza que se lea después debe traer las notas nuevas, no la copia en memoria.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Poliza p SET p.notas = :notas WHERE p.id = :id")
    int actualizarNotas(@Param("id") Long id, @Param("notas") String notas);

    @Modifying
    @Query("DELETE FROM Poliza p WHERE p.activo = false OR p.activo IS NULL")
    int deletePolizasInactivas();
}