package com.hookflow.messaging.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(HookflowKafkaProperties.class)
public class MessagingConfiguration {
}
