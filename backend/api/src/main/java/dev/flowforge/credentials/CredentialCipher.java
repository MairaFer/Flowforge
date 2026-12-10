package dev.flowforge.credentials;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CredentialCipher {
    private final String activeKey;
    private final Map<String, SecretKey> keys;
    private final SecureRandom random = new SecureRandom();

    CredentialCipher(@Value("${flowforge.credentials.active-key}") String activeKey,
                     @Value("${flowforge.credentials.keys}") String configuration) {
        Map<String, SecretKey> configured = new HashMap<>();
        for (String entry : configuration.split(",", -1)) {
            String[] fields = entry.strip().split("=", 2);
            if (fields.length != 2 || !fields[0].matches("[A-Za-z0-9_-]{1,32}")) {
                throw new IllegalArgumentException("Invalid credential key entry");
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(fields[1]);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Invalid credential key encoding");
            }
            if (bytes.length != 32 || configured.putIfAbsent(fields[0], new SecretKeySpec(bytes, "AES")) != null) {
                throw new IllegalArgumentException("Credential keys require unique IDs and 32 bytes per key");
            }
        }
        if (!configured.containsKey(activeKey)) {
            throw new IllegalArgumentException("Active credential key is missing");
        }
        this.activeKey = activeKey;
        this.keys = Map.copyOf(configured);
    }

    String activeKey() {
        return activeKey;
    }

    Encrypted encrypt(UUID workspace, UUID credential, String kind, byte[] value) {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return new Encrypted(activeKey, nonce,
            transform(Cipher.ENCRYPT_MODE, workspace, credential, kind, activeKey, nonce, value));
    }

    byte[] decrypt(UUID workspace, UUID credential, String kind, Encrypted value) {
        return transform(Cipher.DECRYPT_MODE, workspace, credential, kind, value.keyId(), value.nonce(), value.ciphertext());
    }

    private byte[] transform(int mode, UUID workspace, UUID credential, String kind, String keyId, byte[] nonce,
                             byte[] value) {
        SecretKey key = keys.get(keyId);
        if (key == null) {
            throw new IllegalStateException("Credential key is unavailable");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(("flowforge-credential:" + workspace + ":" + credential + ":" + kind + ":" + keyId)
                .getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(value);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Credential cryptographic operation failed", exception);
        }
    }

    record Encrypted(String keyId, byte[] nonce, byte[] ciphertext) {}
}
