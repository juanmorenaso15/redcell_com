package com.redcell.soat.controller;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.redcell.soat.dto.AlertaRecordatorioDTO;
import com.redcell.soat.dto.ApiResponse;
import com.redcell.soat.dto.NotasPolizaDTO;
import com.redcell.soat.dto.NotificacionRequest;
import com.redcell.soat.dto.PolizaUpdateDTO;
import com.redcell.soat.entity.HistorialRecordatorioSoat;
import com.redcell.soat.entity.Poliza;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.security.Correos;
import com.redcell.soat.security.LimitadorSolicitudes;
import com.redcell.soat.security.Roles;
import com.redcell.soat.services.AlertaRecordatorioService;
import com.redcell.soat.services.NotificacionSoatService;
import com.redcell.soat.services.EnvioWhatsappService;
import com.redcell.soat.services.PdfExtractorService;
import com.redcell.soat.services.PolizaDocumentoService;
import com.redcell.soat.services.PolizaService;
import com.redcell.soat.services.RecordatorioSoatScheduler;
import com.redcell.soat.services.WhatsAppNotificationService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/polizas")
@RequiredArgsConstructor
public class PolizaController {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_LARGO_BUSQUEDA = 100;

    private final PdfExtractorService pdfExtractorService;
    private final PolizaService polizaService;
    private final NotificacionSoatService notificacionSoatService;
    private final RecordatorioSoatScheduler recordatorioSoatScheduler;
    private final AlertaRecordatorioService alertaRecordatorioService;
    private final LimitadorSolicitudes limitador;
    private final PolizaDocumentoService documentoService;
    private final EnvioWhatsappService envioWhatsappService;
    private final WhatsAppNotificationService whatsAppNotificationService;

    @PostMapping("/upload")
    public ResponseEntity<ApiResponse> subirPdf(@RequestParam("file") MultipartFile file, Authentication auth) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(new ApiResponse("El archivo está vacío"));
        }

        byte[] contenido;
        try {
            contenido = file.getBytes();
        } catch (java.io.IOException e) {
            throw new NegocioException("No se pudo leer el archivo recibido");
        }

        // El contenido decide: el nombre y el Content-Type los pone el cliente.
        Poliza poliza = pdfExtractorService.extraerDatosPdf(contenido);

        if (poliza.getPlaca() == null || poliza.getPlaca().isBlank()) {
            return ResponseEntity.badRequest().body(new ApiResponse("No se pudo extraer la placa del PDF. Verifica el formato."));
        }

        // Guarda la póliza y el PDF original en una sola operación.
        Poliza guardada = documentoService.guardarPolizaConPdf(
                poliza, contenido, file.getOriginalFilename(), auth.getName());

        String avisoTarifa = (guardada.getPrecioSoat() == null)
                ? " (Revisa los datos del vehículo para completar el cálculo de tarifa)."
                : ". Las pólizas anteriores fueron desactivadas si existían.";

        return ResponseEntity.ok(new ApiResponse("Póliza guardada. Placa: " + guardada.getPlaca() + avisoTarifa));
    }

    /**
     * Listado paginado (10 por defecto) y filtrado desde el backend.
     * Ejemplo: GET /api/polizas?page=0&size=10&q=ABC&aseguradora=PREVISORA&tipoVehiculo=MOTO&vigencia=VIGENTE
     */
