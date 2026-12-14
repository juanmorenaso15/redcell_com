package com.redcell.soat.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Edición parcial: un campo nulo no se modifica. Los límites son holgados para admitir los
 * datos ya guardados y los teléfonos enmascarados que vienen en algunos PDF.
 */
@Data
public class PolizaUpdateDTO {

    @Size(max = 80, message = "El tipo de vehículo es demasiado largo")
    private String tipoVehiculo;

    @Pattern(regexp = "^[A-Za-z0-9 -]{1,10}$", message = "La placa solo admite letras, números, espacio o guion (máx. 10)")
    private String placa;

    @Size(max = 200, message = "El nombre del propietario es demasiado largo")
    private String propietario;

    @Size(max = 20, message = "El tipo de documento es demasiado largo")
    private String tipoDocumento;

    @PositiveOrZero(message = "El documento no puede ser negativo")
    private Long documento;

    private LocalDate desde;
    private LocalDate hasta;

    @Size(max = 150, message = "La marca y línea son demasiado largas")
    private String marcaLinea;

    @Min(value = 0, message = "El cilindraje no puede ser negativo")
    @Max(value = 100000, message = "El cilindraje no es válido")
    private Integer cilindraje;

    @Size(max = 120, message = "El nombre de la aseguradora es demasiado largo")
    private String aseguradora;

    @Max(value = 200, message = "La edad del vehículo no es válida")
    private Integer edadVehiculo;

    @DecimalMin(value = "0", message = "La capacidad no puede ser negativa")
    @DecimalMax(value = "100000", message = "La capacidad no es válida")
    private BigDecimal capacidadToneladas;

    @DecimalMax(value = "10000000", message = "El uso de plataforma supera el máximo permitido")
    private BigDecimal usoPlataforma;

    @Pattern(regexp = "^[0-9A-Za-z+*#() .-]{0,30}$", message = "El teléfono no es válido")
    private String telefono;

    @Size(max = 120, message = "El correo no puede superar 120 caracteres")
    private String email;
}
