package com.ecommerce.order.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfig {

    @Bean("inventoryRestClientBean")
    public RestClient inventoryRestClientBean(
            @Value("${inventory.service.url:http://localhost:8081}") String inventoryServiceUrl) {
        return RestClient.builder()
                .baseUrl(inventoryServiceUrl)
                .build();
    }

    @Bean("paymentRestClientBean")
    public RestClient paymentRestClientBean(
            @Value("${payment.service.url:http://localhost:8084}") String paymentServiceUrl) {
        return RestClient.builder()
                .baseUrl(paymentServiceUrl)
                .build();
    }
}
