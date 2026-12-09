package org.assimbly.broker;

import org.assimbly.broker.impl.ActiveMQ;
import org.assimbly.broker.impl.Artemis;
import org.assimbly.docconverter.DocConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Objects;

/**
 * Shared coordinator for the runtime's {@link ActiveMQ} and {@link Artemis} {@link Broker} instances.
 * <p>
 * Keeps broker lookup and per-broker start/stop/restart synchronization in one place so REST and MCP
 * endpoints (or any embedded caller) operate on the exact same live brokers.
 */
public class BrokerManager {

    private static final Logger log = LoggerFactory.getLogger(BrokerManager.class);

    private final Broker activemq;
    private final Broker artemis;

    public BrokerManager() {
        this(new ActiveMQ(), new Artemis());
    }

    public BrokerManager(Broker activemq, Broker artemis) {
        this.activemq = Objects.requireNonNull(activemq, "activemq broker must not be null");
        this.artemis = Objects.requireNonNull(artemis, "artemis broker must not be null");
    }

    public Broker getActiveMQ() {
        return activemq;
    }

    public Broker getArtemis() {
        return artemis;
    }

    public Broker getBroker(String brokerType) {
        if (brokerType == null) {
            throw new IllegalArgumentException("Unknown brokerType: valid values are activemq or artemis");
        }
        if (brokerType.equalsIgnoreCase("activemq")) {
            return activemq;
        }
        if (brokerType.equalsIgnoreCase("artemis")) {
            return artemis;
        }
        throw new IllegalArgumentException("Unknown brokerType: valid values are activemq or artemis");
    }

    // Broker configuration

    public String getConfiguration(String brokerType) throws Exception {
        return getBroker(brokerType).getFileConfiguration();
    }

    public String setConfiguration(String brokerType, String brokerConfiguration) throws Exception {
        return getBroker(brokerType).setFileConfiguration(brokerConfiguration);
    }

    // Broker lifecycle

    public String start(String brokerType, String brokerConfigurationType) throws Exception {
        return start(getBroker(brokerType), brokerType, brokerConfigurationType);
    }

    public static String start(Broker broker, String brokerType, String brokerConfigurationType) throws Exception {
        synchronized (broker) {
            String status = broker.status();
            log.info("Current ActiveMQ broker status: {} (type={},configurationtype={})", status, brokerType, brokerConfigurationType);

            if (status.equals("stopped")) {
                log.info("Starting ActiveMQ {} broker", brokerType);
                if ("file".equals(brokerConfigurationType)) {
                    status = broker.start();
                } else if ("embedded".equals(brokerConfigurationType)) {
                    status = broker.startEmbedded();
                } else {
                    throw new IllegalArgumentException("Unknown brokerConfigurationType: valid values are file or embedded");
                }

                log.info("ActiveMQ {} broker {}", brokerType, status);
            }

            return status;
        }
    }

    public String restart(String brokerType, String brokerConfigurationType) throws Exception {
        return restart(getBroker(brokerType), brokerConfigurationType);
    }

    public static String restart(Broker broker, String brokerConfigurationType) throws Exception {
        synchronized (broker) {
            String status = broker.status();

            if (status.startsWith("started")) {
                log.info("Restarting ActiveMQ broker");
                if ("file".equals(brokerConfigurationType)) {
                    status = broker.restart();
                } else if ("embedded".equals(brokerConfigurationType)) {
                    status = broker.restartEmbedded();
                } else {
                    throw new IllegalArgumentException("Unknown brokerConfigurationType: valid values are file or embedded");
                }
                log.info("Restarted ActiveMQ broker");
            }

            return status;
        }
    }

    public String stop(String brokerType) throws Exception {
        return stop(getBroker(brokerType));
    }

    public static String stop(Broker broker) throws Exception {
        synchronized (broker) {
            String status = broker.status();

            if (status.startsWith("started")) {
                log.info("Stopping ActiveMQ broker");
                status = broker.stop();
            }

            return status;
        }
    }

    public String getStatus(String brokerType) throws Exception {
        return getBroker(brokerType).status();
    }

    public Map<String, Object> getStats(String brokerType) throws Exception {
        return getBroker(brokerType).stats();
    }

