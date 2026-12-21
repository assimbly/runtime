package org.assimbly.dil.kamelets;

import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteConfigurationBuilder;
import org.apache.camel.builder.TemplatedRouteBuilder;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.model.RouteTemplateDefinition;
import org.apache.camel.model.RouteTemplateParameterDefinition;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.apache.commons.configuration2.XMLConfiguration;
import org.apache.commons.configuration2.builder.BasicConfigurationBuilder;
import org.apache.commons.configuration2.builder.fluent.Parameters;
import org.apache.commons.configuration2.io.FileHandler;
import org.apache.commons.configuration2.tree.xpath.XPathExpressionEngine;
import org.assimbly.dil.transpiler.marshalling.Unmarshall;
import org.assimbly.dil.transpiler.marshalling.catalog.CustomKameletCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the xml-functions-action and json-functions-action DIL Kamelets. */
class XmlJsonFunctionsKameletsTest {

    private static final String XML_KAMELET = "xml-functions-action";
    private static final String JSON_KAMELET = "json-functions-action";

    private DefaultCamelContext context;

    @BeforeEach
    void startContext() throws Exception {
        context = new DefaultCamelContext();
        context.addRoutes(new RouteConfigurationBuilder() {
            @Override
            public void configuration() {
                routeConfiguration("0");
            }
        });
        PluginHelper.getRoutesLoader(context).loadRoutes(
                ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + XML_KAMELET + ".kamelet.yaml"),
                ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + JSON_KAMELET + ".kamelet.yaml"));
    }

    @AfterEach
    void stopContext() {
        context.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = {XML_KAMELET, JSON_KAMELET})
    void loadsAsDilRouteTemplate(String kameletName) {
        RouteTemplateDefinition template = context.getRouteTemplateDefinition(kameletName);
        assertNotNull(template);
        assertEquals("{{routeConfigurationId}}", template.getRoute().getRouteConfigurationId());

        Set<String> params = template.getTemplateParameters().stream()
                .map(RouteTemplateParameterDefinition::getName)
                .collect(Collectors.toSet());

        assertTrue(params.containsAll(List.of(
                "function", "expression", "headerName", "in", "out", "sink", "routeId", "stepId", "routeConfigurationId")),
                "Missing parameters in " + kameletName + ": " + params);
    }

    @Test
    void listedInClasspathIndex() throws Exception {
        try (InputStream is = getClass().getResourceAsStream("/kamelets/index.txt")) {
            assertNotNull(is, "/kamelets/index.txt should be generated on the classpath");
            Set<String> indexed = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))
                    .lines()
                    .collect(Collectors.toSet());

            assertTrue(indexed.contains(XML_KAMELET + ".kamelet.yaml"), "Expected " + XML_KAMELET + ".kamelet.yaml in /kamelets/index.txt");
            assertTrue(indexed.contains(JSON_KAMELET + ".kamelet.yaml"), "Expected " + JSON_KAMELET + ".kamelet.yaml in /kamelets/index.txt");
        }
    }

    @Test
    void transpilesFromDilAsXmlAndJsonFunctionsTemplates() throws Exception {
        String dil = """
                <?xml version="1.0" encoding="UTF-8"?><dil><version>6.0.0</version><integrations><integration><id>1001</id><name>default</name><type>FULL</type>\
                <options><environment>Dev1</environment><stage>DEVELOPMENT</stage></options><flows><flow><id>5914</id><name>Functions</name><type>esb</type><version>1</version>\
                <options><autostart>false</autostart><logLevel>OFF</logLevel></options><steps>\
                <step><id>5999</id><type>error</type><uri/></step>\
                <step><id>5998</id><type>action</type><uri>xml-functions</uri>\
                <options><function>canonicalXml</function><expression>${body},inclusive</expression></options>\
                <links><link><id>5914-5998</id><bound>in</bound><transport>sync</transport></link>\
                <link><id>5914-5997</id><bound>out</bound><transport>sync</transport></link></links></step>\
                <step><id>5997</id><type>action</type><uri>json-functions</uri>\
                <options><function>toPrettyJson</function><expression>${header.payload}</expression><headerName>payload</headerName></options>\
                <links><link><id>5914-5997</id><bound>in</bound><transport>sync</transport></link>\
                <link><id>5914-5996</id><bound>out</bound><transport>sync</transport></link></links></step>\
                </steps></flow></flows></integration></integrations><core><connections/><messages/>\
                <routes/><routeConfigurations/></core></dil>""";

        XMLConfiguration conf = new BasicConfigurationBuilder<>(XMLConfiguration.class)
                .configure(new Parameters().xml().setExpressionEngine(new XPathExpressionEngine()))
                .getConfiguration();
        new FileHandler(conf).load(new StringReader(dil));

        String xmlFile = XML_KAMELET + ".kamelet.yaml";
        String jsonFile = JSON_KAMELET + ".kamelet.yaml";
        CustomKameletCatalog.addName(xmlFile);
        CustomKameletCatalog.addName(jsonFile);
        TreeMap<String, String> properties;
        try {
            properties = new Unmarshall().getProperties(conf, "5914");
        } finally {
            CustomKameletCatalog.removeName(xmlFile);
            CustomKameletCatalog.removeName(jsonFile);
        }

        String xmlTemplate = properties.get("action.5998.routetemplate");
        assertNotNull(xmlTemplate);
        assertTrue(xmlTemplate.contains("routeTemplateRef=\"xml-functions-action\""), xmlTemplate);
        assertTrue(xmlTemplate.contains("name=\"function\" value=\"canonicalXml\""), xmlTemplate);
        assertTrue(xmlTemplate.contains("name=\"expression\" value=\"${body},inclusive\""), xmlTemplate);

        String jsonTemplate = properties.get("action.5997.routetemplate");
        assertNotNull(jsonTemplate);
        assertTrue(jsonTemplate.contains("routeTemplateRef=\"json-functions-action\""), jsonTemplate);
        assertTrue(jsonTemplate.contains("name=\"function\" value=\"toPrettyJson\""), jsonTemplate);
        assertTrue(jsonTemplate.contains("name=\"expression\" value=\"${header.payload}\""), jsonTemplate);
        assertTrue(jsonTemplate.contains("name=\"headerName\" value=\"payload\""), jsonTemplate);
    }

    @Test
    void executesAllXmlFunctionsOnBody() throws Exception {
        addRoute(XML_KAMELET, "xml-pretty", "direct:xml-pretty", "mock:unused", true, "pretty", null, null);
        addRoute(XML_KAMELET, "xml-compact", "direct:xml-compact", "mock:unused", true, "compact", "${body}", null);
        addRoute(XML_KAMELET, "xml-canon-excl", "direct:xml-canon-excl", "mock:unused", true, "canonicalXml", "${body}", null);
        addRoute(XML_KAMELET, "xml-canon-incl", "direct:xml-canon-incl", "mock:unused", true, "canonicalXml", "${body},inclusive", null);
        addRoute(XML_KAMELET, "xml-strip-decl", "direct:xml-strip-decl", "mock:unused", true, "stripXmlDeclaration", "${body}", null);
        addRoute(XML_KAMELET, "xml-strip-comments", "direct:xml-strip-comments", "mock:unused", true, "stripXmlComments", "${body}", null);
        addRoute(XML_KAMELET, "xml-strip-ns", "direct:xml-strip-ns", "mock:unused", true, "stripXmlNamespaces", "${body}", null);
        addRoute(XML_KAMELET, "xml-valid", "direct:xml-valid", "mock:unused", true, "isValidXml", "${body}", null);
        context.start();

        try (ProducerTemplate producer = context.createProducerTemplate()) {
            String pretty = producer.requestBody("direct:xml-pretty", "<root><item>1</item></root>", String.class);
            assertTrue(pretty.contains("\n"), "Expected multi-line pretty XML: " + pretty);
            assertTrue(pretty.contains("<item>") && pretty.contains("1") && pretty.contains("</item>"), pretty);

            String compact = producer.requestBody("direct:xml-compact", "<root>\n  <item>1</item>\n</root>", String.class);
            assertEquals("<root><item>1</item></root>", compact);

            String canon1 = producer.requestBody("direct:xml-canon-excl", "<root b=\"2\" a=\"1\"><child/></root>", String.class);
            String canon2 = producer.requestBody("direct:xml-canon-excl", "<root a=\"1\"   b=\"2\"><child></child></root>", String.class);
            assertEquals(canon1, canon2);

            String canonIncl = producer.requestBody("direct:xml-canon-incl", "<root b=\"2\" a=\"1\"><child/></root>", String.class);
            assertTrue(canonIncl.contains("a=\"1\" b=\"2\""), canonIncl);

            String noDecl = producer.requestBody("direct:xml-strip-decl", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><root><a/></root>", String.class);
            assertFalse(noDecl.contains("<?xml"), noDecl);
            assertTrue(noDecl.contains("<root>"), noDecl);

            String noComments = producer.requestBody("direct:xml-strip-comments", "<root><!-- secret --><a/></root>", String.class);
            assertFalse(noComments.contains("secret"), noComments);
            assertTrue(noComments.contains("<a/>") || noComments.contains("<a></a>"), noComments);

            String noNs = producer.requestBody("direct:xml-strip-ns", "<ns:root xmlns:ns=\"http://example.com\"><ns:item>1</ns:item></ns:root>", String.class);
            assertFalse(noNs.contains("xmlns"), noNs);
            assertFalse(noNs.contains("ns:"), noNs);
            assertTrue(noNs.contains("<item>1</item>"), noNs);

            Boolean valid = producer.requestBody("direct:xml-valid", "<root><ok/></root>", Boolean.class);
            Boolean invalid = producer.requestBody("direct:xml-valid", "<root><broken></root>", Boolean.class);
            assertEquals(Boolean.TRUE, valid);
            assertEquals(Boolean.FALSE, invalid);
        }
    }

    @Test
    void executesAllJsonFunctionsOnBody() throws Exception {
        addRoute(JSON_KAMELET, "json-pretty", "direct:json-pretty", "mock:unused", true, "pretty", null, null);
        addRoute(JSON_KAMELET, "json-compact", "direct:json-compact", "mock:unused", true, "compact", "${body}", null);
        addRoute(JSON_KAMELET, "json-tojson", "direct:json-tojson", "mock:unused", true, "toJson", "${body}", null);
        addRoute(JSON_KAMELET, "json-topretty", "direct:json-topretty", "mock:unused", true, "toPrettyJson", "${body}", null);
        addRoute(JSON_KAMELET, "json-valid", "direct:json-valid", "mock:unused", true, "isValidJson", "${body}", null);
        context.start();

        try (ProducerTemplate producer = context.createProducerTemplate()) {
            String pretty = producer.requestBody("direct:json-pretty", "{\"a\":1,\"b\":\"x\"}", String.class);
            assertTrue(pretty.contains("\n"), "Expected multi-line pretty JSON: " + pretty);
            assertTrue(pretty.contains("\"a\""), pretty);

            String compact = producer.requestBody("direct:json-compact", "{\n  \"a\": 1,\n  \"b\": \"x\"\n}", String.class);
            assertEquals("{\"a\":1,\"b\":\"x\"}", compact);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", 42);
            payload.put("name", "alice");

            String asJson = producer.requestBody("direct:json-tojson", payload, String.class);
            assertEquals("{\"id\":42,\"name\":\"alice\"}", asJson);

            String asPrettyJson = producer.requestBody("direct:json-topretty", payload, String.class);
            assertTrue(asPrettyJson.contains("\n"), asPrettyJson);
            assertTrue(asPrettyJson.contains("\"name\""), asPrettyJson);

            Boolean valid = producer.requestBody("direct:json-valid", "{\"ok\":true}", Boolean.class);
            Boolean invalid = producer.requestBody("direct:json-valid", "{not-json}", Boolean.class);
            assertEquals(Boolean.TRUE, valid);
            assertEquals(Boolean.FALSE, invalid);
        }
    }

    @Test
    void writesResultBackToHeaderWithoutModifyingBody() throws Exception {
        addRoute(XML_KAMELET, "xml-header", "direct:xml-header", "mock:xml-header-out", false, "compact", "${header.foo}", "foo");
        addRoute(JSON_KAMELET, "json-header", "direct:json-header", "mock:json-header-out", false, "compact", "${header.bar}", "bar");
        context.start();

        MockEndpoint xmlOut = context.getEndpoint("mock:xml-header-out", MockEndpoint.class);
        MockEndpoint jsonOut = context.getEndpoint("mock:json-header-out", MockEndpoint.class);
        xmlOut.expectedMessageCount(1);
        jsonOut.expectedMessageCount(1);

        try (ProducerTemplate producer = context.createProducerTemplate()) {
            producer.sendBodyAndHeader("direct:xml-header", "original-xml-body", "foo", "<root>\n  <x>1</x>\n</root>");
            producer.sendBodyAndHeader("direct:json-header", "original-json-body", "bar", "{\n  \"k\": \"v\"\n}");
        }

        MockEndpoint.assertIsSatisfied(5, TimeUnit.SECONDS, xmlOut, jsonOut);

        Exchange xmlExchange = xmlOut.getExchanges().getFirst();
        assertEquals("original-xml-body", xmlExchange.getMessage().getBody(String.class));
        assertEquals("<root><x>1</x></root>", xmlExchange.getMessage().getHeader("foo", String.class));

        Exchange jsonExchange = jsonOut.getExchanges().getFirst();
        assertEquals("original-json-body", jsonExchange.getMessage().getBody(String.class));
        assertEquals("{\"k\":\"v\"}", jsonExchange.getMessage().getHeader("bar", String.class));
    }

    @Test
    void respectsSinkTrueAndDoesNotRouteToOut() throws Exception {
        addRoute(JSON_KAMELET, "json-sink", "direct:json-sink", "mock:unused-sink", true, "compact", "${body}", null);
        context.start();

        MockEndpoint unused = context.getEndpoint("mock:unused-sink", MockEndpoint.class);
        unused.expectedMessageCount(0);

        String result;
        try (ProducerTemplate producer = context.createProducerTemplate()) {
            result = producer.requestBody("direct:json-sink", "{ \"a\" : 1 }", String.class);
        }

        assertEquals("{\"a\":1}", result);
        MockEndpoint.assertIsSatisfied(2, TimeUnit.SECONDS, unused);
    }

    private void addRoute(String kameletName, String routeId, String in, String out, boolean sink,
                          String function, String expression, String headerName) throws Exception {
        TemplatedRouteBuilder builder = TemplatedRouteBuilder.builder(context, kameletName)
                .routeId(routeId)
                .parameter("routeId", routeId)
                .parameter("stepId", "1")
                .parameter("in", in)
                .parameter("out", out)
                .parameter("sink", String.valueOf(sink))
                .parameter("function", function);
        if (expression != null) {
            builder.parameter("expression", expression);
        }
        if (headerName != null) {
            builder.parameter("headerName", headerName);
        }
        builder.add();
    }
}
