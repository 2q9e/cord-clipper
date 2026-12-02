package dev.q2e.cordclipper.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/** Builds a request URI for a Discord webhook without exposing its token in errors. */
public final class DiscordWebhookUrl {
    private static final Pattern WEBHOOK_PATH =
            Pattern.compile("/api(?:/v[0-9]+)?/webhooks/[0-9]+/[A-Za-z0-9_-]+/?");

    private DiscordWebhookUrl() {
    }

    public static URI requestUri(String url) {
        if (url == null) {
            return null;
        }

        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        String host = uri.getHost();
        String path = uri.getRawPath();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || uri.getRawFragment() != null || !isDiscordHost(host)
                || path == null || !WEBHOOK_PATH.matcher(path).matches()) {
            return null;
        }

        StringJoiner query = new StringJoiner("&");
        if (uri.getRawQuery() != null) {
            for (String parameter : uri.getRawQuery().split("&")) {
                if (parameter.isEmpty()) {
                    continue;
                }
                int separator = parameter.indexOf('=');
                String name = separator < 0 ? parameter : parameter.substring(0, separator);
                if (!"wait".equalsIgnoreCase(URLDecoder.decode(name, StandardCharsets.UTF_8))) {
                    query.add(parameter);
                }
            }
        }
        query.add("wait=true");
        return URI.create(uri.getScheme() + "://" + uri.getRawAuthority() + path + "?" + query);
    }

    private static boolean isDiscordHost(String host) {
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        return normalizedHost.equals("discord.com")
                || normalizedHost.endsWith(".discord.com")
                || normalizedHost.equals("discordapp.com")
                || normalizedHost.endsWith(".discordapp.com");
    }
}
