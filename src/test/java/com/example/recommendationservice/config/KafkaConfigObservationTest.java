package com.example.recommendationservice.config;

import com.example.recommendationservice.dto.PostActionEvent;
import com.example.recommendationservice.dto.PostCreatedEvent;
import com.example.recommendationservice.dto.TrainingCreatedEvent;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KafkaConfigObservationTest {

    private final KafkaConfig kafkaConfig = new KafkaConfig();
    private final ObservationRegistry observationRegistry = ObservationRegistry.create();

    @BeforeEach
    void setKafkaProperties() {
        ReflectionTestUtils.setField(kafkaConfig, "bootstrapServers", "localhost:9092");
        ReflectionTestUtils.setField(kafkaConfig, "groupId", "test-group");
    }

    @Test
    void postCreatedListenerUsesTracingObservationRegistry() {
        assertObservationEnabled(kafkaConfig.postCreatedKafkaListenerContainerFactory(observationRegistry));
    }

    @Test
    void postActionListenerUsesTracingObservationRegistry() {
        assertObservationEnabled(kafkaConfig.postActionKafkaListenerContainerFactory(observationRegistry));
    }

    @Test
    void trainingCreatedListenerUsesTracingObservationRegistry() {
        assertObservationEnabled(kafkaConfig.trainingCreatedKafkaListenerContainerFactory(observationRegistry));
    }

    private void assertObservationEnabled(
            ConcurrentKafkaListenerContainerFactory<?, ?> factory) {
        ContainerProperties properties = factory.getContainerProperties();
        assertTrue(properties.isObservationEnabled());
        assertSame(observationRegistry, properties.getObservationRegistry());
    }
}
