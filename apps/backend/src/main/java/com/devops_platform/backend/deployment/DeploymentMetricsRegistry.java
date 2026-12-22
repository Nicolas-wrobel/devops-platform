package com.devops_platform.backend.deployment;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class DeploymentMetricsRegistry {

    // Terminal statuses are the only ones a completion can be recorded with.
    private static final DeploymentStatus[] TERMINAL_STATUSES = {DeploymentStatus.SUCCESS, DeploymentStatus.FAILED};

    private final Map<DeploymentStatus, Counter> completedCounters = new EnumMap<>(DeploymentStatus.class);
    private final Map<DeploymentStatus, Timer> durationTimers = new EnumMap<>(DeploymentStatus.class);

    public DeploymentMetricsRegistry(MeterRegistry meterRegistry, DeploymentRepository deploymentRepository) {
        Gauge.builder("deployments.PENDING", deploymentRepository,
                repository -> repository.countByStatus(DeploymentStatus.PENDING))
                .description("Number of deployments in PENDING status")
                .register(meterRegistry);
        Gauge.builder("deployments.RUNNING", deploymentRepository,
                repository -> repository.countByStatus(DeploymentStatus.RUNNING))
                .description("Number of deployments in RUNNING status")
                .register(meterRegistry);
        Gauge.builder("deployments.SUCCESS", deploymentRepository,
                repository -> repository.countByStatus(DeploymentStatus.SUCCESS))
                .description("Number of deployments in SUCCESS status")
                .register(meterRegistry);
        Gauge.builder("deployments.FAILED", deploymentRepository,
                repository -> repository.countByStatus(DeploymentStatus.FAILED))
                .description("Number of deployments in FAILED status")
                .register(meterRegistry);

        // Registered eagerly (not on first completion) so the series exist at 0
        // right after startup: otherwise Prometheus has nothing to scrape until a
        // deployment completes, and the Grafana panels show "No data" after every
        // restart.
        for (DeploymentStatus status : TERMINAL_STATUSES) {
            completedCounters.put(status, Counter.builder("deployments.completed")
                    .description("Total number of completed deployments")
                    .tag("status", status.name())
                    .register(meterRegistry));
            durationTimers.put(status, Timer.builder("deployments.duration")
                    .description("Duration of completed deployments")
                    .tag("status", status.name())
                    .register(meterRegistry));
        }
    }

    public void recordCompletion(DeploymentStatus status, Duration duration) {
        Counter counter = completedCounters.get(status);
        Timer timer = durationTimers.get(status);
        if (counter == null || timer == null) {
            throw new IllegalArgumentException("Not a terminal deployment status: " + status);
        }
        counter.increment();
        timer.record(duration);
    }
}
