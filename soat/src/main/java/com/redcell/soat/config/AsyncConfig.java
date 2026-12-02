package com.redcell.soat.config;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean(name = "notificacionesExecutor")
    public Executor notificacionesExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("soat-notif-");
        // Con la cola llena se envía en el hilo que llama, en vez de perder el recordatorio.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }

    /** Un solo hilo: los WhatsApp salen de uno en uno, con pausa entre ellos. */
    @Bean(name = "whatsappExecutor")
    public Executor whatsappExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("soat-whatsapp-");
        executor.initialize();
        return executor;
    }

    /** Aparte de los recordatorios, para que un envío masivo no retrase los códigos de recuperación. */
    @Bean(name = "correoSeguridadExecutor")
    public Executor correoSeguridadExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("soat-seguridad-");
        executor.setRejectedExecutionHandler(
                (tarea, pool) -> log.error("Cola de correos de seguridad llena: se descartó una solicitud"));
        executor.initialize();
        return executor;
    }
}
