package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class OpenAIStreamingHttpTest {
    @Test
    public void reassemblesSseAndDeliversReasoningSnippets() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch snippetReceived = new CountDownLatch(1);
        try {
            server.createContext("/v1/chat/completions", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream out = exchange.getResponseBody()) {
                    writeChunk(out, "data: {\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"reasoning_content\":\"Checking chest inventory\"}}]}\n\n");
                    snippetReceived.await(3, TimeUnit.SECONDS);
                    writeChunk(out, "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Found iron!\"},\"finish_reason\":\"stop\"}]}\n\n");
                    writeChunk(out, "data: [DONE]\n\n");
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();

            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions"))
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build();

            List<String> snippets = new CopyOnWriteArrayList<>();
            OpenAIStreamingHttp.StreamResult result = OpenAIStreamingHttp.sendAsync(
                    client,
                    request,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(10),
                    true,
                    new OpenAIStreamingHttp.StreamListener() {
                        @Override
                        public void onReasoningSnippet(String snippet) {
                            snippets.add(snippet);
                            snippetReceived.countDown();
                        }
                    },
                    () -> false
            ).get(10, TimeUnit.SECONDS);

            assertEquals(200, result.statusCode());
            assertTrue(result.wasSse());
            assertTrue(result.sawDataChunk());
            assertTrue(snippets.contains("Checking chest inventory"));
            String content = JsonParser.parseString(result.body())
                    .getAsJsonObject().getAsJsonArray("choices")
                    .get(0).getAsJsonObject().getAsJsonObject("message")
                    .get("content").getAsString();
            assertEquals("Found iron!", content);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void passesThroughPlainJsonAndHttpErrors() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/json", exchange -> {
                byte[] bytes = "{\"id\":\"plain\",\"choices\":[]}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.createContext("/err", exchange -> {
                byte[] bytes = "{\"error\":{\"message\":\"streaming is not supported for this model\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(400, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();

            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            int port = server.getAddress().getPort();

            OpenAIStreamingHttp.StreamResult jsonResult = OpenAIStreamingHttp.sendAsync(
                    client,
                    HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/json"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    Duration.ofSeconds(5), Duration.ofSeconds(10), false, null, () -> false
            ).get(5, TimeUnit.SECONDS);
            assertEquals(200, jsonResult.statusCode());
            assertFalse(jsonResult.wasSse());
            assertEquals("{\"id\":\"plain\",\"choices\":[]}", jsonResult.body());

            OpenAIStreamingHttp.StreamResult errResult = OpenAIStreamingHttp.sendAsync(
                    client,
                    HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/err"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    Duration.ofSeconds(5), Duration.ofSeconds(10), false, null, () -> false
            ).get(5, TimeUnit.SECONDS);
            assertEquals(400, errResult.statusCode());
            assertFalse(errResult.wasSse());
            assertTrue(OpenAIStreamingHttp.isStreamingRejection(errResult.statusCode(), errResult.body()));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void idleTimeoutFiresOnStallButSurvivesKeepAliveComments() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        try {
            server.createContext("/stall", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream out = exchange.getResponseBody()) {
                    writeChunk(out, "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"hi\"}}]}\n\n");
                    Thread.sleep(1500);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            server.createContext("/keepalive", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream out = exchange.getResponseBody()) {
                    writeChunk(out, ": OPENROUTER PROCESSING\n\n");
                    for (int i = 0; i < 6; i++) {
                        Thread.sleep(120);
                        writeChunk(out, ": OPENROUTER PROCESSING\n\n");
                    }
                    writeChunk(out, "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\n");
                    writeChunk(out, "data: [DONE]\n\n");
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            server.start();

            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
            int port = server.getAddress().getPort();

            try {
                OpenAIStreamingHttp.sendAsync(
                        client,
                        HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/stall"))
                                .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                        Duration.ofMillis(350), Duration.ofSeconds(5), false, null, () -> false
                ).get(5, TimeUnit.SECONDS);
                fail("Expected HttpTimeoutException on stalled stream");
            } catch (ExecutionException e) {
                assertTrue(e.getCause() instanceof HttpTimeoutException);
            }

            OpenAIStreamingHttp.StreamResult aliveResult = OpenAIStreamingHttp.sendAsync(
                    client,
                    HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + "/keepalive"))
                            .POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                    Duration.ofMillis(450), Duration.ofSeconds(5), false, null, () -> false
            ).get(5, TimeUnit.SECONDS);
            assertEquals(200, aliveResult.statusCode());
            assertTrue(aliveResult.wasSse());
            assertTrue(aliveResult.sawDataChunk());
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test
    public void classifiesStreamOptionsAndStreamingRejections() {
        assertTrue(OpenAIStreamingHttp.isStreamOptionsRejection(400, "{\"error\":\"Extra inputs are not permitted: stream_options\"}"));
        assertTrue(OpenAIStreamingHttp.isStreamOptionsRejection(422, "{\"detail\":\"unknown field include_usage\"}"));
        assertFalse(OpenAIStreamingHttp.isStreamingRejection(400, "{\"error\":\"Extra inputs are not permitted: stream_options\"}"));

        assertTrue(OpenAIStreamingHttp.isStreamingRejection(400, "{\"error\":{\"message\":\"Your organization must be verified to stream this model.\"}}"));
        assertTrue(OpenAIStreamingHttp.isStreamingRejection(400, "{\"error\":\"Unsupported value: 'stream' does not support true\"}"));
        assertTrue(OpenAIStreamingHttp.isStreamingRejection(406, "Accept header text/event-stream not acceptable"));
        assertFalse(OpenAIStreamingHttp.isStreamingRejection(500, "stream error"));
        assertFalse(OpenAIStreamingHttp.isStreamingRejection(429, "rate limit exceeded"));
    }

    private static void writeChunk(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
