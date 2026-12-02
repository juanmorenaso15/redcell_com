package com.redcell.soat.config;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.fasterxml.jackson.core.StreamReadConstraints;

@Configuration
public class JsonConfig {

    /**
     * Ningún cuerpo JSON de la API necesita ser grande. Por defecto Jackson admite cadenas de
     * millones de caracteres, incluso en los endpoints públicos.
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer limitesDeLectura() {
        return builder -> builder.postConfigurer(mapper -> mapper.getFactory().setStreamReadConstraints(
                StreamReadConstraints.builder()
                        .maxStringLength(100_000)
                        .maxDocumentLength(1_000_000)
                        .build()));
    }
}