@GetMapping
    public ResponseEntity<Page<Poliza>> listarPaginado(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String aseguradora,
            @RequestParam(required = false) String tipoVehiculo,
            @RequestParam(required = false) String vigencia,
            @RequestParam(defaultValue = "true") boolean soloActivas,
            @RequestParam(defaultValue = "id") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir) {

        int safePage = Math.max(page, 0);
        int safeSize = (size <= 0) ? DEFAULT_PAGE_SIZE : Math.min(size, 100);

        Sort.Direction direction = "asc".equalsIgnoreCase(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        String propOrden = validarCampoOrden(sortBy);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(direction, propOrden));

        String busqueda = (q != null && q.length() > MAX_LARGO_BUSQUEDA) ? q.substring(0, MAX_LARGO_BUSQUEDA) : q;

        Page<Poliza> resultado = polizaService.buscarPaginado(
                busqueda, aseguradora, tipoVehiculo, vigencia, soloActivas, pageable
        );

        return ResponseEntity.ok(resultado);
    }

    private String validarCampoOrden(String sortBy) {
        if (sortBy == null) return "id";
        return switch (sortBy) {
            case "id", "placa", "propietario", "aseguradora", "tipoVehiculo", "desde", "hasta", "precioSoat", "totalPagar" -> sortBy;
            default -> "id";
        };
    }

    @GetMapping("/{id}")
    public ResponseEntity<Poliza> obtenerPorId(@PathVariable Long id) {
        return ResponseEntity.ok(polizaService.obtenerPorId(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Poliza> actualizar(
            @PathVariable Long id,
            @Valid @RequestBody PolizaUpdateDTO dto,
            Authentication auth) {
        Poliza actualizada = polizaService.actualizar(id, dto, auth.getName());
        return ResponseEntity.ok(actualizada);
    }

    @PatchMapping("/{id}/notas")
    public ResponseEntity<Poliza> guardarNotas(
            @PathVariable Long id,
            @Valid @RequestBody NotasPolizaDTO dto,
            Authentication auth) {
        return ResponseEntity.ok(polizaService.guardarNotas(id, dto.getNotas(), auth.getName()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse> eliminar(@PathVariable Long id) {
        polizaService.eliminar(id);
        return ResponseEntity.ok(new ApiResponse("Póliza eliminada exitosamente"));
    }

    @GetMapping("/alertas-recordatorios")
    public ResponseEntity<List<AlertaRecordatorioDTO>> obtenerAlertasRecordatorios(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        return ResponseEntity.ok(alertaRecordatorioService.obtenerAlertasPendientes(fecha));
    }

    @PostMapping("/{id}/recordatorios/marcar-whatsapp-enviado")
    public ResponseEntity<Map<String, Object>> marcarWhatsappEnviado(
            @PathVariable Long id,
            @RequestParam String tipo) {

        HistorialRecordatorioSoat actualizado = alertaRecordatorioService.marcarWhatsappEnviado(id, tipo);

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("estado", "WHATSAPP_MARCADO_ENVIADO");
        respuesta.put("polizaId", actualizado.getPolizaId());
        respuesta.put("placa", actualizado.getPlaca());
        respuesta.put("tipoRecordatorio", actualizado.getTipoRecordatorio());
        respuesta.put("enviadoWhatsapp", actualizado.getEnviadoWhatsapp());
        respuesta.put("enviadoEmail", actualizado.getEnviadoEmail());
        return ResponseEntity.ok(respuesta);
    }

    @PostMapping("/{id}/notificar")
    public ResponseEntity<Map<String, Object>> notificarPoliza(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) NotificacionRequest req,
            Authentication auth) {

        limitador.exigir("notificar:" + auth.getName(), 30, Duration.ofMinutes(1));
        Poliza poliza = polizaService.obtenerPorId(id);

        String tel = (req != null) ? req.getTelefono() : null;
        String mail = (req != null) ? req.getEmail() : null;
        exigirDestinoPermitido(auth, poliza, tel, mail);
        boolean sendWs = (req != null) && Boolean.TRUE.equals(req.getWhatsapp());
        boolean sendMail = (req == null) || req.getGmail() == null || req.getGmail();

        if (sendWs && !whatsAppNotificationService.estaConectado()) {
            throw new NegocioException("WhatsApp no está conectado. Un administrador debe vincular el número.");
        }
        if (sendMail) {
            notificacionSoatService.encolarCorreo(poliza.getId(), mail, null, null, null);
        }
        if (sendWs) {
            envioWhatsappService.encolar(poliza.getId(), tel, null, null, null, false);
        }

        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("estado", "ENCOLADO");
        respuesta.put("mensaje", "Notificación encolada para envío en segundo plano");
        respuesta.put("polizaId", poliza.getId());
        respuesta.put("placa", poliza.getPlaca());
        respuesta.put("whatsapp", sendWs);
        respuesta.put("gmail", sendMail);

        return ResponseEntity.accepted().body(respuesta);
    }

    @PostMapping("/recordatorios/ejecutar")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> ejecutarRecordatoriosManual(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
            @RequestParam(required = false) String tipo,
            @RequestParam(defaultValue = "false") boolean ignorarHistorial) {

        Map<String, Object> resultado = recordatorioSoatScheduler.ejecutarRecordatorios(fecha, tipo, ignorarHistorial);
        return ResponseEntity.ok(resultado);
    }

    /**
     * El mensaje lleva datos personales del cliente: solo un ADMIN puede enviarlo a un
     * destino distinto del registrado en la póliza.
     */
    private void exigirDestinoPermitido(Authentication auth, Poliza poliza, String telefono, String correo) {
        boolean esAdmin = auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_" + Roles.ADMIN));
        if (esAdmin) {
            return;
        }
        boolean otroCorreo = correo != null && !correo.isBlank()
                && !Correos.normalizar(correo).equals(Correos.normalizar(poliza.getEmail()));
        boolean otroTelefono = telefono != null && !telefono.isBlank()
                && !soloDigitos(telefono).equals(soloDigitos(poliza.getTelefono()));
        if (otroCorreo || otroTelefono) {
            throw new AccessDeniedException("Destino distinto del registrado en la póliza");
        }
    }

    private String soloDigitos(String valor) {
        return valor == null ? "" : valor.replaceAll("\\D", "");
    }
}