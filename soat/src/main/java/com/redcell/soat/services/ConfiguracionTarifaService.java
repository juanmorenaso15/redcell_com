package com.redcell.soat.services;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.redcell.soat.dto.ConfiguracionTarifaDTO;
import com.redcell.soat.entity.ConfiguracionTarifa;
import com.redcell.soat.exception.NegocioException;
import com.redcell.soat.repository.ConfiguracionTarifaRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ConfiguracionTarifaService {

    private final ConfiguracionTarifaRepository repository;

    public List<ConfiguracionTarifa> obtenerTodas() {
        return repository.findAll();
    }

    public ConfiguracionTarifa obtenerPorId(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new NegocioException("Tarifa no encontrada"));
    }

    @Transactional
    public ConfiguracionTarifa crear(ConfiguracionTarifaDTO datos) {
        if (datos.getNombre() == null || datos.getNombre().isBlank() || datos.getValor() == null) {
            throw new NegocioException("El nombre y el valor de la tarifa son obligatorios");
        }
        ConfiguracionTarifa tarifa = new ConfiguracionTarifa();
        tarifa.setNombre(datos.getNombre().trim());
        tarifa.setValor(datos.getValor());
        tarifa.setActivo(Boolean.TRUE.equals(datos.getActivo()));
        if (tarifa.getActivo()) {
            desactivarTodas();
        }
        return repository.save(tarifa);
    }

    @Transactional
    public ConfiguracionTarifa actualizar(Long id, ConfiguracionTarifaDTO datosNuevos) {
        ConfiguracionTarifa tarifa = obtenerPorId(id);

        if (datosNuevos.getNombre() != null && !datosNuevos.getNombre().isBlank()) {
            tarifa.setNombre(datosNuevos.getNombre().trim());
        }
        if (datosNuevos.getValor() != null) tarifa.setValor(datosNuevos.getValor());
        
        if (datosNuevos.getActivo() != null) {
            if (Boolean.TRUE.equals(datosNuevos.getActivo())) {
                desactivarTodas();
            }
            tarifa.setActivo(datosNuevos.getActivo());
        }

        return repository.save(tarifa);
    }

    @Transactional
    public void eliminar(Long id) {
        ConfiguracionTarifa tarifa = obtenerPorId(id);
        repository.delete(tarifa);
    }

    private void desactivarTodas() {
        List<ConfiguracionTarifa> todas = repository.findAll();
        for (ConfiguracionTarifa t : todas) {
            if (Boolean.TRUE.equals(t.getActivo())) {
                t.setActivo(false);
                repository.save(t);
            }
        }
    }
}