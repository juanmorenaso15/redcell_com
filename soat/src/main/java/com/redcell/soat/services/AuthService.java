package com.redcell.soat.services;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.redcell.soat.dto.ActualizarPerfilDTO;
import com.redcell.soat.dto.PerfilResponseDTO;
import com.redcell.soat.dto.RegisterRequestDTO;
import com.redcell.soat.entity.User;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.security.CandadosPorClave;
import com.redcell.soat.security.Correos;
import com.redcell.soat.security.LimitadorSolicitudes;
import com.redcell.soat.security.Roles;

@Service
public class AuthService {

    private static final int MAX_INTENTOS = 3;
    private static final long BLOQUEO_BASE_SEGUNDOS = 60L;
    /** Corto a propósito: un tercero que conozca el correo no debe poder mantener bloqueada la cuenta. */
    private static final long BLOQUEO_MAXIMO_SEGUNDOS = 120L;
    /** Pasado este tiempo desde el último bloqueo, la cuenta vuelve a tener todos sus intentos. */
    private static final Duration OLVIDO_INTENTOS = Duration.ofHours(1);
    private static final int MAX_CUENTAS_FICTICIAS = 10_000;
    private static final String CREDENCIALES_INCORRECTAS = "Credenciales incorrectas";
    private static final Long ID_INEXISTENTE = -1L;

    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final LimitadorSolicitudes limitador;
    private final CandadosPorClave candados;

    /** Hash contra el que se compara cuando el correo no existe, para tardar lo mismo. */
    private final String hashFicticio;

