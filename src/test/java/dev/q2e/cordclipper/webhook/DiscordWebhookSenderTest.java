package dev.q2e.cordclipper.webhook;

import org.junit.jupiter.api.Test;

import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DiscordWebhookSenderTest {
    @Test
    void usesTheResponseRetryDelayBeforeTheBucketReset() {
        HttpHeaders headers = HttpHeaders.of(Map.of("X-RateLimit-Reset-After", List.of("0.5")),
                (name, value) -> true);

        assertEquals(12_125L, DiscordWebhookSender.retryAfterMillis(headers, "{\"retry_after\":12.125}"));
        assertEquals(500L, DiscordWebhookSender.retryAfterMillis(headers, "{}"));
    }
}
