package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Handles OpenAI-compatible SSE streaming over {@link HttpClient} with per-chunk
 * idle timeouts, periodic reasoning snippet emission, and rejection classifiers.
 */
public final class OpenAIStreamingHttp {
    public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofSeconds(180);
    public static final Duration MAX_TOTAL_DURATION = Duration.ofMinutes(30);
    public static final long SNIPPET_TICK_MS = 500L;
    public static final long HEARTBEAT_INTERVAL_MS = 15_000L;

    private static final List<String> STREAMING_REJECTION_INDICATORS = List.of(
            "not support",
            "unsupported",
            "does not support",
            "disabled",
            "not allowed",
            "invalid",
            "must be false",
            "cannot be true",
            "verified",
            "unavailable",
            "rejected",
            "forbidden",
            "unknown field",
            "unrecognized",
            "unexpected"
    );

    private static final ExecutorService STREAM_READ_EXECUTOR = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("tlm-llm-stream-", 0).factory()
    );

    private static final AtomicInteger TIMER_THREAD_SEQ = new AtomicInteger(1);
    private static final ScheduledExecutorService STREAM_SCHEDULER = createStreamScheduler();

    private static ScheduledExecutorService createStreamScheduler() {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(2, runnable -> {
            Thread thread = new Thread(runnable, "tlm-llm-stream-timer-" + TIMER_THREAD_SEQ.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    private OpenAIStreamingHttp() {
    }

    public record StreamResult(int statusCode, String body, boolean wasSse, boolean sawDataChunk) {
    }

    public interface StreamListener {
        default void onReasoningSnippet(String snippet) {
        }

        default void onHeartbeat() {
        }
    }

    private enum AbortReason {
        IDLE_TIMEOUT,
        TOTAL_TIMEOUT,
        CANCELLED
    }

    public static CompletableFuture<StreamResult> sendAsync(
            HttpClient httpClient,
            HttpRequest request,
            Duration idleTimeout,
            Duration maxTotalDuration,
            boolean trackReasoningSnippets,
            @Nullable StreamListener listener,
            BooleanSupplier shouldAbort
    ) {
        CompletableFuture<StreamResult> resultFuture = new CompletableFuture<>();
        if (shouldAbort.getAsBoolean()) {
            resultFuture.completeExceptionally(new CancellationException("Aborted before request dispatch"));
            return resultFuture;
        }

        long idleTimeoutMs = Math.max(1L, idleTimeout.toMillis());
        long idleTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(idleTimeoutMs);
        long maxTotalMs = Math.max(idleTimeoutMs, maxTotalDuration.toMillis());

        AtomicBoolean closed = new AtomicBoolean(false);
        AtomicLong lastActivityNanos = new AtomicLong(System.nanoTime());
        AtomicReference<AbortReason> abortReason = new AtomicReference<>();
        AtomicReference<InputStream> streamRef = new AtomicReference<>();
        AtomicReference<CompletableFuture<HttpResponse<InputStream>>> httpFutureRef = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> idleTimerRef = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> totalTimerRef = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> tickTimerRef = new AtomicReference<>();

        Runnable cleanupTimersAndStream = () -> {
            closed.set(true);
            cancelFuture(idleTimerRef.getAndSet(null));
            cancelFuture(totalTimerRef.getAndSet(null));
            cancelFuture(tickTimerRef.getAndSet(null));
            closeQuietly(streamRef.getAndSet(null));
        };

        Runnable triggerIdleTimeout = () -> {
            if (abortReason.compareAndSet(null, AbortReason.IDLE_TIMEOUT)) {
                cancelHttpFuture(httpFutureRef.get());
                cleanupTimersAndStream.run();
                resultFuture.completeExceptionally(
                        new HttpTimeoutException("LLM stream timed out after %d ms of inactivity".formatted(idleTimeoutMs))
                );
            }
        };

        Runnable triggerTotalTimeout = () -> {
            if (abortReason.compareAndSet(null, AbortReason.TOTAL_TIMEOUT)) {
                cancelHttpFuture(httpFutureRef.get());
                cleanupTimersAndStream.run();
                resultFuture.completeExceptionally(
                        new HttpTimeoutException("LLM stream exceeded max total duration of %d ms".formatted(maxTotalMs))
                );
            }
        };

        Runnable triggerCancel = () -> {
            if (abortReason.compareAndSet(null, AbortReason.CANCELLED)) {
                cancelHttpFuture(httpFutureRef.get());
                cleanupTimersAndStream.run();
                resultFuture.completeExceptionally(new CancellationException("LLM stream aborted"));
            }
        };

        // 单一自续期空闲定时器：每行 SSE 仅更新 lastActivityNanos，避免频繁 schedule/cancel
        AtomicReference<Runnable> idleCheckRef = new AtomicReference<>();
        idleCheckRef.set(() -> {
            if (closed.get() || abortReason.get() != null || resultFuture.isDone()) {
                return;
            }
            long remainingNanos = idleTimeoutNanos - (System.nanoTime() - lastActivityNanos.get());
            if (remainingNanos <= 0L) {
                triggerIdleTimeout.run();
                return;
            }
            ScheduledFuture<?> next = STREAM_SCHEDULER.schedule(idleCheckRef.get(), remainingNanos, TimeUnit.NANOSECONDS);
            idleTimerRef.set(next);
            if (closed.get() || abortReason.get() != null || resultFuture.isDone()) {
                cancelFuture(idleTimerRef.getAndSet(null));
            }
        });
        Runnable resetIdleTimer = () -> lastActivityNanos.set(System.nanoTime());

        totalTimerRef.set(STREAM_SCHEDULER.schedule(triggerTotalTimeout, maxTotalMs, TimeUnit.MILLISECONDS));
        idleTimerRef.set(STREAM_SCHEDULER.schedule(idleCheckRef.get(), idleTimeoutNanos, TimeUnit.NANOSECONDS));

        CompletableFuture<HttpResponse<InputStream>> httpFuture =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
        httpFutureRef.set(httpFuture);

        httpFuture.whenCompleteAsync((response, throwable) -> {
            if (throwable != null) {
                cleanupTimersAndStream.run();
                AbortReason reason = abortReason.get();
                if (reason == AbortReason.IDLE_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream timed out after %d ms of inactivity".formatted(idleTimeoutMs))
                    );
                } else if (reason == AbortReason.TOTAL_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream exceeded max total duration of %d ms".formatted(maxTotalMs))
                    );
                } else if (reason == AbortReason.CANCELLED) {
                    resultFuture.completeExceptionally(new CancellationException("LLM stream aborted"));
                } else {
                    resultFuture.completeExceptionally(unwrapCompletionException(throwable));
                }
                return;
            }

            InputStream bodyStream = response.body();
            streamRef.set(bodyStream);
            if (abortReason.get() != null || shouldAbort.getAsBoolean()) {
                triggerCancel.run();
                return;
            }
            resetIdleTimer.run();

            try {
                StreamResult result = readResponseBody(
                        response,
                        bodyStream,
                        trackReasoningSnippets,
                        listener,
                        shouldAbort,
                        abortReason,
                        triggerCancel,
                        resetIdleTimer,
                        tickTimerRef
                );
                AbortReason reason = abortReason.get();
                if (reason == AbortReason.IDLE_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream timed out after %d ms of inactivity".formatted(idleTimeoutMs))
                    );
                } else if (reason == AbortReason.TOTAL_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream exceeded max total duration of %d ms".formatted(maxTotalMs))
                    );
                } else if (reason == AbortReason.CANCELLED) {
                    resultFuture.completeExceptionally(new CancellationException("LLM stream aborted"));
                } else {
                    resultFuture.complete(result);
                }
            } catch (Throwable t) {
                AbortReason reason = abortReason.get();
                if (reason == AbortReason.IDLE_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream timed out after %d ms of inactivity".formatted(idleTimeoutMs))
                    );
                } else if (reason == AbortReason.TOTAL_TIMEOUT) {
                    resultFuture.completeExceptionally(
                            new HttpTimeoutException("LLM stream exceeded max total duration of %d ms".formatted(maxTotalMs))
                    );
                } else if (reason == AbortReason.CANCELLED) {
                    resultFuture.completeExceptionally(new CancellationException("LLM stream aborted"));
                } else {
                    resultFuture.completeExceptionally(t);
                }
            } finally {
                cleanupTimersAndStream.run();
            }
        }, STREAM_READ_EXECUTOR);

        return resultFuture;
    }

    private static StreamResult readResponseBody(
            HttpResponse<InputStream> response,
            InputStream bodyStream,
            boolean trackReasoningSnippets,
            @Nullable StreamListener listener,
            BooleanSupplier shouldAbort,
            AtomicReference<AbortReason> abortReason,
            Runnable triggerCancel,
            Runnable resetIdleTimer,
            AtomicReference<ScheduledFuture<?>> tickTimerRef
    ) throws IOException {
        int statusCode = response.statusCode();
        if (statusCode < 200 || statusCode >= 300) {
            String errorBody = readAllAsString(bodyStream);
            return new StreamResult(statusCode, errorBody, false, false);
        }

        String contentType = response.headers()
                .firstValue("Content-Type")
                .map(v -> v.toLowerCase(Locale.ROOT))
                .orElse("");

        boolean explicitSse = contentType.contains("text/event-stream");
        boolean explicitJson = contentType.contains("application/json") && !explicitSse;
        if (explicitJson) {
            String plainBody = readAllAsString(bodyStream);
            return new StreamResult(statusCode, plainBody, false, false);
        }

        BufferedReader reader = new BufferedReader(new InputStreamReader(bodyStream, StandardCharsets.UTF_8));
        String firstNonBlankLine = null;
        if (!explicitSse) {
            StringBuilder leadingBlank = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (shouldAbort.getAsBoolean()) {
                    triggerCancel.run();
                    return new StreamResult(statusCode, "", false, false);
                }
                resetIdleTimer.run();
                if (line.isBlank()) {
                    leadingBlank.append(line).append('\n');
                    continue;
                }
                firstNonBlankLine = line;
                break;
            }
            if (firstNonBlankLine == null) {
                return new StreamResult(statusCode, leadingBlank.toString(), false, false);
            }
            if (!firstNonBlankLine.startsWith("data:") && !firstNonBlankLine.startsWith(":")) {
                StringBuilder plain = new StringBuilder(leadingBlank);
                plain.append(firstNonBlankLine);
                char[] buf = new char[4096];
                int n;
                boolean appendedNewline = false;
                while ((n = reader.read(buf)) != -1) {
                    if (shouldAbort.getAsBoolean()) {
                        triggerCancel.run();
                        break;
                    }
                    resetIdleTimer.run();
                    if (!appendedNewline) {
                        plain.append('\n');
                        appendedNewline = true;
                    }
                    plain.append(buf, 0, n);
                }
                return new StreamResult(statusCode, plain.toString(), false, false);
            }
        }

        ReasoningSnippetTracker tracker = (trackReasoningSnippets && listener != null)
                ? new ReasoningSnippetTracker()
                : null;
        OpenAIStreamAccumulator accumulator = new OpenAIStreamAccumulator(
                tracker != null ? tracker::append : null
        );

        AtomicLong lastActivityMs = new AtomicLong(System.currentTimeMillis());
        AtomicLong lastNotifyMs = new AtomicLong(System.currentTimeMillis());

        if (listener != null || shouldAbort != null) {
            tickTimerRef.set(STREAM_SCHEDULER.scheduleAtFixedRate(() -> {
                if (abortReason.get() != null) {
                    return;
                }
                if (shouldAbort.getAsBoolean()) {
                    triggerCancel.run();
                    return;
                }
                if (tracker != null) {
                    String snippet = tracker.pollNextSnippet();
                    if (snippet != null) {
                        lastNotifyMs.set(System.currentTimeMillis());
                        try {
                            listener.onReasoningSnippet(snippet);
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                }
                if (listener != null) {
                    long now = System.currentTimeMillis();
                    if (lastActivityMs.get() > lastNotifyMs.get()
                        && (now - lastNotifyMs.get()) >= HEARTBEAT_INTERVAL_MS) {
                        lastNotifyMs.set(now);
                        try {
                            listener.onHeartbeat();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, SNIPPET_TICK_MS, SNIPPET_TICK_MS, TimeUnit.MILLISECONDS));
        }

        if (firstNonBlankLine != null) {
            lastActivityMs.set(System.currentTimeMillis());
            if (accumulator.acceptLine(firstNonBlankLine)) {
                return new StreamResult(statusCode, accumulator.toResponseJson(), true, accumulator.sawAnyDataChunk());
            }
        }

        String line;
        while ((line = reader.readLine()) != null) {
            if (shouldAbort.getAsBoolean()) {
                triggerCancel.run();
                break;
            }
            resetIdleTimer.run();
            lastActivityMs.set(System.currentTimeMillis());
            if (accumulator.acceptLine(line)) {
                break;
            }
        }

        return new StreamResult(statusCode, accumulator.toResponseJson(), true, accumulator.sawAnyDataChunk());
    }

    public static boolean isStreamOptionsRejection(int statusCode, @Nullable String body) {
        if ((statusCode != 400 && statusCode != 422) || body == null) {
            return false;
        }
        String lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("stream_options") || lower.contains("include_usage");
    }

    public static boolean isStreamingRejection(int statusCode, @Nullable String body) {
        if ((statusCode != 400 && statusCode != 406 && statusCode != 422 && statusCode != 501) || body == null) {
            return false;
        }
        if (isStreamOptionsRejection(statusCode, body)) {
            return false;
        }
        String lower = body.toLowerCase(Locale.ROOT);
        if (lower.contains("text/event-stream") || lower.contains("sse")) {
            return true;
        }
        if (!lower.contains("stream")) {
            return false;
        }
        for (String indicator : STREAMING_REJECTION_INDICATORS) {
            if (lower.contains(indicator)) {
                return true;
            }
        }
        return false;
    }

    private static String readAllAsString(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void cancelFuture(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    private static void cancelHttpFuture(@Nullable CompletableFuture<HttpResponse<InputStream>> future) {
        if (future != null) {
            future.cancel(true);
        }
    }

    private static void closeQuietly(@Nullable InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static Throwable unwrapCompletionException(Throwable throwable) {
        if (throwable instanceof java.util.concurrent.CompletionException && throwable.getCause() != null) {
            return throwable.getCause();
        }
        return throwable;
    }
}
