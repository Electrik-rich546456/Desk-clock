package com.electrikrich.deskclock;

import android.content.Context;

import java.io.InputStream;
import java.security.KeyStore;
import java.security.Provider;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * HTTPS that works on old Android (4.x):
 *  - TLS from Conscrypt bundled in the app (TLS 1.2/1.3 with today's ciphers), not the phone's own
 *  - trusts the phone's certificates AND an up-to-date Mozilla root list bundled in assets/roots.pem
 */
final class SecureHttps {

    private static SSLSocketFactory factory;
    static String engine = "";

    private SecureHttps() { }

    static synchronized SSLSocketFactory factory(Context c) throws Exception {
        if (factory != null) return factory;
        TrustManager[] tms = {new BothTrust(system(), bundled(c))};

        SSLContext ctx = null;
        try {
            Provider p = org.conscrypt.Conscrypt.newProvider();
            ctx = SSLContext.getInstance("TLS", p);
            engine = "Conscrypt";
        } catch (Throwable t) {
            // Conscrypt couldn't load (unusual CPU?): fall back to the phone's TLS with 1.2 switched on.
            ctx = null;
        }
        if (ctx != null) {
            ctx.init(null, tms, null);
            factory = ctx.getSocketFactory();
        } else {
            SSLContext plain = SSLContext.getInstance("TLS");
            plain.init(null, tms, null);
            factory = new Updater.Tls12(plain.getSocketFactory());
            engine = "phone TLS";
        }
        return factory;
    }

    private static X509TrustManager system() throws Exception {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init((KeyStore) null);
        return firstX509(f.getTrustManagers());
    }

    private static X509TrustManager bundled(Context c) throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        InputStream in = c.getAssets().open("roots.pem");
        Collection<? extends Certificate> certs = CertificateFactory.getInstance("X.509").generateCertificates(in);
        in.close();
        int i = 0;
        for (Certificate cert : certs) ks.setCertificateEntry("root" + (i++), cert);
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(ks);
        return firstX509(f.getTrustManagers());
    }

    private static X509TrustManager firstX509(TrustManager[] tms) {
        for (TrustManager t : tms) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new IllegalStateException("no X509TrustManager");
    }

    /** Accepts a server if either the phone's list or the bundled list trusts it. */
    private static final class BothTrust implements X509TrustManager {
        private final X509TrustManager a, b;

        BothTrust(X509TrustManager a, X509TrustManager b) { this.a = a; this.b = b; }

        @Override public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            a.checkClientTrusted(chain, auth);
        }

        @Override public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
            try {
                a.checkServerTrusted(chain, auth);
            } catch (CertificateException first) {
                b.checkServerTrusted(chain, auth);
            }
        }

        @Override public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> all = new ArrayList<X509Certificate>();
            for (X509Certificate x : a.getAcceptedIssuers()) all.add(x);
            for (X509Certificate x : b.getAcceptedIssuers()) all.add(x);
            return all.toArray(new X509Certificate[0]);
        }
    }
}
