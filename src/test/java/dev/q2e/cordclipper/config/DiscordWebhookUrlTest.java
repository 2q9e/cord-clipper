package dev.q2e.cordclipper.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DiscordWebhookUrlTest {
    @Test
    void requestsConfirmationAndPreservesOtherQueryParameters() {
        String url = "https://canary.discord.com/api/v10/webhooks/123/example-token";
        assertEquals(URI.create(url + "?thread_id=456&other=a%26b&wait=true"),
                DiscordWebhookUrl.requestUri(url + "?wait&thread_id=456&WaIt=false&other=a%26b&%77ait=0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not a URL",
            "http://discord.com/api/webhooks/123/token",
            "https://example.invalid/api/webhooks/123/token",
            "https://discord.com/api/webhooks",
            "https://discord.com/api/webhooks/example/token",
            "https://discord.com/api/webhooks/123/token#fragment"
    })
    void rejectsInvalidWebhookUrls(String url) {
        assertNull(DiscordWebhookUrl.requestUri(url));
    }
}
