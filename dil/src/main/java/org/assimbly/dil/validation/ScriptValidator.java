package org.assimbly.dil.validation;

import io.joltcommunity.jolt.exception.SpecException;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.Expression;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.xslt.XsltUriResolver;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.ExchangeHelper;
import org.assimbly.dil.blocks.beans.UuidExtensionFunction;
import org.assimbly.dil.validation.beans.script.EvaluationRequest;
import org.assimbly.dil.validation.beans.script.EvaluationResponse;
import org.assimbly.dil.validation.beans.script.ExchangeDto;
import org.assimbly.dil.validation.beans.script.ScriptDto;
import org.assimbly.dil.validation.scripts.ExchangeMarshaller;
import org.assimbly.sandbox.executors.GroovySandboxExecutor;
import org.codehaus.groovy.control.CompilationFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Runs a script once on a sample message, the way the Script Step's kamelet (kamelets/{language}-script.kamelet.yaml)
 * runs it in a Flow, and answers with the resulting body or the error.
 */
public class ScriptValidator {

    protected Logger log = LoggerFactory.getLogger(getClass());

    /** Script Step languages that the kamelet runs as a Camel language with setBody, by the Camel language name. */
    private static final Map<String, String> CAMEL_LANGUAGES = Map.of(
            "datasonnet", "datasonnet",
            "jactl", "jactl",
            "javascript", "js",
            "js", "js",
            "python", "python3",
            "simple", "simple"
    );

    /** The endpoints and template headers of the jslt-script and xslt-script kamelets. */
    private static final String JSLT_URI = "jslt:script?allowTemplateFromHeader=true";
    private static final String JSLT_HEADER = "CamelJsltString";
    private static final String XSLT_PLACEHOLDER = "xslt/script-placeholder.xsl";
    private static final String XSLT_URI = "xslt-saxon:" + XSLT_PLACEHOLDER + "?allowTemplateFromHeader=true&saxonExtensionFunctions=#uuid-function&uriResolver=#stylesheet-resolver";
    private static final String XSLT_HEADER = "CamelXsltStylesheet";

    /** The jolt-script kamelet's endpoint, which reads its spec from a resource URI in the header (see templateOf). */
    private static final String JOLT_URI = "jolt:script?allowTemplateFromHeader=true&inputType=JsonString&outputType=JsonString";
    private static final String JOLT_HEADER = "CamelJoltResourceUri";

    /**
     * The velocity-action and mustache-action kamelets render the Step's template, saved as a resource; here the
     * template comes in a header instead, so the placeholder resource is never read.
     */
    private static final String VELOCITY_URI = "velocity:script-placeholder.vm?allowTemplateFromHeader=true&propertiesFile=velocity-secure.properties";
    private static final String VELOCITY_HEADER = "CamelVelocityTemplate";
    private static final String MUSTACHE_URI = "mustache:script-placeholder.mustache?allowTemplateFromHeader=true";
    private static final String MUSTACHE_HEADER = "CamelMustacheTemplate";

    /** The languages run by sending the message to their component with the script as template header. */
    private static final Map<String, TemplateEndpoint> TEMPLATE_LANGUAGES = Map.of(
            "jslt", new TemplateEndpoint(JSLT_URI, JSLT_HEADER),
            "jolt", new TemplateEndpoint(JOLT_URI, JOLT_HEADER),
            "xslt", new TemplateEndpoint(XSLT_URI, XSLT_HEADER),
            "velocity", new TemplateEndpoint(VELOCITY_URI, VELOCITY_HEADER),
            "mustache", new TemplateEndpoint(MUSTACHE_URI, MUSTACHE_HEADER)
    );

    private record TemplateEndpoint(String uri, String header) {}

