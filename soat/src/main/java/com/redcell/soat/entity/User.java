package com.redcell.soat.entity;

import java.time.LocalDateTime;

import org.hibernate.annotations.DynamicUpdate;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.ToString;

@Data
@Entity
@DynamicUpdate // cada UPDATE escribe solo las columnas modificadas
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false)
    private String email;

    @Column(unique = true, nullable = false)
    private String username;

    @JsonIgnore
    @ToString.Exclude
    @Column(nullable = false)
    private String password;

    private String rol;

    private Boolean estado = true;

    private Integer failedAttempts = 0;
    private LocalDateTime lockTime;

    private LocalDateTime fechaRegistro = LocalDateTime.now();

    @JsonIgnore
    @ToString.Exclude
    private String resetToken;

    private LocalDateTime resetTokenExpiration;
}
