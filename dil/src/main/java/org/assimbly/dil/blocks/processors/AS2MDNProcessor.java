package org.assimbly.dil.blocks.processors;

import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.component.as2.api.entity.ApplicationEntity;
import org.apache.camel.component.as2.api.entity.DispositionNotificationMultipartReportEntity;
import org.apache.camel.component.as2.api.entity.MimeEntity;
import org.apache.camel.component.as2.api.entity.MultipartSignedEntity;
import org.apache.camel.component.as2.api.util.SigningUtils;
import org.apache.camel.component.as2.internal.AS2Constants;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.assimbly.dil.blocks.exceptions.AS2BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.Locale;
import java.util.Properties;
import java.util.Scanner;
import java.util.regex.Pattern;

/**
 * Reads the MDN the partner returned for an outbound AS2 message and sets its fields as AS2* headers.
 * Handles unsigned MDNs (multipart/report) and signed MDNs (multipart/signed around a multipart/report).
 * The body becomes the MDN as text, or what the partner answered instead, so the transaction log shows it.
 * Fails with an {@link AS2BusinessException} when the MDN says the partner did not process the message.
 */
public class AS2MDNProcessor implements Processor {

    private static final Logger log = LoggerFactory.getLogger(AS2MDNProcessor.class);

    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    /** Set by AS2KeyProcessor from the partner's public certificate. */
    static final String PARTNER_CERTIFICATE_HEADER = "CamelAs2.encryptingCertificateChain";

    static final String SIGNED_HEADER = "AS2MDN-Signed";
    static final String SIGNATURE_VALID_HEADER = "AS2MDN-Signature-Valid";
    static final String HTTP_STATUS_HEADER = "AS2HTTP-Status";
    static final String HTTP_CONTENT_TYPE_HEADER = "AS2HTTP-Content-Type";

    private static final int MAX_BODY_IN_ERROR = 500;

    @Override
    public void process(Exchange exchange) throws Exception {
        Object body = exchange.getIn().getBody();
        HttpResponse response = response(exchange);
        setHttpHeaders(exchange, response);

        // The body is set before the checks, so the transaction log shows the MDN also when a check fails
        if (body instanceof MultipartSignedEntity signedEntity) {
            exchange.getIn().setBody(signedPartText(signedEntity));
            MimeEntity signedPart = signedEntity.getSignedDataEntity();
            if (!(signedPart instanceof DispositionNotificationMultipartReportEntity reportEntity)) {
                fail(exchange, "The partner returned a signed message that is not an MDN: the signed part is "
                        + describe(signedPart));
                return;
            }
            log.debug("Received a signed MDN");
            exchange.getIn().setHeader(SIGNED_HEADER, true);
            // The MDN fields are read first, so the flow's error handling has them whichever check fails
            readMdnHeaders(exchange, reportEntity);
            checkSignature(exchange, signedEntity);
            checkDisposition(exchange);
        } else if (body instanceof DispositionNotificationMultipartReportEntity reportEntity) {
            log.debug("Received an unsigned MDN");
            exchange.getIn().setBody(text(reportEntity));
            exchange.getIn().setHeader(SIGNED_HEADER, false);
            readMdnHeaders(exchange, reportEntity);
            checkDisposition(exchange);
        } else {
            String answer = response instanceof ClassicHttpResponse classicResponse
                    ? readText(classicResponse.getEntity()) : null;
            if (answer != null) {
                exchange.getIn().setBody(answer);
            }
            fail(exchange, "The partner did not return an MDN. " + describeResponse(response, answer));
        }
    }

    private static HttpResponse response(Exchange exchange) {
        HttpCoreContext context = exchange.getProperty(AS2Constants.AS2_INTERCHANGE, HttpCoreContext.class);
        return context == null ? null : context.getResponse();
    }

    private static void setHttpHeaders(Exchange exchange, HttpResponse response) {
        if (response == null) {
            return;
        }
        exchange.getIn().setHeader(HTTP_STATUS_HEADER, response.getCode());
        Header contentType = response.getFirstHeader("Content-Type");
        if (contentType != null) {
            exchange.getIn().setHeader(HTTP_CONTENT_TYPE_HEADER, contentType.getValue());
        }
    }

    /** The signed part as the partner sent it: the MDN report, without the signature. */
    private static String signedPartText(MultipartSignedEntity signedEntity) throws IOException {
        byte[] signedContent = signedEntity.getSignedDataContent();
        return signedContent == null ? null : new String(signedContent, StandardCharsets.UTF_8);
    }

