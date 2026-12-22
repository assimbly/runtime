package org.assimbly.dil.validation;

import net.sf.saxon.lib.ErrorReporter;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.lib.StandardErrorReporter;
import net.sf.saxon.lib.StandardURIResolver;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XsltCompiler;
import org.assimbly.dil.validation.saxon.SaxonConfiguration;
import org.assimbly.util.error.ValidationErrorMessage;

import javax.xml.transform.ErrorListener;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerException;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class XsltValidator {

    private static final String BASE = "";

    private final Processor saxonProcessor;

    public XsltValidator() {
        this.saxonProcessor = new Processor(new SaxonConfiguration());
    }

    public List<ValidationErrorMessage> validate(String url, String xsltBody) {
        // A stylesheet at a URL can import others from there; a body stands on its own
        saxonProcessor.setConfigurationProperty(Feature.ALLOWED_PROTOCOLS, url != null ? "http,https" : "");
        XsltCompiler xsltCompiler = saxonProcessor.newXsltCompiler();
        ValidationErrorListener errorListener = new ValidationErrorListener();
        ErrorReporter errorReporter = new StandardErrorReporter();
        xsltCompiler.setErrorReporter(errorReporter);

        try {
            Source source = getXsltSource(url, xsltBody);
            xsltCompiler.compile(source);
        } catch (TransformerException | SaxonApiException e) {
            errorListener.registerException(e);
        }

        return errorListener.errors;
    }

    private Source getXsltSource(String url, String xsltBody) throws TransformerException {
        if(url != null) {
            if (!url.regionMatches(true, 0, "http://", 0, 7) && !url.regionMatches(true, 0, "https://", 0, 8)) {
                throw new TransformerException("The URL of a stylesheet starts with http:// or https://");
            }
            URIResolver uriResolver = new StandardURIResolver();
            return uriResolver.resolve(url, BASE);
        } else {
            return new StreamSource(new StringReader(Objects.requireNonNullElse(xsltBody, "")));
        }
    }

    private static class ValidationErrorListener implements ErrorListener {

        protected final List<ValidationErrorMessage> errors = new ArrayList<>();

        public void registerException(Exception exception) {
            errors.add(new ValidationErrorMessage(exception.getMessage()));
        }

        @Override
        public void warning(TransformerException e) {
            registerException(e);
        }

        @Override
        public void error(TransformerException e) {
            registerException(e);
        }

        @Override
        public void fatalError(TransformerException e) {
            registerException(e);
        }
    }

}