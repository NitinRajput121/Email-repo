package com.email.writer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfig {
//when your application needs to make an HTTP request to another server for third party api
    @Bean
    public WebClient webClient() {
        return WebClient.builder().build();
    }
}
