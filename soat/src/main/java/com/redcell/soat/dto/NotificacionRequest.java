package com.redcell.soat.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class NotificacionRequest {

    @Pattern(regexp = "^[0-9A-Za-z+*#() .-]{0,30}$", message = "El teléfono no es válido")
    private String telefono;

    @Email(message = "El formato del correo no es válido")
    @Size(max = 120, message = "El correo no puede superar 120 caracteres")
    private String email;

    private Boolean whatsapp;
    private Boolean gmail;
}
