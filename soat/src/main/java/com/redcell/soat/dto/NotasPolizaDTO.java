package com.redcell.soat.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class NotasPolizaDTO {

    /** Texto libre; vacío o nulo borra las notas. */
    @Size(max = 2000, message = "Las notas no pueden superar 2000 caracteres")
    private String notas;
}
