package dev.q2e.cordclipper.webhook;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.q2e.cordclipper.config.WebhookEndpoint;
import dev.q2e.cordclipper.model.CoordinateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Sends coordinate embeds without blocking Minecraft's client thread.
 *
 * <p>Every invocation submits a distinct request for each configured endpoint.
 * This class deliberately adds no cooldown, debounce, or deduplication.</p>
 */
public final class DiscordWebhookSender {
    private static final Logger LOGGER = LoggerFactory.getLogger("cord_clipper");
    private static final int SUPPRESS_NOTIFICATIONS_FLAG = 1 << 12;
    private static final String SCREENSHOT_FILENAME = "minecraft-clip.png";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final int MAX_RATE_LIMIT_RETRIES = 3;
    private static final long MAX_RETRY_DELAY_MILLIS = Duration.ofDays(1).toMillis();
    private static final Pattern WEBHOOK_PATH = Pattern.compile("/api(?:/v[0-9]+)?/webhooks/[^/]+/[^/]+/?");

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static final ScheduledExecutorService RETRY_SCHEDULER =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "Cord Clipper webhook retries");
                thread.setDaemon(true);
                return thread;
            });

    private DiscordWebhookSender() {
    }

    /**
     * Submits one independent webhook message for every configured destination.
     * This method is safe to call from the Minecraft client thread.
     */
    public static void sendAll(List<WebhookEndpoint> endpoints, CoordinateSnapshot snapshot) {
        sendAll(endpoints, snapshot, null);
    }

    public static void sendAll(List<WebhookEndpoint> endpoints, CoordinateSnapshot snapshot, byte[] screenshot) {
        if (endpoints == null || endpoints.isEmpty() || snapshot == null) {
            return;
        }

        List<WebhookEndpoint> destinations = new ArrayList<>(endpoints.size());
        for (WebhookEndpoint endpoint : endpoints) {
            if (endpoint != null) {
                destinations.add(endpoint);
            }
        }
        if (destinations.isEmpty()) {
            return;
        }

        JsonObject payload = createPayload(snapshot);
        WebhookBody coordinatesOnly = new WebhookBody("application/json; charset=utf-8",
                HttpRequest.BodyPublishers.ofString(payload.toString()));
        WebhookBody body = screenshot == null ? coordinatesOnly : withScreenshot(payload, screenshot);
        WebhookBody fallback = screenshot == null ? null : coordinatesOnly;
        for (WebhookEndpoint endpoint : destinations) {
            send(endpoint, body, fallback, 0);
        }
    }

    private static WebhookBody withScreenshot(JsonObject payload, byte[] screenshot) {
        JsonObject attachment = new JsonObject();
        attachment.addProperty("id", 0);
        attachment.addProperty("filename", SCREENSHOT_FILENAME);
        JsonArray attachments = new JsonArray();
        attachments.add(attachment);
        payload.add("attachments", attachments);

        JsonObject image = new JsonObject();
        image.addProperty("url", "attachment://" + SCREENSHOT_FILENAME);
        payload.getAsJsonArray("embeds").get(0).getAsJsonObject().add("image", image);

        String boundary = "cord-clipper-" + UUID.randomUUID();
        HttpRequest.BodyPublisher parts = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofString("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"payload_json\"\r\n"
                        + "Content-Type: application/json; charset=utf-8\r\n\r\n"
                        + payload + "\r\n"
                        + "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"files[0]\"; filename=\""
                        + SCREENSHOT_FILENAME + "\"\r\n"
                        + "Content-Type: image/png\r\n\r\n"),
                HttpRequest.BodyPublishers.ofByteArray(screenshot),
                HttpRequest.BodyPublishers.ofString("\r\n--" + boundary + "--\r\n")
        );
        return new WebhookBody("multipart/form-data; boundary=" + boundary, parts);
    }

    private static void send(WebhookEndpoint endpoint, WebhookBody body, WebhookBody fallback, int retryCount) {
        URI uri;
        try {
            uri = validatedWebhookUri(endpoint.url());
        } catch (RuntimeException exception) {
            // Avoid logging exception messages because URI parsing errors may contain the secret URL.
            LOGGER.warn("Skipped a configured Discord webhook because its URL is invalid");
            return;
        }

        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", body.contentType())
                    .POST(body.publisher())
                    .build();

            HTTP_CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .whenComplete((response, error) -> {
                        if (error != null) {
                            // Exception messages can embed the request URI, so log only its type.
                            LOGGER.warn("Discord webhook delivery failed ({})",
                                    error.getClass().getSimpleName());
                            return;
                        }

                        int status = response.statusCode();
                        if (status >= 200 && status < 300) {
                            return;
                        }

                        if (status == 413 && fallback != null) {
                            send(endpoint, fallback, null, retryCount);
                            return;
                        }

                        if (status == 429) {
                            Long retryAfterMillis = retryAfterMillis(response);
                            if (retryAfterMillis == null) {
                                LOGGER.warn("Discord rate limited a webhook without a usable retry time");
                            } else if (retryAfterMillis > MAX_RETRY_DELAY_MILLIS) {
                                LOGGER.warn("Discord rate limited a webhook for longer than the maximum retry delay");
                            } else if (retryCount >= MAX_RATE_LIMIT_RETRIES) {
                                LOGGER.warn("Discord webhook delivery stopped after {} rate limit retries",
                                        MAX_RATE_LIMIT_RETRIES);
                            } else {
                                RETRY_SCHEDULER.schedule(
                                        () -> send(endpoint, body, fallback, retryCount + 1),
                                        retryAfterMillis,
                                        TimeUnit.MILLISECONDS
                                );
                            }
                            return;
                        }

                        LOGGER.warn("Discord webhook delivery failed with HTTP status {}", status);
                    });
        } catch (RuntimeException exception) {
            // Scheduling failures are logged without exposing the configured URL.
            LOGGER.warn("Could not schedule Discord webhook delivery ({})",
                    exception.getClass().getSimpleName());
        }
    }

    private record WebhookBody(String contentType, HttpRequest.BodyPublisher publisher) {
    }

    /**
     * Accept only HTTPS Discord webhook endpoints. This prevents a locally
     * edited config from turning the coordinate sender into an arbitrary HTTP client.
     */
    private static URI validatedWebhookUri(String rawUrl) {
        URI uri = URI.create(rawUrl);
        String host = uri.getHost();
        String path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getRawFragment() != null || !isDiscordHost(host)
                || path == null || !WEBHOOK_PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Not a Discord webhook URL");
        }

        String query = uri.getRawQuery();
        String preservedQuery = query == null ? "" : java.util.Arrays.stream(query.split("&"))
                .filter(part -> !part.toLowerCase(Locale.ROOT).startsWith("wait="))
                .filter(part -> !part.isBlank())
                .collect(java.util.stream.Collectors.joining("&"));
        String requestQuery = preservedQuery.isBlank() ? "wait=true" : preservedQuery + "&wait=true";
        String requestUrl = uri.getScheme() + "://" + uri.getRawAuthority()
                + uri.getRawPath() + "?" + requestQuery;
        return URI.create(requestUrl);
    }

    private static boolean isDiscordHost(String host) {
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        return normalizedHost.equals("discord.com")
                || normalizedHost.endsWith(".discord.com")
                || normalizedHost.equals("discordapp.com")
                || normalizedHost.endsWith(".discordapp.com");
    }

    private static Long retryAfterMillis(HttpResponse<String> response) {
        String header = response.headers().firstValue("Retry-After").orElse(null);
        Long fromHeader = parseRetryAfter(header);
        if (fromHeader != null) {
            return fromHeader;
        }

        Long fromResetHeader = parseRetryAfter(
                response.headers().firstValue("X-RateLimit-Reset-After").orElse(null)
        );
        if (fromResetHeader != null) {
            return fromResetHeader;
        }

        try {
            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            if (body.has("retry_after") && body.get("retry_after").isJsonPrimitive()) {
                double seconds = body.get("retry_after").getAsDouble();
                if (Double.isFinite(seconds) && seconds >= 0) {
                    return Math.max(1L, (long) Math.ceil(seconds * 1000.0));
                }
            }
        } catch (RuntimeException ignored) {
            // A 429 still gets retried if Discord omits a parseable delay.
        }

        return null;
    }

    private static Long parseRetryAfter(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        try {
            double seconds = Double.parseDouble(value.trim());
            if (Double.isFinite(seconds) && seconds >= 0) {
                return Math.max(1L, (long) Math.ceil(seconds * 1000.0));
            }
        } catch (NumberFormatException ignored) {
            // Retry-After may also be an HTTP date.
        }

        try {
            Instant retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Math.max(1L, Duration.between(Instant.now(), retryAt).toMillis());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static JsonObject createPayload(CoordinateSnapshot snapshot) {
        JsonObject embed = new JsonObject();
        embed.addProperty("title", "Coordinates clipped");
        embed.addProperty("color", 0xFFB6C1);
        embed.addProperty("timestamp", snapshot.capturedAt().toString());

        JsonArray fields = new JsonArray();
        addField(fields, "Coordinates (X, Y, Z)",
                "(" + snapshot.x() + ", " + snapshot.y() + ", " + snapshot.z() + ")", false);
        addField(fields, "Server", safeField(snapshot.server()), true);
        addField(fields, "Region", safeField(snapshot.region()), true);
        addField(fields, "Dimension", safeField(snapshot.dimension()), true);
        embed.add("fields", fields);

        JsonObject footer = new JsonObject();
        footer.addProperty("text", "Cord Clipper");
        embed.add("footer", footer);

        JsonObject payload = new JsonObject();
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        payload.add("embeds", embeds);

        // Disable parsing for user, role, @everyone and @here mentions.
        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());
        allowedMentions.add("users", new JsonArray());
        allowedMentions.add("roles", new JsonArray());
        allowedMentions.addProperty("replied_user", false);
        payload.add("allowed_mentions", allowedMentions);

        // Discord's SUPPRESS_NOTIFICATIONS message flag is bit 12.
        payload.addProperty("flags", SUPPRESS_NOTIFICATIONS_FLAG);
        return payload;
    }

    private static void addField(JsonArray fields, String name, String value, boolean inline) {
        JsonObject field = new JsonObject();
        field.addProperty("name", name);
        field.addProperty("value", value);
        field.addProperty("inline", inline);
        fields.add(field);
    }

    private static String safeField(String value) {
        if (value == null || value.isBlank()) {
            return "Unknown";
        }
        String sanitized = value.replace("@", "@\u200B").replace("\r", " ").replace("\n", " ");
        return sanitized.length() > 1_000 ? sanitized.substring(0, 1_000) : sanitized;
    }

}
