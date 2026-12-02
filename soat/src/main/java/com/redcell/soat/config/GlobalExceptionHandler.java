package com.redcell.soat.config;

import java.time.LocalDateTime;

import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import com.redcell.soat.dto.ErrorResponse;
import com.redcell.soat.exception.DemasiadasSolicitudesException;
import com.redcell.soat.exception.NegocioException;

import lombok.extern.slf4j.Slf4j;

/**
 * Solo los mensajes de {@link NegocioException} y de validación llegan al cliente. El resto
 * (SQL, clases internas, trazas) se queda en los logs.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NegocioException.class)
    public ResponseEntity<ErrorResponse> handleNegocio(NegocioException ex) {
        return responder(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(DemasiadasSolicitudesException.class)
    public ResponseEntity<ErrorResponse> handleLimite(DemasiadasSolicitudesException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getSegundosEspera()))
                .body(cuerpo(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex) {
        return responder(HttpStatus.FORBIDDEN, "No tienes permisos para realizar esta acción");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
        return responder(HttpStatus.BAD_REQUEST, "El archivo supera el tamaño máximo permitido (10 MB)");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationExceptions(MethodArgumentNotValidException ex) {
        String mensaje = ex.getBindingResult().getFieldError() != null
                ? ex.getBindingResult().getFieldError().getDefaultMessage()
                : "Error de validación en los datos enviados";
        return responder(HttpStatus.BAD_REQUEST, mensaje);
    }

    @ExceptionHandler({ HttpMessageNotReadableException.class, TypeMismatchException.class, MultipartException.class })
    public ResponseEntity<ErrorResponse> handleFormato(Exception ex) {
        log.warn("Solicitud con formato inválido: {}", ex.getClass().getSimpleName());
        return responder(HttpStatus.BAD_REQUEST, "La solicitud no tiene un formato válido");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleIntegridad(DataIntegrityViolationException ex) {
        log.warn("Violación de integridad en la base de datos", ex);
        return responder(HttpStatus.CONFLICT,
                "No se pudo guardar: los datos chocan con un registro existente o superan los límites permitidos");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(Exception ex) {
        // Errores propios de Spring MVC (ruta inexistente, método no permitido...) conservan su código.
        if (ex instanceof org.springframework.web.ErrorResponse errorMvc) {
            return responder(errorMvc.getStatusCode(), "La solicitud no es válida");
        }
        log.error("Error interno no controlado", ex);
        return responder(HttpStatus.INTERNAL_SERVER_ERROR, "Ocurrió un error interno en el servidor");
    }

    private ResponseEntity<ErrorResponse> responder(HttpStatusCode status, String mensaje) {
        return ResponseEntity.status(status).body(cuerpo(status, mensaje));
    }

    private ErrorResponse cuerpo(HttpStatusCode status, String mensaje) {
        return new ErrorResponse(status.value(), mensaje, LocalDateTime.now());
    }
}
