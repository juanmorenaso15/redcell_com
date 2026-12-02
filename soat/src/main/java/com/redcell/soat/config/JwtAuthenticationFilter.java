package com.redcell.soat.config;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.redcell.soat.entity.User;
import com.redcell.soat.repository.UserRepository;
import com.redcell.soat.security.Roles;
import com.redcell.soat.services.JwtService;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        final String authHeader = request.getHeader("Authorization");

        if (authHeader != null && authHeader.startsWith("Bearer ")
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            jwtService.leerClaims(authHeader.substring(7).trim())
                    .ifPresent(claims -> autenticar(claims, request));
        }

        filterChain.doFilter(request, response);
    }

    /**
     * El estado, el rol y la contraseña se comprueban contra la base en cada petición; el rol
     * que viaja en el token nunca concede permisos. Un fallo de la base no se disfraza de 401.
     */
    private void autenticar(Claims claims, HttpServletRequest request) {
        if (!(claims.get("userId") instanceof Number userId)) {
            return;
        }
        User user = userRepository.findById(userId.longValue()).orElse(null);
        if (user == null
                || !Boolean.TRUE.equals(user.getEstado())
                || !jwtService.correspondeACredencialVigente(claims, user)) {
            return;
        }
        Roles.normalizar(user.getRol()).ifPresent(rol -> {
            UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                    user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)));
            authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authToken);
        });
    }
}
