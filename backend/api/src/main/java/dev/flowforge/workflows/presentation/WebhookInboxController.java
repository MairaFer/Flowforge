package dev.flowforge.workflows.presentation;

import dev.flowforge.workflows.application.WebhookService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class WebhookInboxController {
    private static final int MAX_BYTES = 64 * 1024;
    private final WebhookService webhooks;

    WebhookInboxController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @RequestMapping(path = "/api/v1/webhook-inbox/{id}", method = {RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH},
        consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> receive(@PathVariable UUID id, HttpServletRequest request,
                              @RequestHeader(name = "X-FlowForge-Webhook-Token", required = false) String token,
                              @RequestHeader(name = "X-FlowForge-Timestamp", required = false) String timestamp,
                              @RequestHeader(name = "X-FlowForge-Signature", required = false) String signature)
        throws IOException {
        if (request.getContentLengthLong() > MAX_BYTES) {
            throw tooLarge();
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (body.length > MAX_BYTES) {
            throw tooLarge();
        }
        var result = webhooks.receive(id, request.getMethod(), token, timestamp, signature, body);
        var response = ResponseEntity.status(result.status()).cacheControl(CacheControl.noStore());
        return result.status() == 204 ? response.build() : response.body(new Accepted(result.executionId()));
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Webhook body exceeds 64 KiB");
    }

    record Accepted(UUID executionId) {}
}
