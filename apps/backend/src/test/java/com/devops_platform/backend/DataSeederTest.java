package com.devops_platform.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.devops_platform.backend.application.ApplicationEnvironmentRepository;
import com.devops_platform.backend.application.ApplicationRepository;
import com.devops_platform.backend.common.PostgresContainerConfig;
import com.devops_platform.backend.deployment.DeploymentRepository;
import com.devops_platform.backend.environment.EnvironmentRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

// application-test.properties disables DataSeeder for every test; this is
// the one test that re-enables it. Inline @SpringBootTest properties take
// precedence over profile-specific files.
@SpringBootTest(properties = "app.demo-data.enabled=true")
@Import(PostgresContainerConfig.class)
class DataSeederTest {

    private static final long LOCK_WAIT_TIMEOUT_MS = 10_000;

    @Autowired
    private EnvironmentRepository environmentRepository;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private ApplicationEnvironmentRepository linkRepository;

    @Autowired
    private DeploymentRepository deploymentRepository;

    @Autowired
    private DataSeeder seeder;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void run_seedsDemoData_onAnEmptyDatabase() {
        assertThat(environmentRepository.count()).isEqualTo(3);
        assertThat(applicationRepository.count()).isEqualTo(2);
        assertThat(linkRepository.count()).isEqualTo(6);
        assertThat(deploymentRepository.count()).isEqualTo(50);
    }

    @Test
    void run_doesNothing_whenDataAlreadyExists() {
        long environmentCountBefore = environmentRepository.count();

        seeder.run(null);

        assertThat(environmentRepository.count()).isEqualTo(environmentCountBefore);
    }

    /**
     * Two replicas booting at once on an empty database (Kubernetes,
     * replicas: 2). Replica 1 seeds but hasn't committed yet; replica 2 must
     * wait for it, then skip — not insert duplicates and crash on the unique
     * constraints. Ends with the database seeded again, as the other tests
     * expect.
     */
    @Test
    void run_concurrentReplicasOnAnEmptyDatabase_seedOnlyOnce() {
        deleteAllData();

        Future<?> replica2 = new TransactionTemplate(transactionManager).execute(status -> {
            seeder.run(null);

            Future<?> concurrent = executor.submit(() -> seeder.run(null));
            awaitATransactionBlockedOnALock();
            return concurrent;
        });

        assertThatCode(() -> replica2.get(LOCK_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                .as("replica 2 must wait for replica 1's commit, then skip seeding")
                .doesNotThrowAnyException();
        assertThat(environmentRepository.count()).isEqualTo(3);
        assertThat(deploymentRepository.count()).isEqualTo(50);
    }

    private void deleteAllData() {
        deploymentRepository.deleteAll();
        linkRepository.deleteAll();
        applicationRepository.deleteAll();
        environmentRepository.deleteAll();
    }

    private void awaitATransactionBlockedOnALock() {
        Instant deadline = Instant.now().plus(Duration.ofMillis(LOCK_WAIT_TIMEOUT_MS));
        while (Instant.now().isBefore(deadline)) {
            Integer blocked = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND wait_event_type = 'Lock'",
                    Integer.class);
            if (blocked != null && blocked > 0) {
                return;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Replica 2 never blocked behind replica 1");
    }
}
