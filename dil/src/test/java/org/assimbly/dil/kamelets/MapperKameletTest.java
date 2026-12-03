package org.assimbly.dil.kamelets;

import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteConfigurationBuilder;
import org.apache.camel.builder.TemplatedRouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.PluginHelper;
import org.apache.camel.support.ResourceHelper;
import org.apache.commons.configuration2.XMLConfiguration;
import org.apache.commons.configuration2.builder.BasicConfigurationBuilder;
import org.apache.commons.configuration2.builder.fluent.Parameters;
import org.apache.commons.configuration2.io.FileHandler;
import org.apache.commons.configuration2.tree.xpath.XPathExpressionEngine;
import org.assimbly.dil.transpiler.marshalling.Unmarshall;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the mapper-action Kamelet loading compiled DataSonnet scripts from DIL resources in Camel's Registry. */
class MapperKameletTest {

    private static final String XML_TO_JSON_SCRIPT = """
            /** DataSonnet
            version=2.0
            output application/json
            input payload application/xml
            */
            local _num(v) = if v == null then null else if std.isNumber(v) then v else std.parseJson(std.toString(v));
            {
              orderId: payload.Order["@id"],
              total: _num(payload.Order.Total["$"])
            }
            """;

    private CamelContext context;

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
                ResourceHelper.resolveMandatoryResource(context, "classpath:kamelets/mapper-action.kamelet.yaml"));
        context.start();
    }

    @AfterEach
    void stopContext() throws Exception {
        if (context != null) {
            context.close();
        }
    }

    @Test
    void executesDataSonnetMappingFromRegistryResource() throws Exception {
        context.getRegistry().bind("mapper-42", XML_TO_JSON_SCRIPT);

        TemplatedRouteBuilder.builder(context, "mapper-action")
                .routeId("flow-1-step-10")
                .parameter("in", "direct:in")
                .parameter("out", "mock:out")
                .parameter("sink", "true")
                .parameter("stepId", "10")
                .parameter("routeConfigurationId", "0")
                .parameter("path", "mapper-42")
                .parameter("bodyMediaType", "application/xml")
                .parameter("outputMediaType", "application/json")
                .add();

        ProducerTemplate template = context.createProducerTemplate();
        String output = template.requestBody("direct:in", "<Order id=\"123\"><Total>50.00</Total></Order>", String.class);

        assertTrue(output.contains("\"orderId\":\"123\""), "Expected orderId in output: " + output);
        assertTrue(output.contains("\"total\":50"), "Expected numeric total in output: " + output);
    }

    @Test
    void unmarshallsDilResourceForMapperStepVerbatim() throws Exception {
        String dil = """
                <dil>
                  <core>
                    <resources>
                      <resource>
                        <id>mapper-42</id>
                        <name>Order XML to JSON</name>
                        <content><![CDATA[%s]]></content>
                      </resource>
                    </resources>
                  </core>
                  <integrations>
                    <integration>
                      <id>1</id>
                      <flows>
                        <flow>
                          <id>flow1</id>
                          <name>Orders</name>
                          <steps>
                            <step>
                              <id>10</id>
                              <type>action</type>
                              <uri>mapper:mapper-42</uri>
                              <options>
                                <bodyMediaType>application/xml</bodyMediaType>
                                <outputMediaType>application/json</outputMediaType>
                              </options>
                            </step>
                          </steps>
                        </flow>
                      </flows>
                    </integration>
                  </integrations>
                </dil>
                """.formatted(XML_TO_JSON_SCRIPT);

        XMLConfiguration conf = new BasicConfigurationBuilder<>(XMLConfiguration.class)
                .configure(new Parameters().xml().setExpressionEngine(new XPathExpressionEngine()))
                .getConfiguration();
        new FileHandler(conf).load(new StringReader(dil));

        TreeMap<String, String> props = new Unmarshall().getProperties(conf, "flow1");
        String resourceContent = props.get("resource.mapper-42");
        assertEquals(XML_TO_JSON_SCRIPT.trim(), resourceContent == null ? null : resourceContent.trim());
    }
}
