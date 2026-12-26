package com.aidlc.backend.platform.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Cặp khóa RSA ký JWT (RS256). Public key được lộ qua JWKS cho gateway. */
public class JwtKeys {

    private static final Logger log = LoggerFactory.getLogger(JwtKeys.class);

    private final RSAPublicKey publicKey;
    private final RSAPrivateKey privateKey;
    private final String keyId;

    public JwtKeys(RSAPublicKey publicKey, RSAPrivateKey privateKey, String keyId) {
        this.publicKey = publicKey;
        this.privateKey = privateKey;
        this.keyId = keyId;
    }

    public static JwtKeys from(JwtProperties props) {
        boolean hasPrivate = props.privateKey() != null && !props.privateKey().isBlank();
        boolean hasPublic = props.publicKey() != null && !props.publicKey().isBlank();
        if (hasPrivate != hasPublic) {
            throw new IllegalStateException("aidlc.jwt.private-key and aidlc.jwt.public-key must be set together");
        }
        if (!hasPrivate) {
            // kid riêng cho mỗi lần khởi động: gateway cache JWKS theo kid, gặp kid lạ thì tải lại JWKS.
            String kid = props.keyId() + "-" + java.util.UUID.randomUUID().toString().substring(0, 8);
            log.warn("aidlc.jwt keys not configured: generating an ephemeral RSA key pair (kid {}). "
                    + "Tokens become invalid on restart and are not shared between instances.", kid);
            return generate(kid);
        }
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            var priv = (RSAPrivateKey) kf.generatePrivate(new PKCS8EncodedKeySpec(pem(props.privateKey())));
            var pub = (RSAPublicKey) kf.generatePublic(new X509EncodedKeySpec(pem(props.publicKey())));
            return new JwtKeys(pub, priv, props.keyId());
        } catch (Exception e) {
            throw new IllegalStateException("invalid aidlc.jwt key PEM", e);
        }
    }

    /** kid ghi vào header JWT và JWKS. Xoay khóa thì đổi kid để bên verify tải lại JWKS. */
    public String keyId() {
        return keyId;
    }

    public static JwtKeys generate(String keyId) {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair = gen.generateKeyPair();
            return new JwtKeys((RSAPublicKey) pair.getPublic(), (RSAPrivateKey) pair.getPrivate(), keyId);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] pem(String pem) {
        String base64 = pem.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", "");
        return Base64.getDecoder().decode(base64);
    }

    public RSAPublicKey publicKey() {
        return publicKey;
    }

    /** JWK đầy đủ (có private key) cho encoder. */
    public RSAKey signingJwk() {
        return new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(keyId).keyUse(KeyUse.SIGNATURE).build();
    }

    /** JWKS chỉ chứa public key. */
    public JWKSet publicJwkSet() {
        return new JWKSet(new RSAKey.Builder(publicKey).keyID(keyId).keyUse(KeyUse.SIGNATURE).build());
    }
}
