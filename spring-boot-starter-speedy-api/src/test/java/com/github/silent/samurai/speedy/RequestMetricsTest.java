package com.github.silent.samurai.speedy;

import com.github.silent.samurai.speedy.dialects.SpeedyDialect;
import com.github.silent.samurai.speedy.enums.ColumnType;
import com.github.silent.samurai.speedy.exceptions.SpeedyHttpException;
import com.github.silent.samurai.speedy.interfaces.ISpeedyConfiguration;
import com.github.silent.samurai.speedy.interfaces.ISpeedyRegistry;
import com.github.silent.samurai.speedy.interfaces.SpeedyRequestListener;
import com.github.silent.samurai.speedy.interfaces.backend.SpeedyBackend;
import com.github.silent.samurai.speedy.metadata.EntityBuilder;
import com.github.silent.samurai.speedy.metadata.MetaModelBuilder;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModel;
import com.github.silent.samurai.speedy.interfaces.metadata.MetaModelProcessor;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/// The auto-configured {@link SpeedyFactory} reports each request to the application's
/// {@link ObservationRegistry}, which is what turns it into a metric. The application here has one
/// entity, `Product`, and grants nobody anything.
class RequestMetricsTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ObservationRegistry observations = ObservationRegistry.create();
    private final Configuration configuration = new Configuration();
    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, SpeedyApiAutoConfiguration.class))
            .withBean(ISpeedyConfiguration.class, () -> configuration);

    @BeforeEach
    void meterObservations() {
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
    }

    /// A scope left open would become the parent of whatever the thread handles next.
    @AfterEach
    void nothingIsLeftRunning() {
        assertThat(observations.getCurrentObservation()).isNull();
        assertThat(meters.find("speedy.requests.active").longTaskTimers())
                .allSatisfy(timer -> assertThat(timer.activeTasks()).isZero());
    }

    @Test
    void anAnsweredRequestIsCountedAndTimed() {
        withMetrics(speedy -> {
            assertThat(send(speedy, "GET", "/$metadata").getStatus()).isEqualTo(200);
            assertThat(send(speedy, "GET", "/$metadata").getStatus()).isEqualTo(200);
        });

        Timer timer = onlyTimer();
        assertThat(timer.count()).isEqualTo(2);
        assertThat(timer.totalTime(TimeUnit.NANOSECONDS)).isPositive();
        assertThat(labels(timer)).containsExactly("entity=none", "error=none", "operation=metadata", "status=200");
    }

    @Test
    void aRefusedRequestIsCountedButIsNoError() {
        withMetrics(speedy -> assertThat(send(speedy, "GET", "/Product").getStatus()).isEqualTo(403));

        assertThat(labels(onlyTimer())).containsExactly("entity=Product", "error=none", "operation=get", "status=403");
    }

    /// Refused while the URL is still being read, before Speedy has settled on an entity and operation.
    @Test
    void aRequestWithAWrongUrlStillCountsForItsEntity() {
        withMetrics(speedy -> assertThat(send(speedy, "GET", "/Product?nmae=x").getStatus()).isEqualTo(400));

        assertThat(labels(onlyTimer())).containsExactly("entity=Product", "error=none", "operation=get", "status=400");
    }

    /// Otherwise anybody could fill the monitoring system by calling made-up URLs.
    @Test
    void madeUpUrlsShareOneSeries() {
        withMetrics(speedy -> {
            for (int i = 0; i < 5; i++) {
                assertThat(send(speedy, "GET", "/Made-up-" + i).getStatus()).isEqualTo(400);
                assertThat(send(speedy, "GET", "/Made-up-" + i + "?a" + i + "=" + i).getStatus()).isEqualTo(400);
            }
        });

        assertThat(onlyTimer().count()).isEqualTo(10);
        assertThat(labels(onlyTimer())).containsExactly("entity=none", "error=none", "operation=get", "status=400");
    }

    @Test
    void aFailedRequestNamesItsException() {
        configuration.duringRequest = () -> {
            throw new IllegalStateException("no database for this tenant");
        };

        withMetrics(speedy -> assertThat(send(speedy, "DELETE", "/Product/$delete").getStatus()).isEqualTo(500));

        assertThat(labels(onlyTimer()))
                .containsExactly("entity=Product", "error=IllegalStateException", "operation=delete", "status=500");
    }

    /// Speedy does not answer an Error, the servlet container does. Until then the response says 200.
    @Test
    void anErrorCountsAsA500() {
        configuration.duringRequest = () -> {
            throw new StackOverflowError();
        };

        withMetrics(speedy -> assertThatThrownBy(() -> send(speedy, "GET", "/Product"))
                .isInstanceOf(StackOverflowError.class));

        assertThat(labels(onlyTimer()))
                .containsExactly("entity=Product", "error=StackOverflowError", "operation=get", "status=500");
    }

    @Test
    void aRunningRequestIsVisible() {
        configuration.duringRequest = () -> {
            Meter running = meters.get("speedy.requests.active").longTaskTimer();
            assertThat(meters.get("speedy.requests.active").longTaskTimer().activeTasks()).isEqualTo(1);
            assertThat(labels(running)).containsExactly("entity=Product", "operation=query");
            // what the request does in turn, such as a database call, belongs to it in a trace
            assertThat(observations.getCurrentObservation().getContext().getContextualName())
                    .isEqualTo("speedy query Product");
        };

        withMetrics(speedy -> assertThat(send(speedy, "POST", "/Product/$query").getStatus()).isEqualTo(403));

        assertThat(onlyTimer().count()).isEqualTo(1);
    }

    @Test
    void anApplicationWithoutMetricsWorksAsBefore() {
        application.run(context -> {
            SpeedyFactory speedy = context.getBean(SpeedyFactory.class);
            assertThat(send(speedy, "GET", "/$metadata").getStatus()).isEqualTo(200);
            assertThat(send(speedy, "GET", "/Product").getStatus()).isEqualTo(403);
        });

        assertThat(meters.getMeters()).isEmpty();
    }

    @Test
    void aBrokenListenerDoesNotBreakTheRequest() throws Exception {
        SpeedyRequestListener failsAtTheStart = (entity, operation) -> {
            throw new IllegalStateException("start");
        };
        SpeedyRequestListener failsAtTheEnd = (entity, operation) -> (status, failure) -> {
            throw new IllegalStateException("end");
        };

        for (SpeedyRequestListener broken : List.of(failsAtTheStart, failsAtTheEnd)) {
            SpeedyFactory speedy = new SpeedyFactory(configuration, 1_000, broken);
            assertThat(send(speedy, "GET", "/$metadata").getStatus()).isEqualTo(200);
            assertThat(send(speedy, "GET", "/Product").getStatus()).isEqualTo(403);
        }
    }

    private void withMetrics(Requests requests) {
        application.withBean(ObservationRegistry.class, () -> observations)
                .run(context -> requests.sendTo(context.getBean(SpeedyFactory.class)));
    }

    private static MockHttpServletResponse send(SpeedyFactory speedy, String method, String uri) throws IOException {
        int query = uri.indexOf('?');
        MockHttpServletRequest request = new MockHttpServletRequest(
                method, "/speedy/v1" + (query < 0 ? uri : uri.substring(0, query)));
        if (query >= 0) {
            request.setQueryString(uri.substring(query + 1));
        }
        if (uri.contains("/$") && !"GET".equals(method)) {
            request.setContentType("application/json");
            request.setContent("DELETE".equals(method) ? "[{\"id\":1}]".getBytes() : "{\"$from\":\"Product\"}".getBytes());
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        speedy.processReqV2(request, response);
        return response;
    }

    private Timer onlyTimer() {
        assertThat(meters.find("speedy.requests").timers()).hasSize(1);
        return meters.get("speedy.requests").timer();
    }

    private static List<String> labels(Meter meter) {
        return meter.getId().getTags().stream().map(tag -> tag.getKey() + "=" + tag.getValue()).sorted().toList();
    }

    @FunctionalInterface
    private interface Requests {
        void sendTo(SpeedyFactory speedy) throws Exception;
    }

    private static class Configuration implements ISpeedyConfiguration {

        private Runnable duringRequest = () -> {
        };

        @Override
        public MetaModelProcessor metaModelProcessor() {
            return new MetaModelProcessor() {
                private MetaModel metaModel;

                @Override
                public void processMetaModel(MetaModelBuilder builder) {
                    EntityBuilder product = builder.entity("Product");
                    product.dbTableName("PRODUCT");
                    product.keyField("id", "ID", ColumnType.INTEGER);
                    product.field("name", "NAME", ColumnType.VARCHAR);
                    try {
                        metaModel = builder.build();
                    } catch (SpeedyHttpException e) {
                        throw new IllegalStateException(e);
                    }
                }

                @Override
                public MetaModel getMetaModel() {
                    return metaModel;
                }
            };
        }

        @Override
        public void register(ISpeedyRegistry registry) {
        }

        @Override
        public DataSource dataSourcePerReq() {
            duringRequest.run();
            return mock(DataSource.class);
        }

        @Override
        public SpeedyBackend queryBackend(DataSource dataSource, SpeedyDialect dialect) {
            return mock(SpeedyBackend.class);
        }

        @Override
        public SpeedyDialect getDialect() {
            return SpeedyDialect.H2;
        }
    }
}
