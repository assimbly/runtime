package org.assimbly.integration.impl.manager;

import org.apache.camel.CamelContext;
import org.apache.camel.support.SimpleRegistry;
import org.assimbly.integration.impl.CamelIntegration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** With virtual threads a thread pool still runs a limited number of tasks at the same time; the rest waits. */
class ConcurrencyLimitsTest {

    private static CamelContext context;

    @BeforeAll
    static void startContext() throws Exception {
        // creating the integration switches Camel to virtual threads
        context = new CamelIntegration(false).getContext();

        ConfigManager configManager = new ConfigManager(context, new SimpleRegistry());
        configManager.setDefaultThreadProfile(10, 50, 5000);
        configManager.setThreadProfile("wiretapProfile", 0, 20, 2500);

        context.start();
    }

    @AfterAll
    static void stopContext() {
        context.stop();
    }

    @Test
    void defaultThreadPoolRunsNoMoreTasksThanItsMaxPoolSize() throws Exception {
        ExecutorService pool = context.getExecutorServiceManager().newDefaultThreadPool(this, "defaultLimit");

        assertTrue(maxTasksInProgress(pool, 60) <= 50);
    }

    @Test
    void wiretapThreadPoolRunsNoMoreTasksThanItsMaxPoolSize() throws Exception {
        ExecutorService pool = context.getExecutorServiceManager().newThreadPool(this, "wiretapLimit", "wiretapProfile");

        assertTrue(maxTasksInProgress(pool, 30) <= 20);
    }

    private int maxTasksInProgress(ExecutorService pool, int tasks) throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);

        Runnable slowTask = () -> {
            maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
            active.decrementAndGet();
        };

        // a full pool lets the submitter wait, so the tasks are submitted from another thread
        Thread submitter = Thread.ofPlatform().start(() -> {
            for (int i = 0; i < tasks; i++) {
                pool.execute(slowTask);
            }
        });

        // time to start more tasks than the limit, if the pool would
        Thread.sleep(500);
        int inProgress = maxActive.get();

        release.countDown();
        submitter.join(10_000);

        return inProgress;
    }

}
