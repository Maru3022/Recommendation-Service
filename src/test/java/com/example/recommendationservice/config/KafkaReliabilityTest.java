package com.example.recommendationservice.config;

import com.example.recommendationservice.dto.PostCreatedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class KafkaReliabilityTest {

    @Test
    void listenerReliabilityUsesManualAckAndThreeBoundedRetries() {
        KafkaConfig config = new KafkaConfig();
        ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();

        config.configureReliability(factory);

        assertEquals(ContainerProperties.AckMode.MANUAL,
                factory.getContainerProperties().getAckMode());
        assertInstanceOf(DefaultErrorHandler.class, KafkaConfig.reliabilityErrorHandler());
        assertEquals(1_000L, KafkaConfig.reliabilityBackOff().getInterval());
        assertEquals(3L, KafkaConfig.reliabilityBackOff().getMaxAttempts());
    }
}