    /**
     * Contadores de los correos que no existen. Reciben el mismo bloqueo que una cuenta real
     * para que la respuesta no revele qué correos están registrados.
     */
    private final Map<String, User> cuentasFicticias = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, User> eldest) {
                    return size() > MAX_CUENTAS_FICTICIAS;
                }
            });

    public AuthService(
            UserRepository userRepository,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            LimitadorSolicitudes limitador,
            CandadosPorClave candados) {
        this.userRepository = userRepository;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.limitador = limitador;
        this.candados = candados;
        this.hashFicticio = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    // Sin @Transactional a propósito: cada contador se confirma aunque el login falle.
    public String login(String email, String password) {
        String correo = Correos.normalizar(email);
        return candados.ejecutar(correo, () -> autenticar(correo, password));
    }

    private String autenticar(String correo, String password) {
        User real = userRepository.findByEmail(correo).orElse(null);
        User cuenta = real != null ? real : cuentaFicticia(correo);

        LocalDateTime ahora = LocalDateTime.now();
        int intentos = cuenta.getFailedAttempts() != null ? cuenta.getFailedAttempts() : 0;
        LocalDateTime bloqueadaDesde = cuenta.getLockTime();

        if (intentos >= MAX_INTENTOS && bloqueadaDesde != null) {
            long restantes = Duration
                    .between(ahora, bloqueadaDesde.plus(duracionBloqueo(intentos)))
                    .getSeconds();
            if (restantes > 0) {
                throw new NegocioException(
                        "Cuenta bloqueada temporalmente. Intente en " + restantes + " segundos");
            }
            if (bloqueadaDesde.plus(OLVIDO_INTENTOS).isBefore(ahora)) {
                intentos = 0;
            }
        }

        if (!passwordEncoder.matches(password, cuenta.getPassword())) {
            int nuevosIntentos = intentos + 1;
            guardarIntentos(real, cuenta, nuevosIntentos, nuevosIntentos >= MAX_INTENTOS ? ahora : null);
            throw new NegocioException(CREDENCIALES_INCORRECTAS);
        }
        if (real == null) {
            throw new NegocioException(CREDENCIALES_INCORRECTAS);
        }

        // El estado y el rol se informan solo a quien ya demostró conocer la contraseña.
        if (!Boolean.TRUE.equals(real.getEstado())) {
            throw new NegocioException("Usuario inactivo o suspendido");
        }
        if (Roles.normalizar(real.getRol()).isEmpty()) {
            throw new NegocioException("Tu cuenta no tiene un rol válido. Contacta al administrador.");
        }

        if (intentos != 0 || bloqueadaDesde != null || real.getFailedAttempts() == null) {
            guardarIntentos(real, cuenta, 0, null);
        }
        return jwtService.generateToken(real);
    }

    private Duration duracionBloqueo(int intentos) {
        int escalon = Math.min(Math.max(intentos - MAX_INTENTOS, 0), 10);
        return Duration.ofSeconds(Math.min(BLOQUEO_BASE_SEGUNDOS << escalon, BLOQUEO_MAXIMO_SEGUNDOS));
    }

    private User cuentaFicticia(String correo) {
        return cuentasFicticias.computeIfAbsent(correo, c -> {
            User ficticia = new User();
            ficticia.setPassword(hashFicticio);
            return ficticia;
        });
    }

    private void guardarIntentos(User real, User cuenta, int intentos, LocalDateTime bloqueo) {
        if (real != null) {
            userRepository.actualizarIntentos(real.getId(), intentos, bloqueo);
        } else {
            cuenta.setFailedAttempts(intentos);
            cuenta.setLockTime(bloqueo);
            // Misma consulta que una cuenta real (sin filas afectadas) para no delatarla por el tiempo.
            userRepository.actualizarIntentos(ID_INEXISTENTE, intentos, bloqueo);
        }
    }

    @Transactional
    public void register(RegisterRequestDTO request) {
        String emailLimpio = Correos.normalizar(request.getEmail());
        String usernameLimpio = request.getUsername().trim();
        String rolLimpio = request.getRol().trim().toUpperCase();

        if (userRepository.existsByEmail(emailLimpio) || userRepository.existsByUsername(usernameLimpio)) {
            throw new NegocioException("El email o nombre de usuario ya está en uso");
        }

        User user = new User();
        user.setEmail(emailLimpio);
        user.setUsername(usernameLimpio);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setRol(rolLimpio);
        user.setEstado(true);
        user.setFailedAttempts(0);
        user.setLockTime(null);

        userRepository.save(user);
    }

    public List<PerfilResponseDTO> listarUsuarios() {
        return userRepository.findAll().stream()
                .sorted(Comparator.comparing(User::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::aPerfil)
                .toList();
    }

    public PerfilResponseDTO obtenerPerfil(String emailActual) {
        return aPerfil(buscarUsuarioActual(emailActual));
    }

    @Transactional
    public PerfilResponseDTO actualizarPerfil(String emailActual, ActualizarPerfilDTO dto) {
        User user = buscarUsuarioActual(emailActual);

        if (dto.getUsername() != null && !dto.getUsername().isBlank()) {
            String nuevoUser = dto.getUsername().trim();
            if (!nuevoUser.equals(user.getUsername()) && userRepository.existsByUsername(nuevoUser)) {
                throw new NegocioException("Ese nombre de usuario ya está en uso");
            }
            user.setUsername(nuevoUser);
        }

        if (dto.getEmail() != null && !dto.getEmail().isBlank()) {
            String nuevoEmail = Correos.normalizar(dto.getEmail());
            if (!nuevoEmail.equalsIgnoreCase(user.getEmail())) {
                // El correo permite recuperar la cuenta: cambiarlo exige volver a autenticarse.
                confirmarContrasenaActual(user, dto.getCurrentPassword());
                if (userRepository.existsByEmail(nuevoEmail)) {
                    throw new NegocioException("Ese correo electrónico ya está registrado");
                }
                user.setEmail(nuevoEmail);
                user.setResetToken(null);
                user.setResetTokenExpiration(null);
            }
        }

        return aPerfil(userRepository.save(user));
    }

    private void confirmarContrasenaActual(User user, String contrasenaActual) {
        if (contrasenaActual == null || contrasenaActual.isEmpty()) {
            throw new NegocioException("Para cambiar el correo debes ingresar tu contraseña actual");
        }
        limitador.exigir("reautenticar:" + user.getId(), 5, Duration.ofMinutes(15));
        if (!passwordEncoder.matches(contrasenaActual, user.getPassword())) {
            throw new NegocioException("La contraseña actual no es correcta");
        }
    }

    @Transactional
    public PerfilResponseDTO cambiarEstadoUsuario(Long id, boolean activo, String principalActual) {
        User target = userRepository.findById(id)
                .orElseThrow(() -> new NegocioException("Usuario no encontrado"));

        User actor = buscarUsuarioActual(principalActual);
        if (!activo && actor.getId().equals(target.getId())) {
            throw new NegocioException("No puedes desactivar tu propia cuenta");
        }

        target.setEstado(activo);
        if (activo) {
            target.setFailedAttempts(0);
            target.setLockTime(null);
        } else {
            target.setResetToken(null);
            target.setResetTokenExpiration(null);
        }

        return aPerfil(userRepository.save(target));
    }

    /** El principal es el correo que el filtro JWT leyó de la base en esta misma petición. */
    private User buscarUsuarioActual(String principal) {
        return userRepository.findByEmail(principal)
                .orElseThrow(() -> new NegocioException("Usuario no encontrado"));
    }

    private PerfilResponseDTO aPerfil(User u) {
        return new PerfilResponseDTO(
                u.getId(), u.getEmail(), u.getUsername(), u.getRol(), Boolean.TRUE.equals(u.getEstado()));
    }
}
