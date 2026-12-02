package com.redcell.soat.controller;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.redcell.soat.dto.ApiResponse;
import com.redcell.soat.dto.VincularWhatsappDTO;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.security.LimitadorSolicitudes;
import com.redcell.soat.services.WhatsAppNotificationService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Vinculación del número de WhatsApp que envía los recordatorios. Solo ADMIN. */
@RestController
@RequestMapping("/api/whatsapp")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class WhatsAppAdminController {

    private final WhatsAppNotificationService whatsapp;
    private final LimitadorSolicitudes limitador;

    @Value("${whatsapp.automatico:true}")
    private boolean automatico;

    @GetMapping("/estado")
    public ResponseEntity<Map<String, Object>> estado() {
        Optional<JsonNode> servicio = whatsapp.estado();
        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("configurado", whatsapp.estaConfigurado());
        respuesta.put("disponible", servicio.isPresent());
        respuesta.put("conectado", servicio.map(s -> s.path("logged_in").asBoolean(false)).orElse(false));
        respuesta.put("reiniciando", servicio.map(s -> s.path("reiniciando").asBoolean(false)).orElse(false));
        respuesta.put("qrDisponible", servicio.map(s -> s.path("qr_disponible").asBoolean(false)).orElse(false));
        respuesta.put("automatico", automatico);
        return ResponseEntity.ok(respuesta);
    }

    @GetMapping("/qr")
    public ResponseEntity<byte[]> qr() {
        byte[] imagen = whatsapp.qr().orElseThrow(() -> new NegocioException(
                "El código QR todavía no está disponible. Espera unos segundos o verifica que no haya una sesión activa."));
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(imagen);
    }

    @PostMapping("/codigo")
    public ResponseEntity<Map<String, String>> codigo(@Valid @RequestBody VincularWhatsappDTO dto, Authentication auth) {
        limitador.exigir("whatsapp-codigo:" + auth.getName(), 5, Duration.ofMinutes(10));
        return ResponseEntity.ok(Map.of("codigo", whatsapp.solicitarCodigo(dto.getTelefono())));
    }

    @PostMapping("/reiniciar")
    public ResponseEntity<ApiResponse> reiniciar(Authentication auth) {
        limitador.exigir("whatsapp-reiniciar:" + auth.getName(), 3, Duration.ofMinutes(10));
        whatsapp.reiniciarSesion();
        return ResponseEntity.ok(new ApiResponse("Sesión cerrada. Escanea el nuevo QR para vincular un número."));
    }
}
