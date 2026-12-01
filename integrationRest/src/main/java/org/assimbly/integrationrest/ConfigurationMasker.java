package org.assimbly.integrationrest;

import org.assimbly.util.EncryptionUtil;
import org.assimbly.util.helper.XmlHelper;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Locale;

/**
 * Masks secrets in a received flow (DIL) or route configuration, JSON or XML, so it can be logged.
 * Values of secret-looking names (password, token, ...) and secret-looking URI query parameters are masked
 * unless they are already ENC(...) encrypted; resource content (scripts, keys, certificates) is replaced by its length.
 */
final class ConfigurationMasker {

    static final String MASK = "******";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<String> SECRET_NAME_PARTS = List.of(
            "password", "passwd", "passphrase", "secret", "credential", "authorization",
            "privatekey", "accesskey", "apikey");

    private ConfigurationMasker() {
    }

    static String mask(String configuration) {
        if (configuration == null || configuration.isBlank()) {
            return configuration;
        }
        String trimmed = configuration.strip();
        if (trimmed.startsWith("<")) {
            return maskXml(trimmed);
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            return maskJson(trimmed);
        }
        return unreadable(configuration);
    }

    static boolean isSecretName(String name) {
        String normalized = name.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "").replace(".", "");
        return normalized.endsWith("token") || SECRET_NAME_PARTS.stream().anyMatch(normalized::contains);
    }

    private static String maskJson(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            maskJsonNode(root, "");
            return root.toPrettyString();
        } catch (JacksonException _) {
            // Not logged: the parse error message can quote the payload, and the install reports the error itself
            return unreadable(json);
        }
    }

    private static void maskJsonNode(JsonNode node, String parentName) {
        if (node instanceof ArrayNode arrayNode) {
            arrayNode.forEach(element -> maskJsonNode(element, parentName));
        } else if (node instanceof ObjectNode objectNode) {
            for (String name : List.copyOf(objectNode.propertyNames())) {
                JsonNode child = objectNode.get(name);
                if (isResourceContent(parentName, name)) {
                    String content = child.isString() ? child.stringValue() : child.toString();
                    objectNode.put(name, contentPlaceholder(content));
                } else if (child.isValueNode() && !child.isNull() && isSecretName(name)) {
                    objectNode.put(name, maskValue(child.asString()));
                } else if (child.isString() && "uri".equals(name)) {
                    objectNode.put(name, maskUriQuery(child.stringValue()));
                } else {
                    maskJsonNode(child, name);
                }
            }
        }
    }

    private static String maskXml(String xml) {
        Document document = XmlHelper.newDocument(xml);
        if (document == null) {
            return unreadable(xml);
        }
        maskElement(document.getDocumentElement(), "");
        return XmlHelper.prettyPrint(document);
    }

    private static void maskElement(Element element, String parentName) {
        String name = localName(element);
        maskAttributes(element);

        if (isResourceContent(parentName, name)) {
            element.setTextContent(contentPlaceholder(element.getTextContent()));
            return;
        }

        boolean hasChildElements = false;
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element childElement) {
                hasChildElements = true;
                maskElement(childElement, name);
            }
        }

        if (!hasChildElements && !element.getTextContent().isBlank()) {
            if (isSecretName(name)) {
                element.setTextContent(maskValue(element.getTextContent().strip()));
            } else if ("uri".equals(name)) {
                element.setTextContent(maskUriQuery(element.getTextContent()));
            }
        }
    }

    private static void maskAttributes(Element element) {
        NamedNodeMap attributes = element.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            Attr attribute = (Attr) attributes.item(i);
            String name = localName(attribute);
            if (isSecretName(name)) {
                attribute.setValue(maskValue(attribute.getValue()));
            } else if ("uri".equals(name)) {
                attribute.setValue(maskUriQuery(attribute.getValue()));
            }
        }
    }

    /** Masks secret query parameters, e.g. {@code sftp://host?username=u&password=p} keeps the username. */
    static String maskUriQuery(String uri) {
        int queryStart = uri.indexOf('?');
        if (queryStart < 0) {
            return uri;
        }
        StringBuilder masked = new StringBuilder(uri.substring(0, queryStart + 1));
        String[] parameters = uri.substring(queryStart + 1).split("&", -1);
        for (int i = 0; i < parameters.length; i++) {
            String parameter = parameters[i];
            int equals = parameter.indexOf('=');
            if (equals > 0 && isSecretName(parameter.substring(0, equals))) {
                parameter = parameter.substring(0, equals + 1) + maskValue(parameter.substring(equals + 1));
            }
            masked.append(i == 0 ? "" : "&").append(parameter);
        }
        return masked.toString();
    }

    private static String maskValue(String value) {
        boolean encrypted = value.startsWith(EncryptionUtil.ENCODE_PREFIX) && value.endsWith(")");
        return value.isEmpty() || encrypted ? value : MASK;
    }

    private static boolean isResourceContent(String parentName, String name) {
        return "resource".equals(parentName) && "content".equals(name);
    }

    private static String contentPlaceholder(String content) {
        return "[content masked, " + content.length() + " characters]";
    }

    private static String unreadable(String configuration) {
        return "[configuration not logged: not readable as JSON or XML, " + configuration.length() + " characters]";
    }

    private static String localName(Node node) {
        return node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
    }
}
