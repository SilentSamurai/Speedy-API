package com.github.silent.samurai.speedy;

import com.github.silent.samurai.speedy.controllers.SpeedyApiController;
import com.github.silent.samurai.speedy.docs.SpeedyOpenApiCustomizer;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import io.micrometer.observation.ObservationRegistry;
import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

@Setter
@Getter
@AutoConfiguration
@Configuration
@ConfigurationProperties(prefix = "speedy.api")
public class SpeedyApiAutoConfiguration {

    /// Request limits. Left {@code null} unless the property is set, in which case it takes
    /// precedence over the same limit on {@link ISpeedyConfiguration}.
    private DataSize maxRequestBodySize;
    private Integer maxQueryStringLength;
    private Integer maxFilterCount;

    @Bean
    @ConditionalOnBean(ISpeedyConfiguration.class)
    public SpeedyFactory speedyFactory(ISpeedyConfiguration speedyConfiguration,
                                       ObjectProvider<ObservationRegistry> observationRegistry)
            throws SpeedyHttpException {
        ISpeedyConfiguration configuration = new PropertyLimitedConfiguration(
                speedyConfiguration, maxRequestBodySize, maxQueryStringLength, maxFilterCount);
        return new SpeedyFactory(configuration, configuration.getMaxRequestBodySize(),
                new ObservedRequests(observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP)));
    }

    @Bean
    @ConditionalOnBean(SpeedyFactory.class)
    public SpeedyApiController speedyApiController(SpeedyFactory speedyFactory) {
        return new SpeedyApiController(speedyFactory);
    }

    @Bean
    @ConditionalOnBean(SpeedyFactory.class)
    public SpeedyOpenApiCustomizer speedyOpenApiCustomizer(SpeedyFactory speedyFactory) {
        return new SpeedyOpenApiCustomizer(speedyFactory);
    }

}