    public String getInfo(String brokerType) throws Exception {
        return getBroker(brokerType).info();
    }

    public String getConnections(String brokerType, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getConnections(), mediaType);
    }

    public String getConsumers(String brokerType, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getConsumers(), mediaType);
    }

    // Manage queues

    public String createQueue(String brokerType, String queueName) throws Exception {
        return getBroker(brokerType).createQueue(queueName);
    }

    public String deleteQueue(String brokerType, String queueName) throws Exception {
        return getBroker(brokerType).deleteQueue(queueName);
    }

    public String getQueue(String brokerType, String queueName, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getQueue(queueName), mediaType);
    }

    public String getQueues(String brokerType, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getQueues(), mediaType);
    }

    public String clearQueue(String brokerType, String queueName) throws Exception {
        return getBroker(brokerType).clearQueue(queueName);
    }

    public String clearQueues(String brokerType) throws Exception {
        return getBroker(brokerType).clearQueues();
    }

    // Manage topics

    public String createTopic(String brokerType, String topicName) throws Exception {
        return getBroker(brokerType).createTopic(topicName);
    }

    public String deleteTopic(String brokerType, String topicName) throws Exception {
        return getBroker(brokerType).deleteTopic(topicName);
    }

    public String clearTopic(String brokerType, String topicName) throws Exception {
        return getBroker(brokerType).clearTopic(topicName);
    }

    public String clearTopics(String brokerType) throws Exception {
        return getBroker(brokerType).clearTopics();
    }

    public String getTopic(String brokerType, String topicName, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getTopic(topicName), mediaType);
    }

    public String getTopics(String brokerType, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).getTopics(), mediaType);
    }

    // Manage messages

    public String listMessages(String brokerType, String endpointName, String filter, String mediaType) throws Exception {
        return inMediaType(getBroker(brokerType).listMessages(endpointName, filter), mediaType);
    }

    public String countMessagesFromList(String brokerType, String endpointNames) throws Exception {
        return getBroker(brokerType).countMessagesFromList(endpointNames);
    }

    public String getFlowMessageCountsList(String brokerType, boolean excludeEmptyQueues) throws Exception {
        return getBroker(brokerType).getFlowMessageCountsList(excludeEmptyQueues);
    }

    public String countMessages(String brokerType, String endpointName) throws Exception {
        return getBroker(brokerType).countMessages(endpointName);
    }

    public String countDelayedMessages(String brokerType, String endpointName) throws Exception {
        return getBroker(brokerType).countDelayedMessages(endpointName);
    }

    public String sendMessage(String brokerType, String endpointName, Map<String, Object> messageHeaders, String messageBody) throws Exception {
        return getBroker(brokerType).sendMessage(endpointName, messageHeaders, messageBody);
    }

    public String browseMessage(String brokerType, String endpointName, String messageId, String mediaType, boolean excludeBody) throws Exception {
        return inMediaType(getBroker(brokerType).browseMessage(endpointName, messageId, excludeBody), mediaType);
    }

    public String browseMessages(String brokerType, String endpointName, Integer page, Integer numberOfMessages, String mediaType, boolean excludeBody) throws Exception {
        return inMediaType(getBroker(brokerType).browseMessages(endpointName, page, numberOfMessages, excludeBody), mediaType);
    }

    public String removeMessage(String brokerType, String endpointName, String messageId) throws Exception {
        return getBroker(brokerType).removeMessage(endpointName, messageId);
    }

    public String removeMessages(String brokerType, String endpointName) throws Exception {
        return getBroker(brokerType).removeMessages(endpointName);
    }

    public String moveMessage(String brokerType, String sourceQueueName, String targetQueueName, String messageId) throws Exception {
        return getBroker(brokerType).moveMessage(sourceQueueName, targetQueueName, messageId);
    }

    public String moveMessages(String brokerType, String sourceQueueName, String targetQueueName) throws Exception {
        return getBroker(brokerType).moveMessages(sourceQueueName, targetQueueName);
    }

    public static String inMediaType(String json, String mediaType) {
        return "application/xml".equalsIgnoreCase(mediaType) ? DocConverter.jsonToXml(json) : json;
    }
}
