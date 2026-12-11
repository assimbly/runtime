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

    @Test
    void prettyPrintReplacesTheIndentationOfIndentedInput() {
        String result = XmlHelper.prettyPrint("<root>\n    <child>\n        <name>text</name>\n    </child>\n</root>\n");

        String nl = System.lineSeparator();
        assertEquals(DECLARATION + nl + "<root>" + nl + "  <child>" + nl + "    <name>text</name>" + nl + "  </child>" + nl + "</root>" + nl, result);
    }

    @Test
    void prettyPrintKeepsTheWhitespaceValueOfAnElement() {
        String result = XmlHelper.prettyPrint("<root>\n  <blank>  </blank>\n</root>");

        assertTrue(result.contains("<blank>  </blank>"), result);
    }

    @Test
    void prettyPrintKeepsTheWhitespaceUnderXmlSpacePreserve() {
        String xml = "<root xml:space=\"preserve\">\n <a/>\n <b/>\n</root>";

        String result = XmlHelper.prettyPrint(xml);

        assertTrue(result.replace(System.lineSeparator(), "\n").contains(xml), result);
    }
}
