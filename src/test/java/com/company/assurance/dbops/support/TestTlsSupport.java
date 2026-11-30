package com.company.assurance.dbops.support;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

public final class TestTlsSupport {

    private static final String KEYSTORE_PATH = "/tls/oauth2-test.p12";

    private TestTlsSupport() {
    }

    public static SSLContext createServerSslContext() {

        char[] password = "changeit".toCharArray();

        try (var input = TestTlsSupport.class.getResourceAsStream(KEYSTORE_PATH)) {

            if (input == null) {
                throw new IllegalStateException("Test TLS keystore not found");
            }

            var keyStore = KeyStore.getInstance("PKCS12");

            keyStore.load(input, password);

            var keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());

            keyManagerFactory.init(keyStore, password);

            var sslContext = SSLContext.getInstance("TLS");

            sslContext.init(keyManagerFactory.getKeyManagers(), null, null);

            return sslContext;

        } catch (GeneralSecurityException | IOException ex) {

            throw new IllegalStateException("Failed to initialize test TLS context",
                                            ex);

        } finally {

            Arrays.fill(password, '\0');
        }
    }
}
