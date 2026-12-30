package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ErrorCode;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAIClient;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.ClientLLMProgressPacket;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.ClientLLMRequestPacket;
import com.github.tartaricacid.touhoulittlemaid.network.message.ai.ClientLLMResponsePacket;
import com.google.common.base.Utf8;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 服务端侧的待处理请求登记表。
 * <p>
 * 标记为 {@code client_side} 的站点（例如 Player2）无法由服务端访问：其地址指向玩家本机。
 * 这类请求会被派发给女仆主人所在的客户端执行，服务端在此登记并等待回传。
 * <p>
 * 回传的响应体仍由服务端解析（{@link LLMOpenAIClient#handleResult}），
 * 因此工具调用、历史写入与 token 统计等逻辑不受传输方式影响。
 */
@EventBusSubscriber
public final class ClientSideLLMRequests {
    /**
     * 等待客户端回传的超时时间。
     * <p>
     * 刻意比客户端自身的 HTTP 超时略长，好让客户端有机会先回传具体的失败原因，
     * 而不是让服务端先一步放弃。
     */
    private static final long TIMEOUT_SECONDS = 660;
    private static final long STREAM_IDLE_TIMEOUT_SECONDS = 210;
    private static final long STREAM_MAX_TOTAL_SECONDS = 1860;

    private static final ScheduledExecutorService TIMEOUT_SCHEDULER = createTimeoutScheduler();

    private static ScheduledExecutorService createTimeoutScheduler() {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "tlm-client-llm-timeout");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

    private static final Map<UUID, Pending> PENDING = Maps.newConcurrentMap();

    private ClientSideLLMRequests() {
    }

    private record Pending(LLMCallback callback, LLMOpenAIClient client, UUID playerId,
                           CompletableFuture<ClientLLMResponsePacket> future,
                           boolean streaming,
                           AtomicLong lastActivityNanos,
                           AtomicReference<ScheduledFuture<?>> idleTimeoutRef,
                           @Nullable ScheduledFuture<?> totalTimeoutTask) {
    }

    /**
     * 将一次请求派发给指定玩家的客户端。
     *
     * @param player           女仆主人所在的玩家，由他的客户端执行请求
     * @param siteId           站点 id，由客户端在本机配置中解析
     * @param body             已序列化好的请求体
     * @param streaming        本次请求是否启用 SSE 流式响应
     * @param allowTemperature 本次请求是否允许客户端按本地模型配置注入 temperature
     * @param callback         聊天回调，响应回来后继续走正常流程
     * @param client           发起本次请求的客户端实例，用于解析回传结果
     */
    public static void dispatch(ServerPlayer player, String siteId, String body, boolean streaming,
                                boolean allowTemperature, LLMCallback callback, LLMOpenAIClient client) {
        // 超出数据包上限时直接失败，否则会在编码阶段抛异常，得到的是难以定位的报错
        if (ClientLLMRequestPacket.isBodyTooLarge(body)) {
            String message = "The request for site %s is too large to send to the client (%d bytes, limit %d)"
                    .formatted(siteId, Utf8.encodedLength(body), ClientLLMRequestPacket.MAX_BODY_BYTES);
            callback.onFailure(null, new Throwable(message), ErrorCode.CLIENT_SIDE_ERROR);
            return;
        }

        UUID requestId = UUID.randomUUID();
        CompletableFuture<ClientLLMResponsePacket> future = new CompletableFuture<>();
        AtomicLong lastActivityNanos = new AtomicLong(System.nanoTime());
        AtomicReference<ScheduledFuture<?>> idleTimeoutRef = new AtomicReference<>();
        ScheduledFuture<?> totalTimeoutTask = null;

        if (streaming) {
            totalTimeoutTask = TIMEOUT_SCHEDULER.schedule(() ->
                            future.completeExceptionally(new TimeoutException(
                                    "Timed out after %d seconds waiting for the client LLM stream".formatted(STREAM_MAX_TOTAL_SECONDS)
                            )),
                    STREAM_MAX_TOTAL_SECONDS, TimeUnit.SECONDS);
            startIdleTimeout(lastActivityNanos, idleTimeoutRef, future);
        } else {
            future.orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        Pending pending = new Pending(callback, client, player.getUUID(), future, streaming,
                lastActivityNanos, idleTimeoutRef, totalTimeoutTask);
        PENDING.put(requestId, pending);

        ScheduledFuture<?> finalTotalTask = totalTimeoutTask;
        future.whenComplete((response, throwable) -> {
            PENDING.remove(requestId);
            ScheduledFuture<?> idleTask = idleTimeoutRef.getAndSet(null);
            if (idleTask != null) {
                idleTask.cancel(false);
            }
            if (finalTotalTask != null) {
                finalTotalTask.cancel(false);
            }

            // 玩家在请求完成前离线：静默放弃，只清理等待气泡，不发送任何聊天消息
            if (throwable instanceof CancellationException) {
                clearWaitingBubble(callback);
                TouhouLittleMaid.LOGGER.info("Abandoned client-side LLM request {}: the player disconnected", requestId);
                return;
            }
            if (throwable != null) {
                String message = StringUtils.isNotBlank(throwable.getMessage())
                        ? throwable.getMessage()
                        : "Timed out after %d seconds waiting for the client to run the request"
                        .formatted(streaming ? STREAM_IDLE_TIMEOUT_SECONDS : TIMEOUT_SECONDS);
                if (client.tryClientSideFallback(callback, message)) {
                    return;
                }
                callback.onFailure(null, new Throwable(message), ErrorCode.REQUEST_SENDING_ERROR);
                return;
            }
            // 客户端侧的失败（站点未配置、网络异常等）——这是玩家本机的问题，需要明确告诉他
            if (response.error() != null) {
                if (client.tryClientSideFallback(callback, response.error())) {
                    return;
                }
                callback.onFailure(null, new Throwable(response.error()), ErrorCode.CLIENT_SIDE_ERROR);
                return;
            }
            client.handleResult(callback, response.statusCode(), response.body(), null, null);
        });

        PacketDistributor.sendToPlayer(player, new ClientLLMRequestPacket(requestId, siteId, body, allowTemperature));
    }

    public static void onProgressOnServer(ClientLLMProgressPacket message, IPayloadContext context) {
        Pending pending = PENDING.get(message.requestId());
        if (pending == null) {
            return;
        }
        if (!(context.player() instanceof ServerPlayer player) || !pending.playerId().equals(player.getUUID())) {
            TouhouLittleMaid.LOGGER.warn("Ignored a client-side LLM progress packet for request {} from an unexpected player",
                    message.requestId());
            return;
        }
        if (pending.streaming() && !pending.future().isDone()) {
            pending.lastActivityNanos().set(System.nanoTime());
        }
        if (StringUtils.isNotBlank(message.snippet())) {
            pending.callback().updateReasoningPreview(message.snippet());
        }
    }

    // 单一自续期空闲定时器：收到进度包仅更新 lastActivityNanos，避免频繁取消与重排
    private static void startIdleTimeout(AtomicLong lastActivityNanos,
                                         AtomicReference<ScheduledFuture<?>> idleTimeoutRef,
                                         CompletableFuture<ClientLLMResponsePacket> future) {
        long idleTimeoutNanos = TimeUnit.SECONDS.toNanos(STREAM_IDLE_TIMEOUT_SECONDS);
        AtomicReference<Runnable> checkRef = new AtomicReference<>();
        checkRef.set(() -> {
            if (future.isDone()) {
                return;
            }
            long remainingNanos = idleTimeoutNanos - (System.nanoTime() - lastActivityNanos.get());
            if (remainingNanos <= 0L) {
                future.completeExceptionally(new TimeoutException(
                        "Timed out after %d seconds waiting for client LLM stream progress".formatted(STREAM_IDLE_TIMEOUT_SECONDS)
                ));
                return;
            }
            ScheduledFuture<?> next = TIMEOUT_SCHEDULER.schedule(checkRef.get(), remainingNanos, TimeUnit.NANOSECONDS);
            idleTimeoutRef.set(next);
            if (future.isDone()) {
                ScheduledFuture<?> latest = idleTimeoutRef.getAndSet(null);
                if (latest != null) {
                    latest.cancel(false);
                }
            }
        });
        idleTimeoutRef.set(TIMEOUT_SCHEDULER.schedule(checkRef.get(), idleTimeoutNanos, TimeUnit.NANOSECONDS));
    }

    /**
     * 处理客户端回传的响应。
     * <p>
     * 只有当初被派发的那名玩家才有权回传结果，避免其他玩家伪造响应。
     */
    public static void completeOnServer(ClientLLMResponsePacket message, IPayloadContext context) {
        Pending pending = PENDING.get(message.requestId());
        if (pending == null) {
            // 已超时或被放弃，忽略迟到的响应
            return;
        }
        if (!(context.player() instanceof ServerPlayer player) || !pending.playerId().equals(player.getUUID())) {
            TouhouLittleMaid.LOGGER.warn("Ignored a client-side LLM response for request {} from an unexpected player",
                    message.requestId());
            return;
        }
        pending.future().complete(message);
    }

    /**
     * 玩家离线时放弃其名下所有待处理请求，避免登记表堆积。
     */
    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        // 先收集再取消：cancel 会同步触发 whenComplete 并回头从 PENDING 中删除条目，
        // 直接在 forEach 里取消会在遍历过程中修改map
        List<CompletableFuture<ClientLLMResponsePacket>> abandoned = Lists.newArrayList();
        PENDING.forEach((requestId, pending) -> {
            if (pending.playerId().equals(player.getUUID())) {
                abandoned.add(pending.future());
            }
        });
        // cancel 会以 CancellationException 结束 future，从而走静默放弃分支
        abandoned.forEach(future -> future.cancel(false));
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        List<CompletableFuture<ClientLLMResponsePacket>> abandoned = Lists.newArrayList();
        PENDING.forEach((requestId, pending) -> abandoned.add(pending.future()));
        PENDING.clear();
        abandoned.forEach(future -> future.cancel(false));
    }

    private static void clearWaitingBubble(LLMCallback callback) {
        EntityMaid maid = callback.getMaid();
        long bubbleId = callback.getWaitingChatBubbleId();
        callback.runOnServerThread(() -> {
            callback.getChatManager().getHistorySummaryManager().stopHistorySummary();
            callback.getChatManager().endChat();
            maid.getChatBubbleManager().removeChatBubble(bubbleId);
        });
    }
}