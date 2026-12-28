package com.github.tartaricacid.touhoulittlemaid.network.message.ai;

import com.github.tartaricacid.touhoulittlemaid.TouhouLittleMaid;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.site.AvailableSites;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSConfig;
import com.github.tartaricacid.touhoulittlemaid.ai.service.tts.TTSSite;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.NotNull;

import static com.github.tartaricacid.touhoulittlemaid.util.ResourceLocationUtil.getResourceLocation;

/**
 * 服务端 → 客户端：请玩家客户端完成一次语音合成并本地播放。
 * <p>
 * 适用于两类站点：系统语音（OS 级 TTS），以及标记为 {@code client_side} 的站点（例如 Player2）。
 * 两者的共同点是合成必须发生在玩家本机。
 * <p>
 * 只传递站点 id 与文本：客户端从自己本地的 sites 配置中解析该 id，因此地址与密钥不经过网络。
 * 音频也不需要回传——语音只播给女仆主人，客户端本地播放即可。
 * <p>
 * 类名沿用历史命名（{@code SystemAudio}），但自客户端侧 TTS 起已不限于系统语音。
 */
public record TTSClientAudioToClientPackage(String siteName, String chatText, TTSConfig config) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<TTSClientAudioToClientPackage> TYPE = new CustomPacketPayload.Type<>(getResourceLocation("tts_client_audio_to_client"));

    public static final StreamCodec<ByteBuf, TTSClientAudioToClientPackage> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public TTSClientAudioToClientPackage decode(ByteBuf byteBuf) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            String siteName = buf.readUtf();
            String chatText = buf.readUtf();
            String model = buf.readUtf();
            String language = buf.readUtf();
            return new TTSClientAudioToClientPackage(siteName, chatText, new TTSConfig(model, language));
        }

        @Override
        public void encode(ByteBuf byteBuf, TTSClientAudioToClientPackage message) {
            FriendlyByteBuf buf = new FriendlyByteBuf(byteBuf);
            buf.writeUtf(message.siteName);
            buf.writeUtf(message.chatText);
            // writeUtf 不接受 null，TTSConfig 的字段在部分站点可能为空
            buf.writeUtf(StringUtils.defaultString(message.config.model()));
            buf.writeUtf(StringUtils.defaultString(message.config.language()));
        }
    };

    public static void handle(TTSClientAudioToClientPackage message, IPayloadContext context) {
        if (context.flow().isClientbound()) {
            context.enqueueWork(() -> onHandle(message));
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static void onHandle(TTSClientAudioToClientPackage message) {
        TTSSite ttsSite = AvailableSites.getTTSSite(message.siteName);
        if (ttsSite == null || !ttsSite.enabled()) {
            // 客户端侧站点由玩家本机配置决定是否可用；没有配置时只能静默跳过，
            // 因为此时语音只是文字的附加表现，文字气泡仍会由服务端显示
            TouhouLittleMaid.LOGGER.warn(
                    "Cannot play TTS for site {}: it is missing or disabled in this client's config",
                    message.siteName);
            return;
        }
        ttsSite.client().play(message.chatText, message.config, null);
    }

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
