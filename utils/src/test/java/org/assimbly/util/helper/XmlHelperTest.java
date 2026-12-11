package org.assimbly.util.helper;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// Expected output is what 5.x (Saxon) wrote for the same input.
class XmlHelperTest {

    private static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";

    @Test
    void prettyPrintWritesTheDeclarationWithoutStandalone() {
        String result = XmlHelper.prettyPrint(XmlHelper.newDocument(
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?><root><child>text</child></root>"));

        assertFalse(result.contains("standalone"), result);
        assertTrue(result.startsWith(DECLARATION + "<root>"), result);
    }

    @Test
    void prettyPrintIndentsWithThreeSpaces() {
        String result = XmlHelper.prettyPrint("<r><a><b>x</b></a><c/></r>");

        assertEquals(DECLARATION + """
                <r>
                   <a>
                      <b>x</b>
                   </a>
                   <c/>
                </r>
                """, result);
    }

    @Test
    void prettyPrintReplacesTheIndentationOfIndentedInput() {
        String result = XmlHelper.prettyPrint("<r>\r\n    <a>\n        <b>x</b>\n    </a>\n</r>\n");

        assertEquals(DECLARATION + """
                <r>
                   <a>
                      <b>x</b>
                   </a>
                </r>
                """, result);
    }

    @Test
    void prettyPrintKeepsMixedContentOnOneLine() {
        String result = XmlHelper.prettyPrint("<r><p>Text <b>bold</b> end</p><q><b>bold</b> <i>it</i></q></r>");

        assertEquals(DECLARATION + """
                <r>
                   <p>Text <b>bold</b> end</p>
                   <q>
                      <b>bold</b>
                      <i>it</i>
                   </q>
                </r>
                """, result);
    }

    @Test
    void prettyPrintPutsCommentsAndProcessingInstructionsOnTheirOwnLine() {
        String result = XmlHelper.prettyPrint("<r><!-- note --><a>x</a><?pi data?></r>");

        assertEquals(DECLARATION + """
                <r>
                   <!-- note -->
                   <a>x</a>
                   <?pi data?>
                </r>
                """, result);
    }

    @Test
    void prettyPrintPutsCommentsAroundTheRootElementOnTheirOwnLine() {
        String result = XmlHelper.prettyPrint("<!-- top --><r><a/></r><!-- end -->");

        assertEquals(DECLARATION + """
                <!-- top -->
                <r>
                   <a/>
                </r>
                <!-- end -->
                """, result);
    }

    @Test
    void prettyPrintKeepsNamespaces() {
        String result = XmlHelper.prettyPrint("<r xmlns=\"urn:x\"><a:x xmlns:a=\"urn:a\"><a:y>1</a:y></a:x></r>");

        assertEquals(DECLARATION + """
                <r xmlns="urn:x">
                   <a:x xmlns:a="urn:a">
                      <a:y>1</a:y>
                   </a:x>
                </r>
                """, result);
    }

    @Test
    void prettyPrintKeepsTheWhitespaceValueOfAnElement() {
        String result = XmlHelper.prettyPrint("<r><blank>  </blank><e></e></r>");

        assertEquals(DECLARATION + """
                <r>
                   <blank>  </blank>
                   <e/>
                </r>
                """, result);
    }

    @Test
    void prettyPrintKeepsTheWhitespaceUnderXmlSpacePreserve() {
        String xml = "<root xml:space=\"preserve\">\n <a/>\n <b/>\n</root>";

        assertEquals(DECLARATION + xml + "\n", XmlHelper.prettyPrint(xml));
    }

    @Test
    void prettyPrintLeavesTheCallersDocumentAsItIs() {
        Document document = XmlHelper.newDocument("<r>\n  <a/>\n</r>");

        XmlHelper.prettyPrint(document);

        assertEquals("\n  ", document.getDocumentElement().getFirstChild().getNodeValue());
    }
}
