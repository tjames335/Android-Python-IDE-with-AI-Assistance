package com.pypocket.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(ApiSettings.class)
public class PyPocketApi {
    public static void main(String[] args) { SpringApplication.run(PyPocketApi.class, args); }
}
