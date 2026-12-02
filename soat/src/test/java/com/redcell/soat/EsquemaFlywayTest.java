package com.redcell.soat;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Flyway crea el esquema y Hibernate lo valida contra las entidades. */
@SpringBootTest(properties = {
        "spring.datasource.url=${test.db.url:jdbc:h2:mem:esquema;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${test.db.user:sa}",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=${test.db.driver:org.h2.Driver}",
        "jwt.secret=0123456789012345678901234567890123456789",
        "soat.recordatorios.cron=-", "soat.limpieza.cron=-" })
class EsquemaFlywayTest {

    @Autowired JdbcTemplate jdbc;

    @Test
    void flywayCreaElEsquemaYHibernateLoValida() {
        // Si el contexto arrancó, Flyway aplicó las migraciones y Hibernate validó que las entidades
        // coinciden con las tablas. Se comprueban además las tablas principales.
        for (String tabla : new String[] { "users", "polizas", "configuracion_tarifas", "historial_recordatorios_soat" }) {
            assertThat(jdbc.queryForObject("select count(*) from " + tabla, Integer.class)).isZero();
        }
    }
}
