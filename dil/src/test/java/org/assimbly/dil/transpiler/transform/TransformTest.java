package org.assimbly.dil.transpiler.transform;

import net.sf.saxon.s9api.SaxonApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransformTest {

    private static final String ROUTE = "<route id=\"r\"><from uri=\"direct:x\"/><log message=\"%s\"/></route>";

    @Test
    void routeIsTransformed() throws Exception {
        String result = new Transform("transform-to-dil.xsl").transformToDil(ROUTE.formatted("hello"));

        assertTrue(result.contains("hello"), result);
    }

    @Test
    void doctypeIsRejected(@TempDir Path folder) throws Exception {
        Path file = Files.writeString(folder.resolve("entity.txt"), "content of the file");
        String xml = "<!DOCTYPE route [<!ENTITY file SYSTEM \"" + file.toUri() + "\">]><route id=\"r\"><description>&file;</description></route>";
        Transform transform = new Transform("transform-to-dil.xsl");

        SaxonApiException exception = assertThrows(SaxonApiException.class, () -> transform.transformToDil(xml));

        assertTrue(exception.getMessage().contains("DOCTYPE"), exception.getMessage());
    }
}
