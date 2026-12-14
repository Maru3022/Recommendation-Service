package com.example.recommendationservice.config;

import com.example.recommendationservice.dto.PostActionEvent;
import com.example.recommendationservice.dto.PostCreatedEvent;
import com.example.recommendationservice.dto.TrainingCreatedEvent;
import io.micrometer.observation.ObservationRegistry;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;

import java.util.HashMap;
import java.util.Map;

@EnableKafka
@Configuration
public class KafkaConfig {

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id}")
    private String groupId;

    @Bean
    public NewTopic postCreatedTopic() {
        return TopicBuilder.name("post-created").partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic postActionsTopic() {
        return TopicBuilder.name("post-actions").partitions(3).replicas(1).build();
    }

    @Bean
    public ConsumerFactory<String, PostCreatedEvent> postCreatedConsumerFactory() {
        return new DefaultKafkaConsumerFactory<>(
                consumerProps(),
                new StringDeserializer(),
                new ErrorHandlingDeserializer<>(new JsonDeserializer<>(PostCreatedEvent.class, false))
        );
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> postCreatedKafkaListenerContainerFactory(
            ObservationRegistry observationRegistry) {
        ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(postCreatedConsumerFactory());
        configureObservation(factory, observationRegistry);
        return factory;
    }

    @Bean
    public ConsumerFactory<String, PostActionEvent> postActionConsumerFactory() {
        return new DefaultKafkaConsumerFactory<>(
                consumerProps(),
                new StringDeserializer(),
                new ErrorHandlingDeserializer<>(new JsonDeserializer<>(PostActionEvent.class, false))
        );
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, PostActionEvent> postActionKafkaListenerContainerFactory(
            ObservationRegistry observationRegistry) {
        ConcurrentKafkaListenerContainerFactory<String, PostActionEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(postActionConsumerFactory());
        configureObservation(factory, observationRegistry);
        return factory;
    }

    @Bean
    public ConsumerFactory<String, TrainingCreatedEvent> trainingCreatedConsumerFactory() {
        return new DefaultKafkaConsumerFactory<>(consumerProps(), new StringDeserializer(),
                new ErrorHandlingDeserializer<>(new JsonDeserializer<>(TrainingCreatedEvent.class, false)));
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, TrainingCreatedEvent> trainingCreatedKafkaListenerContainerFactory(
            ObservationRegistry observationRegistry) {
        ConcurrentKafkaListenerContainerFactory<String, TrainingCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(trainingCreatedConsumerFactory());
        configureObservation(factory, observationRegistry);
        return factory;
    }

    private void configureObservation(
            ConcurrentKafkaListenerContainerFactory<?, ?> factory,
            ObservationRegistry observationRegistry) {
        ContainerProperties properties = factory.getContainerProperties();
        properties.setObservationEnabled(true);
        properties.setObservationRegistry(observationRegistry);
    }

    private Map<String, Object> consumerProps() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 100);
        return props;
    }
}
