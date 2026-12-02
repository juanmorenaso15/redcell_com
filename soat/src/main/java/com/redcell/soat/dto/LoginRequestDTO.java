package com.redcell.soat.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

@Data 
public class LoginRequestDTO {
    @NotBlank (message = "El email es obligatorio")
    @Email (message = "El formato del correo no es válido")
    @Size(max = 120, message = "El correo no puede superar 120 caracteres")
    private String email;

    // Sin reglas de complejidad: solo se limita el tamaño para no bloquear cuentas antiguas.
    @ToString.Exclude
    @NotBlank(message = "La contraseña es obligatoria")
    @Size(max = 128, message = "La contraseña es demasiado larga")
    private String password;
}