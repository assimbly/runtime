package org.assimbly.dil.blocks.connections.auth;

import org.assimbly.util.Settings;
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.io.EndPoint;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.util.Callback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Jetty handler that enforces mutual TLS for the path of an HTTPS source.
 *
 * The TLS connector requests (but doesn't require) a client certificate, because the port is shared by all flows.
 * This handler validates the client certificate for the path of one flow against the trusted certificates of its connection.
 *
 * Behind a proxy that terminates TLS, such as nginx, the caller's certificate isn't part of the runtime's TLS handshake.
 * The proxy then proves that the caller holds the private key and passes the certificate on in the header that
 * {@link Settings#MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER} names. That header is only read on a connection on which the
 * proxy presents its own client certificate, one of {@link Settings#MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES}. On any other
 * connection the certificate of the TLS handshake is the caller's, so a caller past the proxy can't forge the header.
 * Every request without an accepted certificate gets the same 403, so a caller can't find out what a flow accepts.
 */
public class MutualTlsHandler extends Handler.Wrapper {

    private static final Logger log = LoggerFactory.getLogger(MutualTlsHandler.class);

    private static final String REJECTED = "Client certificate not accepted";

    // Camel adds handlers to the (shared) Jetty server, but doesn't remove them when a flow stops.
    // Reusing one instance per connection makes sure a restarted flow updates the existing handler instead of adding a second one.
    private static final Map<String, MutualTlsHandler> HANDLERS = new ConcurrentHashMap<>();

    private final String connectionId;

    private volatile String path;
    private volatile boolean matchOnUriPrefix;
    private volatile String certificateHeader;
    private volatile Set<String> trustedProxyFingerprints = Set.of();
    private final AtomicReference<X509TrustManager> trustManager = new AtomicReference<>();

    private MutualTlsHandler(String connectionId) {
        this.connectionId = connectionId;
    }

    public static MutualTlsHandler getInstance(String connectionId) {
        return HANDLERS.computeIfAbsent(connectionId, MutualTlsHandler::new);
    }

    public void configure(String path, boolean matchOnUriPrefix, X509TrustManager trustManager) {
        configure(path, matchOnUriPrefix, trustManager,
                Settings.get(Settings.MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER),
                Settings.get(Settings.MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES));
    }

    void configure(String path, boolean matchOnUriPrefix, X509TrustManager trustManager, String certificateHeader, String trustedProxyCertificates) {
        String header = certificateHeader == null || certificateHeader.isBlank() ? null : certificateHeader.strip();
        Set<String> fingerprints = parseFingerprints(trustedProxyCertificates);
        if (header != null && fingerprints.isEmpty()) {
            log.warn("Mutual TLS for connection {}: {} is set but {} isn't, so the client certificate header is never read",
                    connectionId, Settings.MUTUAL_TLS_CLIENT_CERTIFICATE_HEADER, Settings.MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES);
        }
        this.path = normalizePath(path);
        this.matchOnUriPrefix = matchOnUriPrefix;
        this.certificateHeader = header;
        this.trustedProxyFingerprints = fingerprints;
        this.trustManager.set(trustManager);
    }

    // Lower-case hex without colons; an entry that isn't a SHA-256 fingerprint is left out
    static Set<String> parseFingerprints(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(","))
                .map(entry -> entry.replace(":", "").strip().toLowerCase())
                .filter(entry -> !entry.isEmpty())
                .filter(entry -> {
                    boolean valid = entry.matches("[0-9a-f]{64}");
                    if (!valid) {
                        log.warn("Mutual TLS: '{}' in {} isn't a SHA-256 fingerprint and is ignored", entry, Settings.MUTUAL_TLS_TRUSTED_PROXY_CERTIFICATES);
                    }
                    return valid;
                })
                .collect(Collectors.toUnmodifiableSet());
    }

    static String fingerprint(X509Certificate certificate) throws CertificateException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (NoSuchAlgorithmException e) {
            throw new CertificateException(e);
        }
    }

    @Override
    public boolean handle(Request request, Response response, Callback callback) throws Exception {

        X509TrustManager currentTrustManager = trustManager.get();

        if (currentTrustManager == null || !isProtectedPath(request.getHttpURI().getCanonicalPath())) {
            return super.handle(request, response, callback);
        }

        String requestPath = request.getHttpURI().getPath();

        X509Certificate[] chain;
        try {
            chain = clientCertificate(request);
        } catch (CertificateException e) {
            log.warn("Mutual TLS for connection {}: request to {} rejected, the client certificate can't be read. Reason: {}",
                    connectionId, requestPath, e.getMessage());
            return reject(request, response, callback);
        }

        if (chain == null || chain.length == 0) {
            log.warn("Mutual TLS for connection {}: request to {} rejected, no client certificate provided", connectionId, requestPath);
            return reject(request, response, callback);
        }

        try {
            currentTrustManager.checkClientTrusted(chain, chain[0].getPublicKey().getAlgorithm());
            // a trusted certificate that is itself a trust anchor (pinned) isn't checked for its dates by the trust manager
            chain[0].checkValidity();
        } catch (CertificateException e) {
            log.warn("Mutual TLS for connection {}: request to {} rejected, client certificate subject={} issuer={} is not trusted. Reason: {}",
                    connectionId, requestPath, chain[0].getSubjectX500Principal(), chain[0].getIssuerX500Principal(), e.getMessage());
            return reject(request, response, callback);
        }

        return super.handle(request, response, callback);

    }

    private static boolean reject(Request request, Response response, Callback callback) {
        Response.writeError(request, response, callback, HttpStatus.FORBIDDEN_403, REJECTED);
        return true;
    }

    // The certificate of the runtime's own TLS handshake, unless that is the trusted proxy's:
    // then the caller's certificate that the proxy passed on in the header
    private X509Certificate[] clientCertificate(Request request) throws CertificateException {

        X509Certificate[] peerCertificates = null;
        if (request.getAttribute(EndPoint.SslSessionData.ATTRIBUTE) instanceof EndPoint.SslSessionData sslSessionData) {
            peerCertificates = sslSessionData.peerCertificates();
        }
        if (peerCertificates == null || peerCertificates.length == 0) {
            return null;
        }

        String header = certificateHeader;
        if (header == null || !trustedProxyFingerprints.contains(fingerprint(peerCertificates[0]))) {
            return peerCertificates;
        }

        List<String> values = request.getHeaders().getValuesList(header);
        if (values.size() > 1) {
            throw new CertificateException("header " + header + " is sent more than once");
        }
        if (values.isEmpty() || values.get(0).isBlank()) {
            return null;
        }

        return parseCertificates(values.get(0));

    }

    // The URL-encoded PEM that nginx's $ssl_client_escaped_cert gives
    static X509Certificate[] parseCertificates(String escapedPem) throws CertificateException {

        String pem;
        try {
            // a + is part of base64, not an encoded space
            pem = URLDecoder.decode(escapedPem.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new CertificateException("not URL-encoded", e);
        }

        java.util.Collection<? extends Certificate> certificates = CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
        if (certificates.isEmpty()) {
            throw new CertificateException("no certificate found");
        }

        return certificates.stream().map(X509Certificate.class::cast).toArray(X509Certificate[]::new);

    }

    private boolean isProtectedPath(String requestPath) {

        if (requestPath == null) {
            return false;
        }

        String normalizedRequestPath = normalizePath(requestPath);

        if (matchOnUriPrefix) {
            return normalizedRequestPath.equals(path) || normalizedRequestPath.startsWith(path + "/");
        }

        return normalizedRequestPath.equals(path);

    }

    // Removes the trailing slash, so /path and /path/ are treated the same
    private static String normalizePath(String path) {

        if (path == null) {
            return "";
        }

        String normalized = path.startsWith("/") ? path : "/" + path;

        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }

        return normalized;

    }

}
