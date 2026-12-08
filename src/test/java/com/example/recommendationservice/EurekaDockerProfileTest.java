package com.example.recommendationservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EurekaDockerProfileTest {

    @Test
    void dockerProfileRegistersWithEureka() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load(
                "application-docker",
                new ClassPathResource("application-docker.yml"));

        assertThat(sources).hasSize(1);
        PropertySource<?> source = sources.get(0);

        assertThat(source.getProperty("eureka.client.enabled")).isEqualTo(true);
        assertThat(source.getProperty("eureka.client.register-with-eureka")).isEqualTo(true);
        assertThat(source.getProperty("eureka.client.fetch-registry")).isEqualTo(true);
        assertThat(source.getProperty("eureka.client.service-url.defaultZone"))
                .isEqualTo("${EUREKA_SERVER_URL:http://eureka-server:8761/eureka/}");
    }
}
