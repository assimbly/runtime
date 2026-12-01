package org.assimbly.integrationrest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationMaskerTest {

    private static final String PRIVATE_KEY = """
            -----BEGIN PGP PRIVATE KEY BLOCK-----
            lQOYBGTestKeyMaterialOnly
            -----END PGP PRIVATE KEY BLOCK-----""";

    private static final String ENCRYPTED = "ENC(GCM|c2FsdA==|aXY=|Y2lwaGVy)";

    @Test
    void masksPlainSecretsAndResourceContentInJsonDil() {
        String dil = """
                {"dil": {"integrations": {"integration": {
                  "flows": {"flow": {"id": "flow1", "steps": {"step": [
                    {"id": "s1", "type": "source", "uri": "sftp://example.org/in?username=demo&password=plainUriPw",
                     "options": {"password": "plainPw", "directory": "/in", "signaturePassword": "%s"}},
                    {"id": "s2", "type": "action", "uri": "decrypt",
                     "options": {"keyFileName": "ref:pgp-key", "accessToken": "plainToken", "tokenEndpoint": "https://example.org/token"}}
                  ]}}},
                  "core": {"resources": {"resource": [{"id": "r1", "name": "pgp-key", "content": %s}]}}
                }}}}
                """.formatted(ENCRYPTED, jsonString(PRIVATE_KEY));

        String masked = ConfigurationMasker.mask(dil);

        assertThat(masked)
                .doesNotContain("plainPw", "plainUriPw", "plainToken", "PGP PRIVATE KEY", "lQOYBGTestKeyMaterialOnly")
                .contains("\"directory\" : \"/in\"", "\"keyFileName\" : \"ref:pgp-key\"", "\"name\" : \"pgp-key\"")
                .contains("\"tokenEndpoint\" : \"https://example.org/token\"")
                .contains("sftp://example.org/in?username=demo&password=" + ConfigurationMasker.MASK)
                .contains("\"signaturePassword\" : \"" + ENCRYPTED + "\"")
                .contains("[content masked, " + PRIVATE_KEY.length() + " characters]");
    }

    @Test
    void masksPlainSecretsAndResourceContentInXmlDil() {
        String dil = """
                <dil><integrations><integration>
                  <flows><flow><id>flow1</id><steps>
                    <step><id>s1</id><type>source</type><uri>sftp://example.org/in?username=demo&amp;password=plainUriPw</uri>
                      <options><password>plainPw</password><directory>/in</directory><signaturePassword>%s</signaturePassword></options>
                    </step>
                  </steps></flow></flows>
                  <core><resources><resource><id>r1</id><name>pgp-key</name><content><![CDATA[%s]]></content></resource></resources></core>
                </integration></integrations></dil>
                """.formatted(ENCRYPTED, PRIVATE_KEY);

        String masked = ConfigurationMasker.mask(dil);

        assertThat(masked)
                .doesNotContain("plainPw", "plainUriPw", "PGP PRIVATE KEY", "lQOYBGTestKeyMaterialOnly")
                .contains("<directory>/in</directory>", "<name>pgp-key</name>")
                .contains("sftp://example.org/in?username=demo&amp;password=" + ConfigurationMasker.MASK)
                .contains("<signaturePassword>" + ENCRYPTED + "</signaturePassword>")
                .contains("[content masked, " + PRIVATE_KEY.length() + " characters]");
    }

    @Test
    void masksSecretsInRouteUriAttributes() {
        String route = """
                <route id="r1"><from uri="ftp://example.org?username=demo&amp;password=plainPw&amp;passiveMode=true"/></route>
                """;

        String masked = ConfigurationMasker.mask(route);

        assertThat(masked)
                .doesNotContain("plainPw")
                .contains("username=demo&amp;password=" + ConfigurationMasker.MASK + "&amp;passiveMode=true");
    }

    @Test
    void doesNotLogConfigurationThatCannotBeParsed() {
        String masked = ConfigurationMasker.mask("{\"password\": \"plainPw\"");

        assertThat(masked).doesNotContain("plainPw").contains("not readable as JSON or XML");
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\n", "\\n") + "\"";
    }
}
