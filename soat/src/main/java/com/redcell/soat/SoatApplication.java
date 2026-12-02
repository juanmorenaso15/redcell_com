package com.redcell.soat;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Sin UserDetailsService propio Spring crearía un usuario "user" con una contraseña escrita en el log.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling 
public class SoatApplication {

	public static void main(String[] args) {
		SpringApplication.run(SoatApplication.class, args);
	}

}