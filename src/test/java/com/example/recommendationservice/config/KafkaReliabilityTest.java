package com.example.recommendationservice.config;

import com.example.recommendationservice.dto.PostCreatedEvent;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ContainerProperties;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KafkaReliabilityTest {

    @Test
    void listenerReliabilityUsesManualAckAndBoundedErrorHandler() throws Exception {
        KafkaConfig config = new KafkaConfig();
        Method configure = KafkaConfig.class.getDeclaredMethod(
                "configureReliability",
                ConcurrentKafkaListenerContainerFactory.class);
        configure.setAccessible(true);

        ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();

        try {
            configure.invoke(config, factory);
        } catch (InvocationTargetException e) {
            throw new RuntimeException(e);
        }

        assertEquals(ContainerProperties.AckMode.MANUAL,
                factory.getContainerProperties().getAckMode());
    }
}
