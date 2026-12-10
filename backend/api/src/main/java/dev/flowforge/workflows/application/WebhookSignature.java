package dev.flowforge.workflows.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class WebhookSignature {
    private WebhookSignature() {}

    static String verify(String token, String timestamp, String signature, byte[] body, Instant now) {
        if (timestamp == null || !timestamp.matches("[0-9]{1,12}") || signature == null
            || !signature.matches("sha256=[0-9a-fA-F]{64}")
            || Math.abs(Long.parseLong(timestamp) - now.getEpochSecond()) > 300) {
            throw unauthorized();
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.UTF_8));
            byte[] digest = mac.doFinal(body);
            if (!MessageDigest.isEqual(digest, HexFormat.of().parseHex(signature.substring(7)))) {
                throw unauthorized();
            }
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Webhook signing algorithm unavailable", exception);
        }
    }

    static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook authentication");
    }
}
