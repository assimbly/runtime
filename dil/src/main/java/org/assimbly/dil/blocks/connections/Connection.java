package org.assimbly.dil.blocks.connections;

import org.assimbly.dil.blocks.connections.ai.LangChain4jAgentConnection;
import org.assimbly.dil.blocks.connections.ai.LangChain4jConnection;
import org.assimbly.dil.blocks.connections.ai.LangChain4jWebSearchConnection;
import org.assimbly.dil.blocks.connections.ai.SpringAiConnection;
import org.assimbly.dil.blocks.connections.auth.BasicAuthentication;
import org.assimbly.dil.blocks.connections.auth.MutualSSL;
import org.assimbly.dil.blocks.connections.broker.*;

import org.apache.camel.CamelContext;
import org.assimbly.dil.blocks.connections.database.JDBCConnection;
import org.assimbly.dil.blocks.connections.database.MongoDBConnection;
import org.assimbly.util.EncryptionUtil;
import org.jasypt.properties.EncryptableProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.TreeMap;

public class Connection {

	protected Logger log = LoggerFactory.getLogger(getClass());
	
	private String connectionId;
	private final TreeMap<String, String> properties;
	private final String key;
	private final CamelContext context;
	private String stepType;
    private Object stepId;
    private String connectionType;

	public Connection(CamelContext context, TreeMap<String, String> properties, String key) {
		this.context = context;
		this.properties = properties;
		this.key = key;
	}

	public void start() throws Exception{

        connectionId = properties.get(key);
        connectionType = properties.get("connection." + connectionId + ".type" );

        stepType = key.split("\\.")[0]; 
        stepId = key.split("\\.")[1];

        String connectionIdValue = properties.get(stepType + "." + stepId + ".connection.id");

        if(connectionIdValue!=null) {
            startConnection();        
        }

	}

	private void startConnection() throws Exception{

        if(connectionType==null){
            connectionType = "unconfigured";
        }else{
            connectionType = connectionType.toLowerCase();
        }

        // Why: an incomplete connection should be reported as such, not as a failure to decrypt one of its values
        if (connectionType.equals("jdbc")) {
            JDBCConnection.checkComplete(properties, connectionId, connectionName(connectionId));
        }

        EncryptableProperties decryptedProperties = decryptProperties(properties);

        switch (connectionType) {

            case "activemq", "amazonmq", "artemis", "jms", "sjms", "sjms2" ->
                    new JMSConnection(context, decryptedProperties, connectionId, connectionType).start();

            case "amqp", "amqps" ->
                    new AMQPConnection(context, decryptedProperties, connectionId, connectionType).start();

            case "rabbitmq", "spring-rabbitmq" ->
                    new RabbitMQConnection(context, decryptedProperties, connectionId, "spring-rabbitmq").start();

            case "springai", "springaichat", "springai-chat" ->
                    new SpringAiConnection(context, decryptedProperties, connectionId).start();

            case "ibmq" ->
                    new IBMMQConnection(context, decryptedProperties, connectionId, connectionType).start();

            case "jdbc" ->
                    new JDBCConnection(context, decryptedProperties, connectionId).start(stepType, stepId);

            case "mongodb", "mongo" ->
                    new MongoDBConnection(context, decryptedProperties, connectionId).start();

            case "pulsar" ->
                    new PulsarConnection(context, decryptedProperties, connectionId).start();

            case "basic" ->
                    new BasicAuthentication(context, decryptedProperties, connectionId, stepType, String.valueOf(stepId)).start();

            case "mutualssl" ->
                    new MutualSSL(context, decryptedProperties, connectionId, stepType, String.valueOf(stepId)).start();

            case "imaps" ->
                    log.debug("Imaps connection will be configured on the component");

            case "langchain4jchat" ->
                    new LangChain4jConnection(context, decryptedProperties, connectionId).start();

            case "langchain4jagent" ->
                    new LangChain4jAgentConnection(context, decryptedProperties, connectionId).start();

            case "langchain4j-web-search" ->
                    new LangChain4jWebSearchConnection(context, decryptedProperties, connectionId).start();

            default -> throw new IllegalArgumentException("Connection parameters for connection " + connectionType + " are not implemented");

        }

	}

    private EncryptableProperties decryptProperties(TreeMap<String, String> properties) {

        EncryptableProperties encryptableProperties =
                (EncryptableProperties) context.getRegistry().lookupByName("encryptableProperties");

        EncryptionUtil encryptionUtil =
                (EncryptionUtil) context.getRegistry().lookupByName("encryptionUtil");

        if (encryptionUtil == null) {
            throw new IllegalStateException("encryptionUtil is not registered");
        }

        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String propertyKey = entry.getKey();
            String propertyValue = entry.getValue();

            if (isEncodedString(propertyValue)) {
                propertyValue = decrypt(encryptionUtil, propertyKey, propertyValue);
            }

            encryptableProperties.put(propertyKey, propertyValue == null ? "" : propertyValue);
        }

        return encryptableProperties;
    }

    private String decrypt(EncryptionUtil encryptionUtil, String propertyKey, String propertyValue) {
        try {
            return encryptionUtil.decrypt(propertyValue);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IllegalStateException("Could not decrypt " + describe(propertyKey)
                    + ". It was probably encrypted with another key than ASSIMBLY_ENCRYPTION_SECRET:"
                    + " enter the value again and reinstall the flow.", e);
        }
    }

    /** Names a property as "the 'password' of connection 'postgres'" when it belongs to a connection. */
    private String describe(String propertyKey) {
        String[] parts = propertyKey.split("\\.");
        if (parts.length == 3 && parts[0].equals("connection")) {
            return "the '" + parts[2] + "' of connection '" + connectionName(parts[1]) + "'";
        }
        return "the value of '" + propertyKey + "'";
    }

    private String connectionName(String id) {
        String name = properties.get("connection." + id + ".name");
        return name == null || name.isBlank() ? id : name;
    }

    private boolean isEncodedString(String input) {
        return input.startsWith("ENC(") && input.endsWith(")");
    }

}