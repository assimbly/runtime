package org.assimbly.dil.kamelets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * An AS2 partner that answers every message with an unsigned MDN and "Connection: close", then closes the
 * connection, as partners do that do not keep connections open.
 */
class ClosingAS2Partner implements AutoCloseable {

    private static final String BOUNDARY = "report-boundary";
    private static final String MDN = String.join("\r\n",
            "--" + BOUNDARY,
            "Content-Type: text/plain; charset=US-ASCII",
            "",
            "MDN for the message",
            "",
            "--" + BOUNDARY,
            "Content-Type: message/disposition-notification",
            "",
            "Reporting-UA: Closing partner",
            "Final-Recipient: rfc822; receiver",
            "Disposition: automatic-action/MDN-sent-automatically; processed",
            "",
            "--" + BOUNDARY + "--",
            "");

    private final ServerSocket serverSocket;

    ClosingAS2Partner() throws IOException {
        serverSocket = new ServerSocket(0);
        Thread thread = new Thread(this::answer, "closing-as2-partner");
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        return serverSocket.getLocalPort();
    }

    private void answer() {
        while (!serverSocket.isClosed()) {
            try (Socket socket = serverSocket.accept()) {
                readRequest(socket.getInputStream());
                byte[] body = MDN.getBytes(StandardCharsets.US_ASCII);
                OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Content-Type: multipart/report; report-type=disposition-notification; boundary=\"" + BOUNDARY + "\"\r\n"
                        + "Content-Length: " + body.length + "\r\n"
                        + "Connection: close\r\n"
                        + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            } catch (IOException e) {
                // the server socket was closed
            }
        }
    }

    /** Reads the headers and a body with a Content-Length or in chunks, so the client's send completes. */
    private static void readRequest(InputStream in) throws IOException {
        String headers = readUntil(in, "\r\n\r\n").toLowerCase(Locale.ROOT);
        int lengthStart = headers.indexOf("content-length:");
        if (lengthStart >= 0) {
            int lengthEnd = headers.indexOf("\r\n", lengthStart);
            in.readNBytes(Integer.parseInt(headers.substring(lengthStart + "content-length:".length(), lengthEnd).trim()));
        } else if (headers.contains("transfer-encoding: chunked")) {
            readUntil(in, "\r\n0\r\n\r\n");
        }
    }

    private static String readUntil(InputStream in, String end) throws IOException {
        ByteArrayOutputStream read = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            read.write(b);
            if (read.toString(StandardCharsets.US_ASCII).endsWith(end)) {
                break;
            }
        }
        return read.toString(StandardCharsets.US_ASCII);
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
    }

}
