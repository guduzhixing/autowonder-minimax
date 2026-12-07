package com.aliyun.autowonder.aiusage.minimax;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Component
public class MiniMaxPlanClient {

    private static final Logger log = LoggerFactory.getLogger(MiniMaxPlanClient.class);
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 3000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 5000;

    private final MiniMaxPlanProperties properties;
    private final HttpClient httpClient;

    @Autowired
    public MiniMaxPlanClient(MiniMaxPlanProperties properties) {
        this.properties = properties;
        int connectTimeoutMs = positiveOrDefault(properties.getConnectTimeoutMs(), DEFAULT_CONNECT_TIMEOUT_MS);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    MiniMaxPlanClient(MiniMaxPlanProperties properties, HttpClient httpClient) {
        this.properties = properties;
        this.httpClient = httpClient;
    }

    public MiniMaxHttpResult fetch(String remainsUrl, String apiKey) {
        MiniMaxPlanConfigResolver.UrlCheck urlCheck =
                MiniMaxPlanConfigResolver.validateRemainsUrl(remainsUrl, properties.isAllowInsecureHttp());
        if (!urlCheck.valid) {
            log.info("MiniMax Plan fetch skipped due to invalid URL config: {}", urlCheck.error);
            return MiniMaxHttpResult.invalidConfig(urlCheck.error);
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return MiniMaxHttpResult.invalidConfig("MiniMax Plan API key is blank");
        }

        int readTimeoutMs = positiveOrDefault(properties.getReadTimeoutMs(), DEFAULT_READ_TIMEOUT_MS);
        URI uri = URI.create(urlCheck.normalizedUrl);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(Duration.ofMillis(readTimeoutMs))
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Accept", "application/json")
                .build();

        long startMs = System.currentTimeMillis();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            String body = readBoundedBody(response.body());
            long elapsedMs = System.currentTimeMillis() - startMs;
            log.debug("MiniMax Plan HTTP response host={} status={} elapsedMs={}", urlCheck.host, status, elapsedMs);
            return MiniMaxHttpResult.success(status, body);
        } catch (HttpTimeoutException e) {
            long elapsedMs = System.currentTimeMillis() - startMs;
            log.info("MiniMax Plan HTTP timeout host={} elapsedMs={}", urlCheck.host, elapsedMs);
            return MiniMaxHttpResult.timeout("Request timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("MiniMax Plan HTTP request interrupted host={}", urlCheck.host);
            return MiniMaxHttpResult.networkError("Request interrupted");
        } catch (IOException e) {
            long elapsedMs = System.currentTimeMillis() - startMs;
            log.info("MiniMax Plan HTTP network failure host={} elapsedMs={} reason={}",
                    urlCheck.host, elapsedMs, e.getClass().getSimpleName());
            return MiniMaxHttpResult.networkError(e.getClass().getSimpleName());
        }
    }

    private static String readBoundedBody(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return "";
        }
        try (InputStream in = inputStream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                int remaining = MAX_RESPONSE_BYTES - total;
                if (remaining <= 0) {
                    break;
                }
                int toWrite = Math.min(read, remaining);
                out.write(buffer, 0, toWrite);
                total += toWrite;
                if (total >= MAX_RESPONSE_BYTES) {
                    break;
                }
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static int positiveOrDefault(int value, int defaultValue) {
        return value > 0 ? value : defaultValue;
    }

    public enum Status {
        SUCCESS,
        TIMEOUT,
        NETWORK_ERROR,
        INVALID_CONFIG
    }

    public static final class MiniMaxHttpResult {
        private final Status status;
        private final Integer httpStatus;
        private final String body;
        private final String errorMessage;

        private MiniMaxHttpResult(Status status, Integer httpStatus, String body, String errorMessage) {
            this.status = status;
            this.httpStatus = httpStatus;
            this.body = body;
            this.errorMessage = errorMessage;
        }

        public static MiniMaxHttpResult success(int httpStatus, String body) {
            return new MiniMaxHttpResult(Status.SUCCESS, httpStatus, body, null);
        }

        public static MiniMaxHttpResult timeout(String errorMessage) {
            return new MiniMaxHttpResult(Status.TIMEOUT, null, null, errorMessage);
        }

        public static MiniMaxHttpResult networkError(String errorMessage) {
            return new MiniMaxHttpResult(Status.NETWORK_ERROR, null, null, errorMessage);
        }

        public static MiniMaxHttpResult invalidConfig(String errorMessage) {
            return new MiniMaxHttpResult(Status.INVALID_CONFIG, null, null, errorMessage);
        }

        public Status getStatus() {
            return status;
        }

        public Integer getHttpStatus() {
            return httpStatus;
        }

        public String getBody() {
            return body;
        }

        public String getErrorMessage() {
            return errorMessage;
        }
    }
}
