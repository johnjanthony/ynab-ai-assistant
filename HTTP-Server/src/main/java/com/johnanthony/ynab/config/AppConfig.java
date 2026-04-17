package com.johnanthony.ynab.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class AppConfig {

    @Value("${ynab.personal-token}")
    private String ynabPersonalToken;

    @Value("${ynab.base-url}")
    private String ynabBaseUrl;

    @Bean
    public RestClient ynabRestClient(RestClient.Builder builder) {
        return builder
                .baseUrl(ynabBaseUrl)
                .defaultHeader("Authorization", "Bearer " + ynabPersonalToken)
                .defaultHeader("Accept", "application/json")
                .build();
    }
}
