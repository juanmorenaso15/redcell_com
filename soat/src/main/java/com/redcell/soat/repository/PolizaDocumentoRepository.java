package com.redcell.soat.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.redcell.soat.entity.PolizaDocumento;

public interface PolizaDocumentoRepository extends JpaRepository<PolizaDocumento, Long> {

    List<PolizaDocumento> findByPolizaIdOrderBySubidoEnDescIdDesc(Long polizaId);

    List<PolizaDocumento> findByPolizaIdIn(Collection<Long> polizaIds);

    boolean existsByRutaRelativa(String rutaRelativa);

    @Query("select d.rutaRelativa from PolizaDocumento d where d.polizaId in "
            + "(select p.id from Poliza p where p.activo = false or p.activo is null)")
    List<String> rutasDePolizasInactivas();
}
