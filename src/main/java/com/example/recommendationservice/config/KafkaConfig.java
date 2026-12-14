package com.example.recommendationservice.config;

import com.example.recommendationservice.dto.PostActionEvent;
import com.example.recommendationservice.dto.PostCreatedEvent;
import com.example.recommendationservice.dto.TrainingCreatedEvent;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.HashMap;
import java.util.Map;

@EnableKafka
@Configuration
public class KafkaConfig {

    private static final long RETRY_INTERVAL_MS = 1_000L;
    private static final long MAX_RETRIES = 3L;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id}")
    private String groupId;

    @Bean
    @Profile("!test")
    public NewTopic postCreatedTopic() {
        return TopicBuilder.name("post-created").partitions(3).replicas(1).build();
    }

    @Bean
    @Profile("!test")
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
    public ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> postCreatedKafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, PostCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(postCreatedConsumerFactory());
        configureReliability(factory);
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
    public ConcurrentKafkaListenerContainerFactory<String, PostActionEvent> postActionKafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, PostActionEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(postActionConsumerFactory());
        configureReliability(factory);
        return factory;
    }

    @Bean
    public ConsumerFactory<String, TrainingCreatedEvent> trainingCreatedConsumerFactory() {
        return new DefaultKafkaConsumerFactory<>(consumerProps(), new StringDeserializer(),
                new ErrorHandlingDeserializer<>(new JsonDeserializer<>(TrainingCreatedEvent.class, false)));
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, TrainingCreatedEvent> trainingCreatedKafkaListenerContainerFactory() {
        ConcurrentKafkaListenerContainerFactory<String, TrainingCreatedEvent> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(trainingCreatedConsumerFactory());
        configureReliability(factory);
        return factory;
    }

    static FixedBackOff reliabilityBackOff() {
        return new FixedBackOff(RETRY_INTERVAL_MS, MAX_RETRIES);
    }

    static DefaultErrorHandler reliabilityErrorHandler() {
        return new DefaultErrorHandler(reliabilityBackOff());
    }

    <K, V> void configureReliability(ConcurrentKafkaListenerContainerFactory<K, V> factory) {
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.MANUAL);
        factory.setCommonErrorHandler(reliabilityErrorHandler());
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
