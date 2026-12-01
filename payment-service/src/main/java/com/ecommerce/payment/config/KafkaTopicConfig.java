package com.ecommerce.payment.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    public static final String PAYMENT_SUCCEEDED_TOPIC = "payment-succeeded";
    public static final String PAYMENT_FAILED_TOPIC = "payment-failed";

    @Bean
    public NewTopic paymentSucceededTopic() {
        return TopicBuilder.name(PAYMENT_SUCCEEDED_TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }

    @Bean
    public NewTopic paymentFailedTopic() {
        return TopicBuilder.name(PAYMENT_FAILED_TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
