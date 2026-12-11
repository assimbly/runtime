package org.assimbly.dil.kamelets;

import org.apache.camel.component.langchain4j.agent.api.Agent;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.RouteTemplateDefinition;
import org.apache.camel.model.RouteTemplateParameterDefinition;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.assimbly.dil.blocks.connections.Connection;
import org.assimbly.util.EncryptionUtil;
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor;
import org.jasypt.properties.EncryptableProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiKameletsTest {

    private DefaultCamelContext context;

    @BeforeEach
    void setUp() {
        context = new DefaultCamelContext();
        StandardPBEStringEncryptor encryptor = new StandardPBEStringEncryptor();
        encryptor.setPassword("test-secret");
        context.getRegistry().bind("encryptableProperties", new EncryptableProperties(encryptor));
        context.getRegistry().bind("encryptionUtil", new EncryptionUtil("test-secret"));
    }

    @AfterEach
    void tearDown() {
        context.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ai-agent-action", "ai-chat-action"})
    void loadsAsDilRouteTemplate(String name) throws Exception {
        PluginHelper.getRoutesLoader(context).loadRoutes(
                ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + name + ".kamelet.yaml"));

        RouteTemplateDefinition template = context.getRouteTemplateDefinition(name);
        assertNotNull(template, "Expected route template with id " + name);
        assertEquals("{{routeConfigurationId}}", template.getRoute().getRouteConfigurationId());

        Set<String> params = template.getTemplateParameters().stream()
                .map(RouteTemplateParameterDefinition::getName)
                .collect(Collectors.toSet());

        assertTrue(params.containsAll(List.of("in", "out", "sink", "routeId", "stepId", "routeConfigurationId")),
                "Missing DIL parameters in " + name + ": " + params);

        if ("ai-agent-action".equals(name)) {
            assertTrue(params.containsAll(List.of("agent", "tags", "memoryId", "systemMessage", "jsonSchema")));
        } else {
            assertTrue(params.containsAll(List.of("chatModel", "memoryId", "systemMessage")));
            assertFalse(params.contains("tags"), "ai-chat-action should not expose tags");
        }
    }

    @Test
    void classpathIndexListsRenamedAiKameletsOnly() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/kamelets/index.txt")) {
            assertNotNull(is, "/kamelets/index.txt should be generated on the classpath");
            Set<String> indexed = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))
                    .lines()
                    .collect(Collectors.toSet());

            assertTrue(indexed.contains("ai-agent-action.kamelet.yaml"));
            assertTrue(indexed.contains("ai-chat-action.kamelet.yaml"));
            assertFalse(indexed.contains("langchain4jagent-action.kamelet.yaml"));
            assertFalse(indexed.contains("langchain4jchat-action.kamelet.yaml"));
            assertFalse(indexed.contains("springaichat-action.kamelet.yaml"));
        }
    }

    @Test
    void connectionDispatchesAiAgentAndAiChatAndRejectsRemovedLangchain4jChat() throws Exception {
        TreeMap<String, String> agentProps = new TreeMap<>();
        agentProps.put("action.1.connection.id", "agentConn");
        agentProps.put("connection.agentConn.type", "ai-agent");
        agentProps.put("connection.agentConn.apikey", "test-api-key");
        agentProps.put("connection.agentConn.modelname", "gemini-2.5-flash");

        new Connection(context, agentProps, "action.1.connection.id").start();
        assertInstanceOf(Agent.class, context.getRegistry().lookupByName("agentConn"));

        TreeMap<String, String> chatProps = new TreeMap<>();
        chatProps.put("action.2.connection.id", "chatConn");
        chatProps.put("connection.chatConn.type", "ai-chat");
        chatProps.put("connection.chatConn.apikey", "test-api-key");
        chatProps.put("connection.chatConn.modelname", "gemini-2.5-flash");

        new Connection(context, chatProps, "action.2.connection.id").start();
        assertInstanceOf(GoogleGenAiChatModel.class, context.getRegistry().lookupByName("chatConn"));
        assertInstanceOf(ChatMemory.class, context.getRegistry().lookupByName("chatConn-memory"));

        TreeMap<String, String> removedProps = new TreeMap<>();
        removedProps.put("action.3.connection.id", "oldConn");
        removedProps.put("connection.oldConn.type", "langchain4jchat");
        assertThrows(IllegalArgumentException.class,
                () -> new Connection(context, removedProps, "action.3.connection.id").start());
    }
}
