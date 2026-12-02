package org.assimbly.dil.kamelets;

import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.builder.RouteConfigurationBuilder;
import org.apache.camel.builder.TemplatedRouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The async flowlink source handles a limited number of messages at the same time; the others wait in the queue. */
class FlowlinkAsyncKameletTest {

    private static final String KAMELET_NAME = "flowlink-async-source";
    private static final int MESSAGES = 40;

    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger maxActive = new AtomicInteger();
    private final CountDownLatch firstMessage = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch handled = new CountDownLatch(MESSAGES);

    private DefaultCamelContext context;

    @BeforeEach
    void createContext() throws Exception {
        context = new DefaultCamelContext();
        context.addRoutes(new RouteConfigurationBuilder() {
            @Override
            public void configuration() {
                routeConfiguration("0");
            }
        });
        context.addRoutes(new RouteBuilder() {
            @Override
            public void configure() {
                // a slow flow: every message stays in progress until the test releases it
                from("direct:flow").process(_ -> {
                    maxActive.accumulateAndGet(active.incrementAndGet(), Math::max);
                    firstMessage.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    active.decrementAndGet();
                    handled.countDown();
                });
            }
        });
        PluginHelper.getRoutesLoader(context).loadRoutes(
                ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + KAMELET_NAME + ".kamelet.yaml"));
    }

    @AfterEach
    void stopContext() {
        release.countDown();
        context.stop();
    }

    @Test
    void handlesEightMessagesAtTheSameTimeByDefault() throws Exception {
        assertEquals(8, maxMessagesInProgress(TemplatedRouteBuilder.builder(context, KAMELET_NAME)));
    }

    @Test
    void theNumberOfMessagesAtTheSameTimeCanBeSet() throws Exception {
        assertEquals(3, maxMessagesInProgress(TemplatedRouteBuilder.builder(context, KAMELET_NAME)
                .parameter("concurrentConsumers", "3")));
    }

    private int maxMessagesInProgress(TemplatedRouteBuilder flowlink) throws Exception {
        flowlink.routeId("flowlink-async-route")
                .parameter("routeId", "flowlink-async-route")
                .parameter("stepId", "1")
                .parameter("transport", "seda")
                .parameter("flowId", "slowFlow")
                .parameter("out", "direct:flow")
                .add();
        context.start();

        try (ProducerTemplate template = context.createProducerTemplate()) {
            for (int i = 0; i < MESSAGES; i++) {
                template.sendBody("seda:slowFlow?size=10000", "message " + i);
            }
        }

        // the source starts polling a moment after the context has started
        assertTrue(firstMessage.await(10, TimeUnit.SECONDS), "the source takes messages from the queue");
        // time to take more messages from the queue than the limit, if the source would
        Thread.sleep(500);
        int inProgress = maxActive.get();

        release.countDown();
        assertTrue(handled.await(10, TimeUnit.SECONDS), "the messages that waited in the queue are handled too");

        return inProgress;
    }

}