    private static String text(HttpEntity entity) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        entity.writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Checks the signature against the partner's certificate, which the step has when it encrypts. Without it
     * the MDN is accepted unchecked, as the partner's signature cannot be verified.
     */
    private void checkSignature(Exchange exchange, MultipartSignedEntity signedEntity) throws AS2BusinessException {
        Certificate[] partnerCertificates = exchange.getIn().getHeader(PARTNER_CERTIFICATE_HEADER, Certificate[].class);
        if (partnerCertificates == null || partnerCertificates.length == 0) {
            log.debug("No partner certificate on the step, so the MDN signature is not checked");
            return;
        }
        boolean valid = SigningUtils.isValid(signedEntity, partnerCertificates);
        exchange.getIn().setHeader(SIGNATURE_VALID_HEADER, valid);
        if (!valid) {
            throw failed("The signature of the partner's MDN does not match the partner's certificate");
        }
        log.debug("MDN signature is valid");
    }

    private void readMdnHeaders(
            Exchange exchange,
            DispositionNotificationMultipartReportEntity reportEntity)
            throws IOException, MessagingException {

        InputStream inputStream = reportEntity.getContent();

        Properties props = new Properties();
        Session session = Session.getDefaultInstance(props, null);

        MimeMessage mimeMessage = new MimeMessage(session, inputStream);
        MimeMultipart mimeMultipart = (MimeMultipart) mimeMessage.getContent();

        if (mimeMultipart != null && mimeMultipart.getCount() > 1) {
            BodyPart bodyPart = mimeMultipart.getBodyPart(1);

            String mdnText;
            try (Scanner scanner = new Scanner(
                    bodyPart.getInputStream(),
                    StandardCharsets.UTF_8).useDelimiter("\\A")) {

                mdnText = scanner.hasNext() ? scanner.next() : "";
            }

            setMdnHeader(exchange, mdnText);
        } else {
            log.warn("MDN has no disposition notification part");
        }
    }

    private void checkDisposition(Exchange exchange) throws AS2BusinessException {
        String disposition = exchange.getIn().getHeader("AS2Disposition", String.class);
        log.debug("MDN disposition: {}, original message id: {}, MIC: {}",
                disposition,
                exchange.getIn().getHeader("AS2Original-Message-ID"),
                exchange.getIn().getHeader("AS2Received-Content-MIC"));
        // The partner's disposition stays in the AS2Disposition header for the flow's error handling
        if (disposition == null) {
            throw failed("The partner's MDN has no disposition");
        }
        String type = dispositionType(disposition);
        if (type.startsWith("processed/warning")) {
            log.warn("The partner processed the message with a warning: {}", disposition);
        } else if (!type.equals("processed")) {
            throw failed("The partner did not process the message: " + disposition);
        }
    }

    /** The part after "action-mode/sending-mode;", such as processed, processed/error: ... or failed/failure: ... */
    private static String dispositionType(String disposition) {
        return disposition.substring(disposition.indexOf(';') + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static AS2BusinessException failed(String message) {
        log.warn(message);
        return new AS2BusinessException(message);
    }

    private void setMdnHeader(Exchange exchange, String mdnText) {
        for (String line : mdnText.split("\\r?\\n")) {
            line = line.trim();

            String[] parts = line.split(":", 2);
            if (line.isEmpty() || parts.length != 2) {
                continue;
            }

            String key = "AS2"
                    + WHITESPACE_PATTERN.matcher(parts[0].trim()).replaceAll("-");

            String value = parts[1].trim();

            exchange.getIn().setHeader(key, value);
        }
    }

    private void fail(Exchange exchange, String message) throws AS2BusinessException {
        log.warn(message);
        exchange.getIn().setHeader("AS2Disposition", "NOT-PROCESSED");
        throw new AS2BusinessException(message);
    }

    /** The HTTP status, content type and start of the text the partner answered with. */
    private String describeResponse(HttpResponse response, String text) {
        if (response == null) {
            return "No HTTP response is available.";
        }

        StringBuilder description = new StringBuilder("HTTP status: ")
                .append(response.getCode());
        if (response.getReasonPhrase() != null) {
            description.append(' ').append(response.getReasonPhrase());
        }
        Header contentType = response.getFirstHeader("Content-Type");
        description.append(", content type: ").append(contentType == null ? "none" : contentType.getValue());

        if (text != null && !text.isBlank()) {
            String start = text.length() > MAX_BODY_IN_ERROR ? text.substring(0, MAX_BODY_IN_ERROR) + "..." : text;
            description.append(", body: ").append(start.strip());
        }
        return description.toString();
    }

    private String readText(HttpEntity entity) {
        if (entity == null) {
            return null;
        }
        try {
            if (entity instanceof ApplicationEntity applicationEntity) {
                Object message = applicationEntity.getEdiMessage();
                if (message instanceof InputStream stream) {
                    return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                }
                return message == null ? null : message.toString();
            }
            if (entity.isRepeatable()) {
                return EntityUtils.toString(entity, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            log.debug("Could not read the response body", e);
        }
        return null;
    }

    private String describe(Object entity) {
        if (entity == null) {
            return "empty";
        }
        if (entity instanceof HttpEntity httpEntity && httpEntity.getContentType() != null) {
            return httpEntity.getContentType();
        }
        return entity.getClass().getSimpleName();
    }

}
