package org.assimbly.util.helper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class XmlHelper {

    private static final Logger log =
            LoggerFactory.getLogger("org.assimbly.util.helper.XmlHelper");

    private static final String INVALID_CHAR_REGEX = "[^A-Za-z0-9_.-]";
    private static final String INVALID_START_REGEX = "^([0-9.-]|(?i)xml).*";

    private static final Pattern INVALID_CHAR_PATTERN =
            Pattern.compile(INVALID_CHAR_REGEX);

    private static final Pattern INVALID_START_PATTERN =
            Pattern.compile(INVALID_START_REGEX);

    // Always 1.0 and UTF-8, as in 5.x: prettyPrint returns a String, which is sent in the exchange charset (UTF-8 by default).
    private static final String XML_DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";

    // As 5.x (Saxon) wrote it, on every platform.
    private static final String INDENT = "   ";
    private static final String NEW_LINE = "\n";

    private XmlHelper() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Creates a new empty XML document.
     */
    public static Document newDocument() {
        try {
            DocumentBuilderFactory factory = createSecureDocumentBuilderFactory();
            DocumentBuilder builder = factory.newDocumentBuilder();

            return builder.newDocument();
        } catch (ParserConfigurationException e) {
            log.error(e.getMessage(), e);
        }

        return null;
    }

    /**
     * Parses XML into a DOM document.
     * External entities and external DTDs are disabled to prevent XXE attacks.
     */
    public static Document newDocument(String xml) {
        if (xml == null) {
            return null;
        }

        try {
            DocumentBuilderFactory factory = createSecureDocumentBuilderFactory();
            DocumentBuilder builder = factory.newDocumentBuilder();

            return builder.parse(
                    new InputSource(new StringReader(xml))
            );
        } catch (SAXException | IOException | ParserConfigurationException e) {
            log.error(e.getMessage(), e);
        }

        return null;
    }

    public static List<Element> getChildrenByTagName(Element parent, String name) {
        List<Element> nodeList = new ArrayList<>();

        for (Node child = parent.getFirstChild();
             child != null;
             child = child.getNextSibling()) {

            if (child.getNodeType() == Node.ELEMENT_NODE
                    && name.equals(child.getNodeName())) {
                nodeList.add((Element) child);
            }
        }

        return nodeList;
    }

    public static void mergeIn(Document original, Document addition) {
        Node copy = original.importNode(addition.getFirstChild(), true);

        original.getFirstChild().appendChild(copy);

    }

    /**
     * Converts a DOM node to formatted XML, indented with 3 spaces and "\n" line breaks as in 5.x.
     */
    public static String prettyPrint(Node doc) {
        if (doc == null) {
            return null;
        }

        StringWriter writer = new StringWriter();
        StreamResult result = new StreamResult(writer);

        try {
            TransformerFactory factory = createSecureTransformerFactory();
            Transformer transformer = factory.newTransformer();

            transformer.setOutputProperty(OutputKeys.METHOD, "xml");

            // The JDK transformer adds standalone="no" to its own declaration, so prettyPrint writes its own.
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");

            // Indented here, not by the JDK transformer: that one splits mixed content over lines
            // and indents the indentation the input already has. On a copy, to leave the caller's node as it is.
            Node copy = doc.cloneNode(true);
            indent(copy, 0);

            // A document holds no text, so it can't hold the line break between a comment and the root element:
            // each node at its top is written on its own line.
            List<Node> nodes = new ArrayList<>();
            if (copy.getNodeType() == Node.DOCUMENT_NODE) {
                for (Node child = copy.getFirstChild(); child != null; child = child.getNextSibling()) {
                    nodes.add(child);
                }
            } else {
                nodes.add(copy);
            }

            for (int i = 0; i < nodes.size(); i++) {
                if (i > 0) {
                    writer.write(NEW_LINE);
                }
                transformer.transform(new DOMSource(nodes.get(i)), result);
            }

            // The JDK serializer writes each line break in text as the platform line separator.
            String xml = writer.toString().replace(System.lineSeparator(), NEW_LINE);

            return XML_DECLARATION + NEW_LINE + xml + NEW_LINE;
        } catch (TransformerException e) {
            log.error(e.getMessage(), e);
        }

        return writer.toString();
    }

    /**
     * Puts each child element, comment and processing instruction on its own line, one level deeper than its parent,
     * replacing the whitespace that separated them. Mixed content (text or CDATA next to elements),
     * whitespace-only values and everything under xml:space="preserve" stay as they are.
     */
    private static void indent(Node parent, int depth) {
        if (parent instanceof Element element && "preserve".equals(element.getAttribute("xml:space"))) {
            return;
        }

        List<Node> blankTexts = new ArrayList<>();
        List<Node> markup = new ArrayList<>();

        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            switch (child.getNodeType()) {
                case Node.ELEMENT_NODE, Node.COMMENT_NODE, Node.PROCESSING_INSTRUCTION_NODE -> markup.add(child);
                case Node.TEXT_NODE -> {
                    if (child.getNodeValue().isBlank()) {
                        blankTexts.add(child);
                    } else {
                        return;
                    }
                }
                case Node.CDATA_SECTION_NODE -> {
                    return;
                }
                default -> { }
            }
        }

        // A document holds no text, so only what is under its root element gets indented here.
        if (parent.getNodeType() == Node.DOCUMENT_NODE) {
            markup.forEach(child -> indent(child, depth));
            return;
        }

        if (markup.isEmpty()) {
            return;
        }

        blankTexts.forEach(parent::removeChild);

        Document document = parent.getOwnerDocument();
        String childIndent = NEW_LINE + INDENT.repeat(depth + 1);

        for (Node child : markup) {
            parent.insertBefore(document.createTextNode(childIndent), child);
            indent(child, depth + 1);
        }

        parent.appendChild(document.createTextNode(NEW_LINE + INDENT.repeat(depth)));
    }

    /**
     * Parses and pretty-prints XML.
     */
    public static String prettyPrint(String xml) {
        if (xml == null) {
            return null;
        }

        Document doc = null;

        try {
            DocumentBuilderFactory factory = createSecureDocumentBuilderFactory();
            DocumentBuilder builder = factory.newDocumentBuilder();

            doc = builder.parse(
                    new InputSource(new StringReader(xml))
            );
        } catch (ParserConfigurationException | SAXException | IOException e) {
            log.error(e.getMessage(), e);
        }

        return prettyPrint(doc);
    }

    /**
     * Parses and pretty-prints XML, allowing parsing exceptions to propagate.
     */
    public static String prettyPrintWithPossibleException(String xml) throws Exception {
        DocumentBuilderFactory factory = createSecureDocumentBuilderFactory();
        DocumentBuilder builder = factory.newDocumentBuilder();

        Document doc = builder.parse(
                new InputSource(new StringReader(xml))
        );

        return prettyPrint(doc);
    }

    public static boolean hasInvalidXml(String input) {
        // Check for invalid characters.
        if (INVALID_CHAR_PATTERN.matcher(input).find()) {
            return true;
        }

        // Check for invalid starting patterns.
        return INVALID_START_PATTERN.matcher(input).matches();
    }

    /**
     * Creates a securely configured DocumentBuilderFactory.
     * Prevents XML External Entity (XXE) attacks and external DTD access.
     */
    private static DocumentBuilderFactory createSecureDocumentBuilderFactory()
            throws ParserConfigurationException {

        DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();

        factory.setNamespaceAware(true);

        // Disallow DOCTYPE declarations completely.
        factory.setFeature(
                "http://apache.org/xml/features/disallow-doctype-decl",
                true
        );

        // Disable external general entities.
        factory.setFeature(
                "http://xml.org/sax/features/external-general-entities",
                false
        );

        // Disable external parameter entities.
        factory.setFeature(
                "http://xml.org/sax/features/external-parameter-entities",
                false
        );

        // Do not expand entity references.
        factory.setExpandEntityReferences(false);

        // Disable external DTD/schema access when supported by the JAXP provider.
        // Apache Xerces (e.g. exist-db xercesImpl on the runtime classpath) does not
        // recognize these attributes and throws IllegalArgumentException.
        setAttributeIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        setAttributeIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

        return factory;
    }

    /**
     * Creates a securely configured TransformerFactory.
     * Prevents external DTDs and stylesheets from being accessed.
     */
    private static TransformerFactory createSecureTransformerFactory()
            throws TransformerException {

        // JDK transformer, because Saxon drops CDATA sections.
        TransformerFactory factory = TransformerFactory.newDefaultInstance();

        // Enable secure XML processing.
        factory.setFeature(
                XMLConstants.FEATURE_SECURE_PROCESSING,
                true
        );

        // Same as DocumentBuilderFactory: not all TransformerFactory providers
        // support these JAXP attributes (ignore when unsupported).
        setAttributeIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        setAttributeIfSupported(factory, XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");

        return factory;
    }

    private static void setAttributeIfSupported(
            DocumentBuilderFactory factory,
            String name,
            Object value
    ) {
        try {
            factory.setAttribute(name, value);
        } catch (IllegalArgumentException e) {
            log.debug("DocumentBuilderFactory does not support attribute {}: {}", name, e.getMessage());
        }
    }

    private static void setAttributeIfSupported(
            TransformerFactory factory,
            String name,
            Object value
    ) {
        try {
            factory.setAttribute(name, value);
        } catch (IllegalArgumentException e) {
            log.debug("TransformerFactory does not support attribute {}: {}", name, e.getMessage());
        }
    }
}
