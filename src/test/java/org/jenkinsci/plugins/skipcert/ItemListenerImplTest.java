package org.jenkinsci.plugins.skipcert;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import hudson.model.listeners.ItemListener;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocketFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

class ItemListenerImplTest {

    private SSLSocketFactory originalSocketFactory;
    private HostnameVerifier originalHostnameVerifier;

    @BeforeEach
    void captureSslDefaults() {
        originalSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        originalHostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
    }

    @AfterEach
    void restoreSslDefaults() {
        HttpsURLConnection.setDefaultSSLSocketFactory(originalSocketFactory);
        HttpsURLConnection.setDefaultHostnameVerifier(originalHostnameVerifier);
    }

    @Test
    void onLoadedInstallsTrustAllHttpsDefaults() {
        ItemListenerImpl listener = new ItemListenerImpl();
        listener.onLoaded();

        SSLSocketFactory updatedSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        HostnameVerifier updatedHostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier();

        assertThat(updatedSocketFactory, is(notNullValue()));
        assertThat(updatedSocketFactory, is(not(sameInstance(originalSocketFactory))));
        assertThat(updatedHostnameVerifier, is(notNullValue()));
        assertTrue(updatedHostnameVerifier.verify("untrusted.invalid", null));
    }

    @Test
    void bypassesSelfSignedCertificateAndHostnameMismatch(@TempDir Path tempDir) throws Exception {
        char[] password = "changeit".toCharArray();
        Path keystorePath = generateSelfSignedKeystore(tempDir, password);

        HttpsServer server = startHttpsServer(keystorePath, password);
        try {
            URL url = new URL("https://127.0.0.1:" + server.getAddress().getPort() + "/ping");

            // Baseline: default JVM trust store must reject the self-signed certificate
            assertThrows(SSLHandshakeException.class, () -> {
                HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
                conn.setSSLSocketFactory(originalSocketFactory);
                conn.setHostnameVerifier(originalHostnameVerifier);
                conn.connect();
            });

            // After ItemListenerImpl.onLoaded(), the same endpoint succeeds despite self-signed cert & mismatched CN
            new ItemListenerImpl().onLoaded();

            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            assertThat(conn.getResponseCode(), is(200));
            try (InputStream in = conn.getInputStream()) {
                String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(body, is("ok"));
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    @WithJenkins
    void extensionIsRegisteredInJenkins(JenkinsRule j) {
        ItemListenerImpl listener = ItemListener.all().get(ItemListenerImpl.class);
        assertThat(listener, is(notNullValue()));
    }

    private static Path generateSelfSignedKeystore(Path tempDir, char[] password) throws Exception {
        Path keystorePath = tempDir.resolve("selfsigned.p12");
        boolean isWindows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT)
                .contains("win");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", isWindows ? "keytool.exe" : "keytool");

        Process process = new ProcessBuilder(List.of(
                        keytool.toString(),
                        "-genkeypair",
                        "-alias",
                        "test",
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "1",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        keystorePath.toString(),
                        "-storepass",
                        new String(password),
                        "-dname",
                        "CN=mismatched-host.example.test"))
                .redirectErrorStream(true)
                .start();
        String output;
        try (InputStream in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IllegalStateException("keytool failed with exit code " + exit + ": " + output);
        }
        return keystorePath;
    }

    private static HttpsServer startHttpsServer(Path keystorePath, char[] password) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystorePath)) {
            ks.load(in, password);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password);

        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(kmf.getKeyManagers(), null, null);

        HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        server.createContext("/ping", exchange -> {
            byte[] response = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        return server;
    }
}
