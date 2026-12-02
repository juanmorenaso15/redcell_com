package com.redcell.soat.repository;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.redcell.soat.entity.User;

/**
 * Las actualizaciones de intentos y códigos tocan solo sus columnas y se confirman por sí
 * mismas: así no pisan un cambio de contraseña o de estado hecho a la vez, y no se revierten
 * cuando la petición termina en error.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByUsername(String username);

    @Transactional
    @Modifying
    @Query("update User u set u.failedAttempts = :intentos, u.lockTime = :bloqueo where u.id = :id")
    int actualizarIntentos(
            @Param("id") Long id,
            @Param("intentos") Integer intentos,
            @Param("bloqueo") LocalDateTime bloqueo);

    @Transactional
    @Modifying
    @Query("update User u set u.resetToken = :huella, u.resetTokenExpiration = :expira where u.id = :id")
    int guardarCodigoRecuperacion(
            @Param("id") Long id,
            @Param("huella") String huella,
            @Param("expira") LocalDateTime expira);

    @Transactional
    @Modifying
    @Query("update User u set u.resetToken = null, u.resetTokenExpiration = null where u.id = :id")
    int borrarCodigoRecuperacion(@Param("id") Long id);

    /** Cambia la contraseña solo si el código sigue vigente y la cuenta activa (un único uso). */
    @Transactional
    @Modifying
    @Query("update User u set u.password = :password, u.resetToken = null, u.resetTokenExpiration = null, "
            + "u.failedAttempts = 0, u.lockTime = null "
            + "where u.id = :id and u.resetToken = :huella and u.estado = true")
    int restablecerContrasena(
            @Param("id") Long id,
            @Param("huella") String huella,
            @Param("password") String password);
}
