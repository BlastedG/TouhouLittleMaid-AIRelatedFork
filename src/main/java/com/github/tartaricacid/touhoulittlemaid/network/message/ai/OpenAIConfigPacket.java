package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.util.GameModeUtil;
import com.google.common.collect.Maps;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

@SuppressWarnings("InstantiationOfUtilityClass")
public record OpenAIConfigPacket() implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<OpenAIConfigPacket> TYPE = new CustomPacketPayload.Type<>(getResourceLocation("open_ai_config"));
    public static final StreamCodec<ByteBuf, OpenAIConfigPacket> STREAM_CODEC = StreamCodec.of(
            (byteBuf, message) -> {
            },
            byteBuf -> new OpenAIConfigPacket()
    );

    public static void sendToServer() {
        PacketDistributor.sendToServer(new OpenAIConfigPacket());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(OpenAIConfigPacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> onHandle((ServerPlayer) context.player()));
        }
    }

    private static void onHandle(@Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }

        boolean canEdit = GameModeUtil.canEditSite(player);
        // 无权限的玩家同样需要站点列表：他们得为女仆选择服务商，而客户端侧站点还要他们自己配置。
        // 但服务端的密钥不能下发，因此无权限时把 secret_key 抹掉再发。
        Map<String, LLMSite> llmSites = canEdit
                ? AvailableSites.LLM_SITES
                : withoutSecretKeys(AvailableSites.LLM_SITES);
        // 无权限玩家只拿到客户端侧 TTS 站点：这些站点由玩家本机合成语音，需要他们自己配置。
        // 其余 TTS 类型（fishaudio / siliconflow / minimax / gptsovits）的序列化带密钥，不能下发。
        Map<String, TTSSite> ttsSites = canEdit
                ? AvailableSites.TTS_SITES
                : clientSideTTSSites(AvailableSites.TTS_SITES);
        NetworkHandler.sendToClientPlayer(new SyncAISitesPacket(llmSites, ttsSites, !canEdit), player);
    }

    /**
     * 挑出客户端侧的 TTS 站点。
     * <p>
     * 这些站点的请求由玩家本机完成，配置属于玩家自己，因此必须下发给他们。
     * <p>
     * 不抹密钥是安全的：只有序列化里带 {@code client_side} 字段的站点才可能返回 true，
     * 而带密钥的 TTS 类型（fishaudio / siliconflow / minimax / gptsovits）都没有该字段，
     * 因此永远不会被这个过滤器选中。
     */
    private static Map<String, TTSSite> clientSideTTSSites(Map<String, TTSSite> sites) {
        Map<String, TTSSite> copy = Maps.newHashMap();
        sites.forEach((id, site) -> {
            if (site.clientSide()) {
                copy.put(id, site);
            }
        });
        return copy;
    }

    /**
     * 复制一份不含密钥的站点表。
     * <p>
     * 必须复制而不能直接修改：{@code AvailableSites.LLM_SITES} 是服务端实际使用的对象，
     * 抹掉密钥会让服务端自己的请求全部失败。
     */
    private static Map<String, LLMSite> withoutSecretKeys(Map<String, LLMSite> sites) {
        Map<String, LLMSite> copy = Maps.newHashMap();
        sites.forEach((id, site) -> {
            if (site instanceof LLMOpenAISite openAISite) {
                copy.put(id, new LLMOpenAISite(openAISite.id(), openAISite.icon(), openAISite.url(),
                        openAISite.enabled(), StringUtils.EMPTY, openAISite.hasThinkingField(),
                        openAISite.usesReasoningObject(), openAISite.clientSide(),
                        openAISite.headers(), openAISite.modelEntries()));
            } else {
                copy.put(id, site);
            }
        });
        return copy;
    }
}
