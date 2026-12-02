package com.redcell.soat.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Entrada para crear o editar una tarifa. No admite id ni fecha de creación, y un campo
 * ausente al editar significa "no cambiar".
 */
@Data
public class ConfiguracionTarifaDTO {

    @Size(max = 100, message = "El nombre no puede superar 100 caracteres")
    private String nombre;

    @DecimalMin(value = "0", message = "El valor no puede ser negativo")
    @DecimalMax(value = "10000000", message = "El valor supera el máximo permitido")
    private BigDecimal valor;

    private Boolean activo;
}
