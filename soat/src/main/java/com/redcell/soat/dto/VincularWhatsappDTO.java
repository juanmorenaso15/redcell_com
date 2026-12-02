package com.redcell.soat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class VincularWhatsappDTO {

    /** Número del teléfono que se va a vincular, con indicativo y solo dígitos (ej. 573001234567). */
    @NotBlank(message = "El número de teléfono es obligatorio")
    @Pattern(regexp = "^\\d{10,15}$", message = "Escribe el número con indicativo y solo dígitos (ej. 573001234567)")
    private String telefono;
}
