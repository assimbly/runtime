package org.assimbly.util.helper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XmlHelperTest {

    private static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

    @Test
    void prettyPrintWritesTheDeclarationWithoutStandalone() {
        String result = XmlHelper.prettyPrint(XmlHelper.newDocument(DECLARATION + "<root><child>text</child></root>"));

        assertFalse(result.contains("standalone"), result);
        assertTrue(result.startsWith(DECLARATION + System.lineSeparator() + "<root>"), result);
    }

    @Test
    void prettyPrintIndentsTheElements() {
        String result = XmlHelper.prettyPrint("<root><child>text</child></root>");

        String nl = System.lineSeparator();
        assertEquals(DECLARATION + nl + "<root>" + nl + "  <child>text</child>" + nl + "</root>" + nl, result);
    }
}
