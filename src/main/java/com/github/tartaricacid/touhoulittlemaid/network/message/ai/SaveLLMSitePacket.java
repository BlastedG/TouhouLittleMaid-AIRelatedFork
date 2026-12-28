package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.SerializableSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.SerializerRegister;
import com.github.tartaricacid.touhoulittlemaid.ai.service.ServiceType;
import com.github.tartaricacid.touhoulittlemaid.ai.service.Site;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.LLMSite;
import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.github.tartaricacid.touhoulittlemaid.network.NetworkHandler;
import com.github.tartaricacid.touhoulittlemaid.util.GameModeUtil;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

public record SaveLLMSitePacket(Action action, @Nullable String siteId, boolean enabled,
                                @Nullable LLMSite site) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SaveLLMSitePacket> TYPE = new CustomPacketPayload.Type<>(getResourceLocation("save_llm_site"));
    public static final StreamCodec<ByteBuf, SaveLLMSitePacket> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public SaveLLMSitePacket decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            Action action = Action.valueOf(buf.readUtf());
            String siteId = StringUtils.trimToNull(buf.readUtf());
            boolean enabled = buf.readBoolean();
            LLMSite site = null;

            if (buf.readBoolean()) {
                String apiType = buf.readUtf();
                SerializableSite<LLMSite> serializer = getSerializer(apiType);
                site = serializer == null ? null : serializer.fromNetwork(buf);
            }
            return new SaveLLMSitePacket(action, siteId, enabled, site);
        }

        @Override
        public void encode(ByteBuf byteBuf, SaveLLMSitePacket message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeUtf(message.action.name());
            buf.writeUtf(StringUtils.defaultString(message.siteId));
            buf.writeBoolean(message.enabled);

            boolean writeSite = message.site != null && (message.action == Action.CREATE || message.action == Action.UPDATE);
            buf.writeBoolean(writeSite);
            if (writeSite) {
                buf.writeUtf(message.site.getApiType());
                SerializableSite<LLMSite> serializer = getSerializer(message.site.getApiType());
                if (serializer != null) {
                    serializer.writeToNetwork(message.site, buf);
                }
            }
        }
    };

    public static SaveLLMSitePacket create(LLMSite site) {
        return new SaveLLMSitePacket(Action.CREATE, site.id(), site.enabled(), site);
    }

    public static SaveLLMSitePacket update(LLMSite site) {
        return new SaveLLMSitePacket(Action.UPDATE, site.id(), site.enabled(), site);
    }

    public static SaveLLMSitePacket delete(String siteId) {
        return new SaveLLMSitePacket(Action.DELETE, siteId, false, null);
    }

    public static SaveLLMSitePacket toggle(String siteId, boolean enabled) {
        return new SaveLLMSitePacket(Action.TOGGLE, siteId, enabled, null);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SaveLLMSitePacket message, IPayloadContext context) {
        if (context.flow().isServerbound()) {
            context.enqueueWork(() -> onHandle(message, (ServerPlayer) context.player()));
        }
    }

    private static void onHandle(SaveLLMSitePacket message, @Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (!GameModeUtil.canEditSite(player)) {
            return;
        }

        boolean changed = switch (message.action) {
            case CREATE -> createSite(message.site);
            case UPDATE -> updateSite(message.site);
            case DELETE -> deleteSite(message.siteId);
            case TOGGLE -> toggleSite(message.siteId, message.enabled);
        };
        if (!changed) {
            return;
        }

        AvailableSites.saveSites();
        NetworkHandler.sendToClientPlayer(new SyncAISitesPacket(AvailableSites.LLM_SITES, AvailableSites.TTS_SITES, false), player);
    }

    private static boolean createSite(@Nullable LLMSite site) {
        if (site == null || StringUtils.isBlank(site.id()) || AvailableSites.LLM_SITES.containsKey(site.id())) {
            return false;
        }
        AvailableSites.LLM_SITES.put(site.id(), site);
        return true;
    }

    private static boolean updateSite(@Nullable LLMSite site) {
        if (site == null || StringUtils.isBlank(site.id())) {
            return false;
        }
        // client_side / has_thinking_field / uses_reasoning_object 是服务端的策略声明，不是玩家偏好：
        // 请求体由服务端构建，这三个标志决定请求形态以及由哪一方执行，
        // 因此一律以服务端现有配置为准，不允许被客户端上传的对象覆盖。
        // 否则客户端一旦在编辑时把 client_side 置回 false，站点会静默退回服务端执行。
        LLMSite existing = AvailableSites.LLM_SITES.get(site.id());
        if (existing instanceof LLMOpenAISite oldSite && site instanceof LLMOpenAISite newSite) {
            site = new LLMOpenAISite(newSite.id(), newSite.icon(), newSite.url(), newSite.enabled(),
                    newSite.secretKey(), oldSite.hasThinkingField(), oldSite.usesReasoningObject(),
                    oldSite.clientSide(), newSite.headers(), newSite.modelEntries());
        }
        AvailableSites.LLM_SITES.put(site.id(), site);
        return true;
    }

    private static boolean deleteSite(@Nullable String siteId) {
        if (StringUtils.isBlank(siteId)) {
            return false;
        }
        return AvailableSites.LLM_SITES.remove(siteId) != null;
    }

    private static boolean toggleSite(@Nullable String siteId, boolean enabled) {
        if (StringUtils.isBlank(siteId)) {
            return false;
        }
        LLMSite site = AvailableSites.LLM_SITES.get(siteId);
        if (site == null) {
            return false;
        }
        site.setEnabled(enabled);
        return true;
    }

    @SuppressWarnings("unchecked")
    private static SerializableSite<LLMSite> getSerializer(String apiType) {
        SerializableSite<? extends Site> serializer = SerializerRegister.getSerializer(ServiceType.LLM, apiType);
        if (serializer == null) {
            return null;
        }
        return (SerializableSite<LLMSite>) serializer;
    }

    public enum Action {
        CREATE,
        UPDATE,
        DELETE,
        TOGGLE
    }
}
