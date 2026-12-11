package org.assimbly.dil.transpiler.marshalling.core;

import org.apache.commons.configuration2.XMLConfiguration;
import org.apache.commons.configuration2.io.FileHandler;
import org.apache.commons.configuration2.tree.xpath.XPathExpressionEngine;
import org.assimbly.dil.blocks.connections.database.JDBCConnection;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The keys an installed flow's connection gets, which the connection classes must read under the same names. */
class ConnectionKeysTest {

    @Test
    void windowsAuthenticationKeysAreReadUnderTheNamesInstallGivesThem() throws Exception {
        String dil = """
                <dil><core><connections><connection>
                  <id>c1</id><name>sqlserver</name><type>jdbc</type>
                  <keys>
                    <dbtype>sqlserver</dbtype><authentication>windows</authentication>
                    <principal>svc_flux@CORP.TEST</principal>
                    <kdcHost>dc1.corp.test:1088</kdcHost><spnHost>sql.corp.test</spnHost>
                  </keys>
                </connection></connections></core></dil>
                """;
        XMLConfiguration conf = new XMLConfiguration();
        conf.setExpressionEngine(new XPathExpressionEngine());
        new FileHandler(conf).load(new StringReader(dil));

        TreeMap<String, String> properties = new Connection(new TreeMap<>(), conf).setConnection("to", "s1", "c1");

        assertEquals("dc1.corp.test:1088", properties.get("connection.c1." + JDBCConnection.KDC_HOST));
        assertEquals("sql.corp.test", properties.get("connection.c1." + JDBCConnection.SPN_HOST));
        assertEquals("windows", properties.get("connection.c1.authentication"));
        assertEquals("svc_flux@CORP.TEST", properties.get("connection.c1.principal"));
    }
}
