package com.johnanthony.ynab.config;

import com.johnanthony.ynab.tools.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.ai.tool.ToolCallbackProvider;

@Configuration
public class McpConfig {

    @Bean
    public ToolCallbackProvider ynabToolProvider(
            BudgetTools budgetTools,
            ForensicsTools forensicsTools,
            ForecastTools forecastTools,
            ExportTools exportTools,
            CacheTools cacheTools) {
        
        return MethodToolCallbackProvider.builder()
                .toolObjects(budgetTools, forensicsTools, forecastTools, exportTools, cacheTools)
                .build();
    }
}
