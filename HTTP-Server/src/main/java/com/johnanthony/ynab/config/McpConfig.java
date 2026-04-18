package com.johnanthony.ynab.config;

import com.johnanthony.ynab.tools.YnabToolBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.ai.tool.ToolCallbackProvider;

import java.util.List;

@Configuration
public class McpConfig {

    @Bean
    public ToolCallbackProvider ynabToolProvider(List<YnabToolBean> toolBeans) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(toolBeans.toArray())
                .build();
    }
}
