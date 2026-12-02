package com.redcell.soat.services;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.redcell.soat.entity.User;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.security.CandadosPorClave;
import com.redcell.soat.security.Correos;
import com.redcell.soat.security.LimitadorSolicitudes;

import lombok.extern.slf4j.Slf4j;

/**
 * Recuperación de contraseña con código OTP de 6 dígitos. El código está ligado a un correo,
 * vence a los 15 minutos, admite pocos intentos y se usa una sola vez.
 */
@Slf4j
@Service
public class RecuperacionContrasenaService {

    private static final Duration VIGENCIA_CODIGO = Duration.ofMinutes(15);
    private static final int MAX_FALLOS_POR_CODIGO = 5;
    private static final String CODIGO_INVALIDO = "Código OTP inválido o expirado. Solicita uno nuevo.";

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final LimitadorSolicitudes limitador;
    private final CandadosPorClave candados;
    private final Executor executor;

    private final SecureRandom secureRandom = new SecureRandom();
    /** Intentos fallidos del código vigente de cada usuario. */
    private final Map<Long, Integer> fallosPorUsuario = new ConcurrentHashMap<>();

    public RecuperacionContrasenaService(
            UserRepository userRepository,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            EmailService emailService,
            LimitadorSolicitudes limitador,
            CandadosPorClave candados,
            @Qualifier("correoSeguridadExecutor") Executor executor) {
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
        this.limitador = limitador;
        this.candados = candados;
        this.executor = executor;
    }

    /**
     * Acepta la solicitud y hace todo el trabajo en segundo plano: la respuesta es igual, y
     * tarda lo mismo, exista o no la cuenta.
     */
    public void solicitar(String email, String ipCliente) {
        String correo = Correos.normalizar(email);
        // Los cupos por IP evitan que un tercero agote el cupo de la persona dueña de la cuenta;
        // el cupo global por correo solo frena a quien dispone de muchas IP.
        limitador.exigir("otp-espera:" + correo, 1, Duration.ofSeconds(60));
        limitador.exigir("otp-hora-ip:" + correo + "|" + ipCliente, 4, Duration.ofHours(1));
        limitador.exigir("otp-hora:" + correo, 6, Duration.ofHours(1));
        executor.execute(() -> generarYEnviar(correo));
    }

    private void generarYEnviar(String correo) {
        try {
            String codigo = String.valueOf(secureRandom.nextInt(900_000) + 100_000);
            User destinatario = candados.ejecutar(correo, () -> {
                User user = userRepository.findByEmail(correo).orElse(null);
                if (user == null || !Boolean.TRUE.equals(user.getEstado())) {
                    return null;
                }
                userRepository.guardarCodigoRecuperacion(
                        user.getId(), huellaCodigo(user, codigo), LocalDateTime.now().plus(VIGENCIA_CODIGO));
                fallosPorUsuario.remove(user.getId());
                return user;
            });
            if (destinatario != null) {
                emailService.enviarCorreoRecuperacion(destinatario.getEmail(), destinatario.getUsername(), codigo);
            }
        } catch (Exception e) {
            log.error("No se pudo procesar la recuperación de contraseña de {}", Correos.enmascarar(correo), e);
        }
    }

    public void restablecer(String email, String ipCliente, String codigo, String nuevaContrasena) {
        String correo = Correos.normalizar(email);
        // Por correo e IP: quien adivine códigos solo agota su propio cupo. Contra la fuerza bruta
        // desde muchas IP protegen el tope de 5 fallos por código y el de códigos emitidos por hora.
        limitador.exigir("otp-verificar:" + correo + "|" + ipCliente, 20, Duration.ofDays(1));

        candados.ejecutar(correo, () -> {
            User user = userRepository.findByEmail(correo).orElse(null);
            if (user == null
                    || !Boolean.TRUE.equals(user.getEstado())
                    || user.getResetToken() == null
                    || user.getResetTokenExpiration() == null
                    || user.getResetTokenExpiration().isBefore(LocalDateTime.now())) {
                throw new NegocioException(CODIGO_INVALIDO);
            }

            String huellaGuardada = user.getResetToken();
            if (!JwtService.coinciden(huellaCodigo(user, codigo.trim()), huellaGuardada)) {
                if (fallosPorUsuario.merge(user.getId(), 1, Integer::sum) >= MAX_FALLOS_POR_CODIGO) {
                    userRepository.borrarCodigoRecuperacion(user.getId());
                    fallosPorUsuario.remove(user.getId());
                }
                throw new NegocioException(CODIGO_INVALIDO);
            }

            if (passwordEncoder.matches(nuevaContrasena, user.getPassword())) {
                throw new NegocioException("La nueva contraseña no puede ser igual a la anterior");
            }

            int filas = userRepository.restablecerContrasena(
                    user.getId(), huellaGuardada, passwordEncoder.encode(nuevaContrasena));
            if (filas == 0) {
                throw new NegocioException(CODIGO_INVALIDO);
            }
            fallosPorUsuario.remove(user.getId());
            return null;
        });
    }

    private String huellaCodigo(User user, String codigo) {
        // Incluye el correo: si cambia, los códigos enviados al anterior dejan de servir.
        return jwtService.huella("otp:" + user.getId() + ":" + user.getEmail(), codigo);
    }
}