    public EvaluationResponse validate(EvaluationRequest evaluationRequest) {

        if (evaluationRequest == null) {
            return createBadRequestResponse(null,"Empty requests aren't allowed");
        }
        if (evaluationRequest.getScript() == null || evaluationRequest.getExchange() == null) {
            return createBadRequestResponse(evaluationRequest.getExchange(),"Empty requests aren't allowed");
        }

        ScriptDto scriptDto = evaluationRequest.getScript();
        ExchangeDto exchangeDto = evaluationRequest.getExchange();

        if (scriptDto.getScript() == null) {
            return createBadRequestResponse(exchangeDto, "Script body cannot be null");
        }

        String language = scriptDto.getLanguage() == null ? "" : scriptDto.getLanguage().toLowerCase(Locale.ROOT);
        if (!language.equals("groovy") && !TEMPLATE_LANGUAGES.containsKey(language) && !CAMEL_LANGUAGES.containsKey(language)) {
            return createBadRequestResponse(exchangeDto, "Unsupported scripting language: '" + scriptDto.getLanguage() + "'");
        }

        if (exchangeDto.getBody() == null && (language.equals("jslt") || language.equals("jolt") || language.equals("xslt"))) {
            String format = language.equals("xslt") ? "XML" : "JSON";
            return createBadRequestResponse(exchangeDto, language.toUpperCase(Locale.ROOT) + " transforms the message body, and there is none: give a sample body in " + format + " to try the script.");
        }

        try (CamelContext context = new DefaultCamelContext()) {
            context.getRegistry().bind("uuid-function", new UuidExtensionFunction());
            // A stylesheet that is tried reads no files or URLs
            context.getRegistry().bind("stylesheet-resolver", new XsltUriResolver(context, XSLT_PLACEHOLDER, Set.of()));
            context.start();

            Exchange exchange = ExchangeMarshaller.unmarshall(exchangeDto, context);

            if (language.equals("groovy")) {
                GroovySandboxExecutor.execute(scriptDto.getScript(), exchange);
            } else if (TEMPLATE_LANGUAGES.containsKey(language)) {
                TemplateEndpoint endpoint = TEMPLATE_LANGUAGES.get(language);
                transform(context, exchange, endpoint.uri(), endpoint.header(), templateOf(language, scriptDto.getScript()));
            } else {
                evaluate(context, exchange, CAMEL_LANGUAGES.get(language), scriptDto.getScript());
            }

            return createOKRequestResponse(ExchangeMarshaller.marshall(exchange), exchange.getIn().getBody(String.class));

        } catch (Exception e) {
            log.warn("Invalid {} script: {}", language, e.getMessage());
            return createBadRequestResponse(exchangeDto, describe(e));
        }
    }

    /** What the kamelet's setBody does: the script's result becomes the body. */
    private void evaluate(CamelContext context, Exchange exchange, String camelLanguage, String script) {
        Expression expression = context.resolveLanguage(camelLanguage).createExpression(script);
        expression.init(context);
        exchange.getIn().setBody(expression.evaluate(exchange, Object.class));
        if (exchange.getException() != null) {
            throw new IllegalStateException(exchange.getException().getMessage(), exchange.getException());
        }
    }

    /**
     * The template header's value. The JOLT component reads a spec only from a resource URI, so the jolt-script
     * kamelet hands it over as a base64: resource; the others take the script itself.
     */
    private static String templateOf(String language, String script) {
        if (language.equals("jolt")) {
            return "base64:" + Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
        }
        return script;
    }

    /** What the jslt-script, jolt-script, xslt-script, velocity-action and mustache-action kamelets do: send the message to the component with the script as template header. */
    private void transform(CamelContext context, Exchange exchange, String uri, String templateHeader, String script) throws Exception {
        exchange.getIn().setHeader(templateHeader, script);
        try (ProducerTemplate template = context.createProducerTemplate()) {
            template.send(uri, exchange);
        }
        // The XSLT component answers on the OUT message; the next Step of a Flow reads it as IN.
        ExchangeHelper.prepareOutToIn(exchange);
        exchange.getIn().removeHeader(templateHeader);
        if (exchange.getException() != null) {
            throw exchange.getException();
        }
    }

    /** The error as the script's author needs it: what the language reported, not the layers of Camel around it. */
    private static String describe(Exception e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            // A JOLT SpecException says what is wrong with the spec; its cause can be as bare as a ClassNotFoundException naming the unknown operation.
            if (root instanceof CompilationFailedException || root instanceof SpecException) {
                break;
            }
            root = root.getCause();
        }
        String message = root.getMessage();
        if (message == null || message.isBlank()) {
            message = root.getClass().getSimpleName();
        }
        if (root instanceof CompilationFailedException) {
            return "Syntax Error: " + message;
        }
        if (root instanceof SecurityException) {
            return "Security Error: " + message;
        }
        return message;
    }

    private EvaluationResponse createOKRequestResponse(ExchangeDto exchange, String message) {
        return new EvaluationResponse(exchange, message, 1);
    }

    private EvaluationResponse createBadRequestResponse(ExchangeDto exchange, String message) {
        return new EvaluationResponse(exchange, message, -1);
    }
}
