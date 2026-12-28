package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.ITool;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.LLMCallback;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatData;
import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.MaidAIChatManager;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.IntegerParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.Parameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Locale;

public class ManageMemoryTool implements ITool<ManageMemoryTool.Result> {
    public static final String TOOL_ID = "manage_memory";

    private static final String TOOL_DESC = "Add, update, or remove a lasting memory (max 24, 200 chars each): facts, preferences, promises, people, or landmarks. Not for temporary state. Use 1-based index from `Pinned Memories`.";

    private static final String ACTION_PARAM = "action";
    private static final String CONTENT_PARAM = "content";
    private static final String INDEX_PARAM = "index";
    private static final List<String> VALID_ACTIONS = List.of("add", "update", "remove");

    private static final Codec<Result> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf(ACTION_PARAM).forGetter(Result::action),
            Codec.STRING.optionalFieldOf(CONTENT_PARAM, StringUtils.EMPTY).forGetter(Result::content),
            Codec.INT.optionalFieldOf(INDEX_PARAM, -1).forGetter(Result::index)
    ).apply(instance, Result::new));

    @Override
    public String id() {
        return TOOL_ID;
    }

    @Override
    public String summary(EntityMaid maid) {
        return TOOL_DESC;
    }

    @Override
    public Parameter parameters(ObjectParameter root, EntityMaid maid) {
        StringParameter action = StringParameter.create()
                .setDescription("Operation to perform.")
                .addEnumValues("add", "update", "remove");
        StringParameter content = StringParameter.create()
                .setDescription("Memory text (for add/update, max 200 chars).")
                .setMaxLength(MaidAIChatData.MAX_MEMORY_LENGTH);
        IntegerParameter index = IntegerParameter.create()
                .setMinimum(1)
                .setMaximum(MaidAIChatData.MAX_PINNED_MEMORIES)
                .setDescription("1-based index (for update/remove).");

        root.addProperties(ACTION_PARAM, action, true);
        root.addProperties(CONTENT_PARAM, content, false);
        root.addProperties(INDEX_PARAM, index, false);
        return root;
    }

    @Override
    public Codec<Result> codec() {
        return CODEC;
    }

    @Override
    public LLMCallback onCall(String toolCallId, Result result, LLMCallback callback) {
        String action = result.action().trim().toLowerCase(Locale.ROOT);
        MaidAIChatManager manager = callback.getChatManager();

        return switch (action) {
            case "add" -> this.handleAdd(toolCallId, result.content(), callback, manager);
            case "update" -> this.handleUpdate(toolCallId, result.index(), result.content(), callback, manager);
            case "remove" -> this.handleRemove(toolCallId, result.index(), callback, manager);
            default -> callback.addToolResult(
                    ITool.invalidParam(ACTION_PARAM, VALID_ACTIONS, "Unknown action '%s'".formatted(result.action())),
                    toolCallId
            );
        };
    }

    private LLMCallback handleAdd(String toolCallId, String content, LLMCallback callback, MaidAIChatManager manager) {
        String normalized = MaidAIChatData.normalizeMemoryEntry(content);
        if (StringUtils.isBlank(normalized)) {
            return callback.addToolResult("Failed to add memory: content cannot be empty.", toolCallId);
        }
        int existingIndex = manager.findPinnedMemoryIndex(normalized);
        if (existingIndex > 0) {
            return callback.addToolResult("Already remembered as [%d]: %s".formatted(existingIndex, normalized), toolCallId);
        }
        int addedIndex = manager.addPinnedMemory(normalized);
        if (addedIndex == -2) {
            return callback.addToolResult("Memory Journal is full (%d/%d). Update or remove an existing memory first."
                    .formatted(MaidAIChatData.MAX_PINNED_MEMORIES, MaidAIChatData.MAX_PINNED_MEMORIES), toolCallId);
        }
        if (addedIndex < 1) {
            return callback.addToolResult("Failed to add memory.", toolCallId);
        }
        return callback.addToolResult("Remembered as [%d]: %s".formatted(addedIndex, normalized), toolCallId);
    }

    private LLMCallback handleUpdate(String toolCallId, int index, String content, LLMCallback callback, MaidAIChatManager manager) {
        String normalized = MaidAIChatData.normalizeMemoryEntry(content);
        if (StringUtils.isBlank(normalized)) {
            return callback.addToolResult("Failed to update memory: content cannot be empty.", toolCallId);
        }
        if (!manager.updatePinnedMemory(index, normalized)) {
            return callback.addToolResult("Invalid memory index [%d]. Current count: %d."
                    .formatted(index, manager.getPinnedMemories().size()), toolCallId);
        }
        return callback.addToolResult("Updated memory [%d]: %s".formatted(index, normalized), toolCallId);
    }

    private LLMCallback handleRemove(String toolCallId, int index, LLMCallback callback, MaidAIChatManager manager) {
        String removed = manager.removePinnedMemory(index);
        if (removed == null) {
            return callback.addToolResult("Invalid memory index [%d]. Current count: %d."
                    .formatted(index, manager.getPinnedMemories().size()), toolCallId);
        }
        return callback.addToolResult("Removed memory [%d]: %s".formatted(index, removed), toolCallId);
    }

    @Override
    public Component invocationSummaryComponent(Result result) {
        String action = result.action().trim().toLowerCase(Locale.ROOT);
        return switch (action) {
            case "add" -> Component.translatable("ai.touhou_little_maid.chat.tool_call.manage_memory.add")
                    .withStyle(ChatFormatting.GRAY);
            case "update" -> Component.translatable("ai.touhou_little_maid.chat.tool_call.manage_memory.update")
                    .withStyle(ChatFormatting.GRAY);
            case "remove" -> Component.translatable("ai.touhou_little_maid.chat.tool_call.manage_memory.remove")
                    .withStyle(ChatFormatting.GRAY);
            default -> Component.empty();
        };
    }

    public record Result(String action, String content, int index) {
    }
}

