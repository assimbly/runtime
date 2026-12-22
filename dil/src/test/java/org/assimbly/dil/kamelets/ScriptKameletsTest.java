package org.assimbly.dil.kamelets;

import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteConfigurationBuilder;
import org.apache.camel.builder.TemplatedRouteBuilder;
import org.apache.camel.component.direct.DirectComponent;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.apache.commons.configuration2.XMLConfiguration;
import org.apache.commons.configuration2.builder.BasicConfigurationBuilder;
import org.apache.commons.configuration2.builder.fluent.Parameters;
import org.apache.commons.configuration2.io.FileHandler;
import org.apache.commons.configuration2.tree.xpath.XPathExpressionEngine;
import org.assimbly.dil.blocks.beans.UuidExtensionFunction;
import org.assimbly.dil.transpiler.marshalling.Unmarshall;
import org.assimbly.dil.transpiler.marshalling.catalog.CustomKameletCatalog;
import org.assimbly.util.IntegrationUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every language a Script Step offers has a script kamelet that runs the script on the message. */
class ScriptKameletsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CamelContext context;

    @BeforeEach
    void startContext() throws Exception {
        context = new DefaultCamelContext();
        context.getRegistry().bind("uuid-function", new UuidExtensionFunction());
        context.addRoutes(new RouteConfigurationBuilder() {
            @Override
            public void configuration() {
                routeConfiguration("0");
            }
        });
        context.start();
    }

    @AfterEach
    void stopContext() {
        context.stop();
    }

    @Test
    void simple() throws Exception {
        assertEquals("Hello World", run("simple-script", "Hello ${body}", "World"));
    }

    @Test
    void groovy() throws Exception {
        assertEquals(7, run("groovy-script", "bar = \"baz\"\n// comment\nresult = body * 2 + 1", 3));
    }

    @Test
    void javascript() throws Exception {
        assertEquals("HELLO", String.valueOf(run("javascript-script", "body.toUpperCase()", "hello")));
    }

    @Test
    void xslt() throws Exception {
        String xslt = """
            <xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
              <xsl:output method="text"/>
              <xsl:template match="/">Hello <xsl:value-of select="/name"/>?&amp;</xsl:template>
            </xsl:stylesheet>""";
        assertEquals("Hello World?&", run("xslt-script", xslt, "<name>World</name>"));
    }

    @Test
    void velocity() throws Exception {
        // The template is in the registry, as it is for a Flow
        context.getRegistry().bind("template", "Hello $body.toUpperCase()\n  $body.getClass().forName('java.lang.Integer')\n");
        assertEquals("Hello WORLD\n  $body.getClass().forName('java.lang.Integer')\n", run("velocity-action", "ref:template", "World"));
    }

    @Test
    void jslt() throws Exception {
        assertEquals("{\"greeting\":\"Hello World\"}", run("jslt-script", "{\"greeting\": \"Hello \" + .name}", "{\"name\":\"World\"}"));
    }

    @Test
    void jolt() throws Exception {
        String spec = "[{\"operation\":\"shift\",\"spec\":{\"name\":\"customer.name\"}}]";
        assertEquals("{\"customer\":{\"name\":\"Ada\"}}", run("jolt-script", spec, "{\"name\":\"Ada\"}"));
    }

    @Test
    void joltSpecKeepsItsSpecialCharacters() throws Exception {
        // Braces, quotes and the JOLT wildcards (&, *, @, $, #) reach the component as written, and so do ?, %, +, line breaks and non-ASCII text.
        String spec = """
            [
              {"operation": "shift", "spec": {
                "customer": {"@": "original", "*": "client.&"},
                "tags": {"*": {"$": "tagNames[]"}},
                "#yes": "matched"
              }},
              {"operation": "default", "spec": {"note": "a & b \\"quoted\\" {x} }} #1 ?z=1 100% %41 1+1 caf\u00e9"}}
            ]""";
        String body = "{\"customer\":{\"name\":\"Ada\",\"city\":\"London\"},\"tags\":{\"a\":1,\"b\":2}}";
        String expected = """
            {"client": {"name": "Ada", "city": "London"},
             "original": {"name": "Ada", "city": "London"},
             "tagNames": ["a", "b"],
             "matched": "yes",
             "note": "a & b \\"quoted\\" {x} }} #1 ?z=1 100% %41 1+1 caf\u00e9"}""";
        assertEquals(MAPPER.readTree(expected), MAPPER.readTree((String) run("jolt-script", spec, body)));
    }

    @Test
    void joltSpecRunsFromTheUriOfADilScriptStep() throws Exception {
        String spec = "[{\"operation\":\"shift\",\"spec\":{\"*\":\"customer.&\"}},{\"operation\":\"default\",\"spec\":{\"note\":\"a & b? \\\"c\\\"\"}}]";
        String dil = """
                <?xml version="1.0" encoding="UTF-8"?><dil><version>6.0.0</version><integrations><integration><id>1001</id><name>default</name><type>FULL</type>\
                <options><environment>Dev1</environment><stage>DEVELOPMENT</stage></options><flows><flow><id>5914</id><name>Jolt</name><type>esb</type><version>1</version>\
                <options><autostart>false</autostart><logLevel>OFF</logLevel></options><steps>\
                <step><id>5999</id><type>error</type><uri/></step>\
                <step><id>5998</id><type>script</type><uri>jolt:%s</uri>\
                <links><link><id>5914-5998</id><bound>in</bound><transport>sync</transport></link></links></step>\
                </steps></flow></flows></integration></integrations><core><connections/><messages/>\
                <routes/><routeConfigurations/></core></dil>""".formatted(spec.replace("&", "&amp;"));

        XMLConfiguration conf = new BasicConfigurationBuilder<>(XMLConfiguration.class)
                .configure(new Parameters().xml().setExpressionEngine(new XPathExpressionEngine()))
                .getConfiguration();
        new FileHandler(conf).load(new StringReader(dil));

        CustomKameletCatalog.addName("jolt-script.kamelet.yaml");
        String template;
        try {
            template = new Unmarshall().getProperties(conf, "5914").get("script.5998.routetemplate");
        } finally {
            CustomKameletCatalog.removeName("jolt-script.kamelet.yaml");
        }
        assertNotNull(template);
        assertTrue(template.contains("routeTemplateRef=\"jolt-script\""), template);

        context.addComponent("sync", new DirectComponent());
        PluginHelper.getRoutesLoader(context).loadRoutes(
            ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/jolt-script.kamelet.yaml"));
        PluginHelper.getRoutesLoader(context).loadRoutes(IntegrationUtil.setResource(template));

        try (ProducerTemplate producer = context.createProducerTemplate()) {
            String result = producer.requestBody("sync:5914-5998", "{\"name\":\"Ada\"}", String.class);
            assertEquals(MAPPER.readTree("{\"customer\":{\"name\":\"Ada\"},\"note\":\"a & b? \\\"c\\\"\"}"), MAPPER.readTree(result));
        }
    }

    private Object run(String kamelet, String path, Object body) throws Exception {
        PluginHelper.getRoutesLoader(context).loadRoutes(
            ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/" + kamelet + ".kamelet.yaml"));

        TemplatedRouteBuilder.builder(context, kamelet)
            .routeId(kamelet + "-route")
            .parameter("routeId", kamelet + "-route")
            .parameter("stepId", "1")
            .parameter("in", "direct:in")
            .parameter("sink", "true")
            .parameter("path", path)
            .add();

        try (ProducerTemplate template = context.createProducerTemplate()) {
            return template.requestBody("direct:in", body);
        }
    }
}
