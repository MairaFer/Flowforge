package dev.flowforge.credentials;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CredentialCipherTest {
    private static String key(int marker) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) marker;
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void rejectsTamperingAndContextChanges() {
        var cipher = new CredentialCipher("v1", "v1=" + key(1));
        UUID workspace = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        byte[] clear = "test-api-secret".getBytes(StandardCharsets.UTF_8);
        var encrypted = cipher.encrypt(workspace, id, "API_KEY", clear);
        assertArrayEquals(clear, cipher.decrypt(workspace, id, "API_KEY", encrypted));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(UUID.randomUUID(), id, "API_KEY", encrypted));
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(workspace, id, "BEARER", encrypted));
        encrypted.ciphertext()[0] ^= 1;
        assertThrows(IllegalStateException.class, () -> cipher.decrypt(workspace, id, "API_KEY", encrypted));
    }

    @Test
    void rotatesEncryptedValuesWhileRetainingOldKeysForReads() {
        var first = new CredentialCipher("v1", "v1=" + key(1));
        var rotating = new CredentialCipher("v2", "v1=" + key(1) + ",v2=" + key(2));
        var finalRing = new CredentialCipher("v2", "v2=" + key(2));
        UUID workspace = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        byte[] clear = "credential-copy".getBytes(StandardCharsets.UTF_8);
        var old = first.encrypt(workspace, id, "BEARER", clear);
        var rotated = rotating.encrypt(workspace, id, "BEARER", rotating.decrypt(workspace, id, "BEARER", old));
        assertFalse(java.util.Arrays.equals(old.nonce(), rotated.nonce()));
        assertArrayEquals(clear, finalRing.decrypt(workspace, id, "BEARER", rotated));
        assertThrows(IllegalStateException.class, () -> finalRing.decrypt(workspace, id, "BEARER", old));
    }
}
