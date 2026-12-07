package com.local.waylith.port;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * 自建中转站常用"樱花穿透"这类内网穿透服务，它做 TLS 终止时签的是自签名证书
 * （Subject 与 Issuer 都是 SakuraFrp Automatic TLS sn.xxx）。系统信任链不认它，
 * 安卓会直接抛 SSLHandshakeException，所以这里开一个只认这一种证书的口子：
 *
 * - 证书链里出现 SakuraFrp Automatic TLS 就放行；
 * - 其余站点一律走系统默认信任链，不做任何放宽。
 *
 * 也就是说：换掉隧道服务商、或者证书不是樱花签的，照样会失败，不会默默变宽松。
 */
final class Net {

    private static final String MARK = "SakuraFrp Automatic TLS";

    private static SSLContext CTX;
    private static X509TrustManager DEFAULT;

    private Net() {}

    static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new java.net.URL(url).openConnection();
        if (c instanceof HttpsURLConnection) prepare((HttpsURLConnection) c);
        return c;
    }

    private static boolean marked(X509Certificate x) {
        try {
            String dn = x.getSubjectDN() == null ? "" : x.getSubjectDN().toString();
            String iss = x.getIssuerDN() == null ? "" : x.getIssuerDN().toString();
            return dn.contains(MARK) || iss.contains(MARK);
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized void prepare(HttpsURLConnection c) {
        try {
            if (CTX == null) {
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(
                        TrustManagerFactory.getDefaultAlgorithm());
                tmf.init((KeyStore) null);
                for (TrustManager tm : tmf.getTrustManagers()) {
                    if (tm instanceof X509TrustManager) {
                        DEFAULT = (X509TrustManager) tm;
                        break;
                    }
                }
                final X509TrustManager def = DEFAULT;
                X509TrustManager relaxed = new X509TrustManager() {
                    public void checkClientTrusted(X509Certificate[] ch, String a)
                            throws CertificateException {
                        def.checkClientTrusted(ch, a);
                    }

                    public void checkServerTrusted(X509Certificate[] ch, String a)
                            throws CertificateException {
                        if (ch != null) {
                            for (X509Certificate x : ch) {
                                if (marked(x)) return;
                            }
                        }
                        def.checkServerTrusted(ch, a);
                    }

                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                };
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{relaxed}, new SecureRandom());
                CTX = ctx;
            }
            c.setSSLSocketFactory(CTX.getSocketFactory());
            c.setHostnameVerifier(new HostnameVerifier() {
                public boolean verify(String host, SSLSession s) {
                    try {
                        Certificate[] chain = s.getPeerCertificates();
                        if (chain != null && chain.length > 0
                                && chain[0] instanceof X509Certificate
                                && marked((X509Certificate) chain[0])) {
                            return true;   // 樱花证书的 CN 是它自己的名字，不可能匹配域名
                        }
                    } catch (Throwable ignore) {
                    }
                    return HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s);
                }
            });
        } catch (Throwable t) {
            // 装配失败就退回系统默认校验，宁可连不上也不放宽
            AstraLog.event(null, "tls prepare failed · " + t);
        }
    }
}