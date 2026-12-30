package com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.EquipmentMaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ContainerTransferTool.ItemRequest;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.tool.implement.ContainerTransferTool.Result;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.FunctionTool;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ContainerTransferToolTest {
    private static final Gson GSON = new Gson();

    @Test
    public void codecParsesLegacySingleItemFormat() {
        JsonObject raw = JsonParser.parseString("""
                {"action":"fetch","item_name":"wheat","count":128}
                """).getAsJsonObject();

        Result parsed = ContainerTransferTool.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        List<ItemRequest> resolved = ContainerTransferTool.resolveRequestedItems(parsed);

        assertEquals("fetch", parsed.action());
        assertEquals(List.of(new ItemRequest("wheat", 128)), resolved);
    }

    @Test
    public void codecParsesMultiItemArrayFormat() {
        JsonObject raw = JsonParser.parseString("""
                {
                  "action": "deposit",
                  "items": [
                    {"item_name": "wheat", "count": 128},
                    {"item_name": "carrot", "count": -1},
                    {"item_name": "egg"}
                  ]
                }
                """).getAsJsonObject();

        Result parsed = ContainerTransferTool.CODEC.parse(JsonOps.INSTANCE, raw).getOrThrow();
        List<ItemRequest> resolved = ContainerTransferTool.resolveRequestedItems(parsed);

        assertEquals("deposit", parsed.action());
        assertEquals(List.of(
                new ItemRequest("wheat", 128),
                new ItemRequest("carrot", -1),
                new ItemRequest("egg", 1)
        ), resolved);
    }

    @Test
    public void resolveRequestedItemsMergesDuplicatesAndCaps() {
        List<ItemRequest> items = new ArrayList<>();
        items.add(new ItemRequest("wheat", 40));
        items.add(new ItemRequest("  WHEAT ", 88));
        items.add(new ItemRequest("carrot", 10));
        items.add(new ItemRequest("carrot", -1));
        items.add(new ItemRequest("   ", 5));
        for (int i = 0; i < 15; i++) {
            items.add(new ItemRequest("item_" + i, 2));
        }

        Result result = new Result(
                "fetch",
                "wheat",
                12,
                items,
                false,
                "",
                Optional.empty(),
                Optional.empty(),
                Optional.empty()
        );
        List<ItemRequest> resolved = ContainerTransferTool.resolveRequestedItems(result);

        assertEquals(ContainerTransferTool.MAX_ITEMS_PER_CALL, resolved.size());
        assertEquals(new ItemRequest("wheat", 140), resolved.get(0));
        assertEquals(new ItemRequest("carrot", -1), resolved.get(1));
        assertEquals(new ItemRequest("item_0", 2), resolved.get(2));
        assertEquals(new ItemRequest("item_9", 2), resolved.get(11));
    }

    @Test
    public void parametersSchemaExposesItemsArrayAndOptionalLegacyFields() {
        ContainerTransferTool tool = new ContainerTransferTool();
        FunctionTool fn = FunctionTool.create()
                .setName(tool.id())
                .setDescription(tool.summary(null))
                .setParameters(tool.parameters(ObjectParameter.create(), null));

        JsonObject json = JsonParser.parseString(GSON.toJson(fn.build())).getAsJsonObject();
        JsonObject params = json.getAsJsonObject("function").getAsJsonObject("parameters");
        JsonArray required = params.getAsJsonArray("required");
        assertEquals(1, required.size());
        assertEquals("action", required.get(0).getAsString());

        JsonObject props = params.getAsJsonObject("properties");
        assertTrue(props.has("items"));
        assertTrue(props.has("item_name"));
        assertTrue(props.has("count"));

        JsonObject itemsSchema = props.getAsJsonObject("items");
        assertEquals("array", itemsSchema.get("type").getAsString());
        JsonObject itemObj = itemsSchema.getAsJsonObject("items");
        assertEquals("object", itemObj.get("type").getAsString());
        assertTrue(itemObj.getAsJsonObject("properties").has("item_name"));
        assertTrue(itemObj.getAsJsonObject("properties").has("count"));
    }

    @Test
    public void formatSummaryLabelHandlesSingleAndMultipleItems() {
        assertEquals("items", ContainerTransferTool.formatSummaryLabel(List.of()));
        assertEquals("Wheat", ContainerTransferTool.formatSummaryLabel(List.of(new ItemRequest("Wheat", 64))));
        assertEquals("Wheat (+2)", ContainerTransferTool.formatSummaryLabel(List.of(
                new ItemRequest("Wheat", 64),
                new ItemRequest("Carrot", 16),
                new ItemRequest("Egg", 8)
        )));
    }

    @Test
    public void formatSlotSpaceNoteFormatsFreeAndFullStates() {
        assertEquals("(10/12 slots free)", EquipmentMaidContexts.formatSlotSpaceNote(10, 12));
        assertEquals("(0/12 slots free, FULL)", EquipmentMaidContexts.formatSlotSpaceNote(0, 12));
        assertEquals("(0/0 slots free)", EquipmentMaidContexts.formatSlotSpaceNote(-3, -1));
        assertEquals("(12/12 slots free)", EquipmentMaidContexts.formatSlotSpaceNote(25, 12));
    }
}
