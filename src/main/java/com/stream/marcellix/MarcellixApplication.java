package com.stream.marcellix;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MarcellixApplication {

	public static void main(String[] args) {
		SpringApplication.run(MarcellixApplication.class, args);
	}

}
