package com.github.silent.samurai.speedy;

import com.github.silent.samurai.speedy.dialects.SpeedyDialect;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModelProcessor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/// Each request limit can be set on the {@link ISpeedyConfiguration} or as a `speedy.api.*`
/// property. A property that is set wins; one that is not must leave the configuration's value alone.
class SpeedyApiLimitPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, SpeedyApiAutoConfiguration.class))
            .withBean(ISpeedyConfiguration.class, SpeedyApiLimitPropertiesTest::configurationWithOwnLimits);

    @Test
    void withoutPropertiesTheConfigurationsLimitsApply() {
        runner.run(context -> assertLimits(context.getBean(SpeedyFactory.class), 5_000L, 300, 7));
    }

    @Test
    void propertiesOverrideTheConfigurationsLimits() {
        runner.withPropertyValues(
                "speedy.api.max-request-body-size=2KB",
                "speedy.api.max-query-string-length=50",
                "speedy.api.max-filter-count=3"
        ).run(context -> assertLimits(context.getBean(SpeedyFactory.class), 2_048L, 50, 3));
    }

    @Test
    void aSinglePropertyLeavesTheOtherLimitsAlone() {
        runner.withPropertyValues("speedy.api.max-filter-count=3")
                .run(context -> assertLimits(context.getBean(SpeedyFactory.class), 5_000L, 300, 3));
    }

    /// The wrapper that lays the properties over the configuration must pass everything else through,
    /// default methods included: one that is not forwarded silently answers with the interface's
    /// default instead of the application's choice.
    @Test
    void everythingThatIsNotALimitIsForwarded() throws Exception {
        for (Method method : ISpeedyConfiguration.class.getMethods()) {
            ISpeedyConfiguration application = mock(ISpeedyConfiguration.class);
            Object[] arguments = new Object[method.getParameterCount()];

            method.invoke(new PropertyLimitedConfiguration(application, null, null, null), arguments);

            assertThat(mockingDetails(application).getInvocations())
                    .as("calls made for %s", method.getName())
                    .extracting(invocation -> invocation.getMethod().getName())
                    .containsExactly(method.getName());
        }
    }

    private static void assertLimits(SpeedyFactory factory, long bodySize, int queryStringLength, int filterCount) {
        assertThat(factory.getMaxRequestBodySize()).isEqualTo(bodySize);
        assertThat(factory.getConfiguration().getMaxQueryStringLength()).isEqualTo(queryStringLength);
        assertThat(factory.getConfiguration().getMaxFilterCount()).isEqualTo(filterCount);
    }

    private static ISpeedyConfiguration configurationWithOwnLimits() {
        MetaModel model = mock(MetaModel.class);
        when(model.getAllEntityMetadata()).thenReturn(List.of());
        MetaModelProcessor processor = mock(MetaModelProcessor.class);
        when(processor.getMetaModel()).thenReturn(model);
        ISpeedyConfiguration configuration = mock(ISpeedyConfiguration.class);
        when(configuration.metaModelProcessor()).thenReturn(processor);
        when(configuration.getDialect()).thenReturn(SpeedyDialect.H2);
        when(configuration.getMaxRequestBodySize()).thenReturn(5_000L);
        when(configuration.getMaxQueryStringLength()).thenReturn(300);
        when(configuration.getMaxFilterCount()).thenReturn(7);
        return configuration;
    }
}
