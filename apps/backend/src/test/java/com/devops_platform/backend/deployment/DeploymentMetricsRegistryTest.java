package com.devops_platform.backend.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DeploymentMetricsRegistryTest {

    private SimpleMeterRegistry meterRegistry;
    private DeploymentMetricsRegistry metricsRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        metricsRegistry = new DeploymentMetricsRegistry(meterRegistry, mock(DeploymentRepository.class));
    }

    @Test
    void completionMetersExistAtZeroBeforeAnyDeploymentCompletes() {
        for (String status : new String[] {"SUCCESS", "FAILED"}) {
            Counter counter = meterRegistry.find("deployments.completed").tag("status", status).counter();
            Timer timer = meterRegistry.find("deployments.duration").tag("status", status).timer();

            assertThat(counter).isNotNull();
            assertThat(counter.count()).isZero();
            assertThat(timer).isNotNull();
            assertThat(timer.count()).isZero();
        }
    }

    @Test
    void recordCompletionUpdatesTheMetersOfThatStatusOnly() {
        metricsRegistry.recordCompletion(DeploymentStatus.SUCCESS, Duration.ofSeconds(12));

        Timer successTimer = meterRegistry.find("deployments.duration").tag("status", "SUCCESS").timer();
        assertThat(meterRegistry.find("deployments.completed").tag("status", "SUCCESS").counter().count())
                .isEqualTo(1);
        assertThat(successTimer.totalTime(TimeUnit.SECONDS)).isEqualTo(12);
        assertThat(meterRegistry.find("deployments.completed").tag("status", "FAILED").counter().count())
                .isZero();
    }

    @Test
    void recordCompletionRejectsNonTerminalStatus() {
        assertThatThrownBy(() -> metricsRegistry.recordCompletion(DeploymentStatus.RUNNING, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
