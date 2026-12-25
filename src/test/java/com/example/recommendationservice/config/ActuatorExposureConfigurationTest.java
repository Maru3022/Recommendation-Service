package com.example.recommendationservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.io.IOException;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ActuatorExposureConfigurationTest {

    @Test
    void defaultConfigurationExposesOnlyHealthAndPrometheusWithoutHealthDetails() throws IOException {
        var properties = PropertiesLoaderUtils.loadProperties(
                new ClassPathResource("application.properties"));

        assertRestrictedActuatorExposure(properties);
    }

    @Test
    void productionConfigurationExposesOnlyHealthAndPrometheusWithoutHealthDetails() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application-prod.yml"));
        yaml.afterPropertiesSet();

        assertRestrictedActuatorExposure(yaml.getObject());
    }

    private void assertRestrictedActuatorExposure(Properties properties) {
        assertThat(properties.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,prometheus");
        assertThat(properties.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("never");
        assertThat(properties.getProperty("management.endpoint.health.show-components"))
                .isEqualTo("never");

        Set<String> exposedEndpoints = Set.of(
                properties.getProperty("management.endpoints.web.exposure.include").split(","));
        assertThat(exposedEndpoints).containsExactlyInAnyOrder("health", "prometheus")
                .doesNotContain("heapdump", "threaddump", "metrics", "info");
    }
}
