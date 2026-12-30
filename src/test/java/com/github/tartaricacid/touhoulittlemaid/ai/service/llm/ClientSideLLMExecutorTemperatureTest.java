package com.github.tartaricacid.touhoulittlemaid.ai.service.llm;

import com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai.LLMOpenAISite;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClientSideLLMExecutorTemperatureTest {
    private static final ResourceLocation ICON = ResourceLocation.fromNamespaceAndPath("touhou_little_maid", "textures/test.png");

    private static LLMOpenAISite localSite() {
        return new LLMOpenAISite(
                "player2",
                ICON,
                "http://127.0.0.1:4315/v1/chat/completions",
                true,
                "",
                false,
                false,
                true,
                Map.of(),
                List.of(
                        new LLMOpenAISite.ModelEntry("inherit-model"),
                        new LLMOpenAISite.ModelEntry("override-model", false, 0.7),
                        new LLMOpenAISite.ModelEntry("omit-model", false, -1.0)
                )
        );
    }

    private static JsonObject parse(String body) {
        return JsonParser.parseString(body).getAsJsonObject();
    }

    @Test
    public void prepareRequestBodyAppliesLocalTemperatureOverridesWhenAllowed() {
        LLMOpenAISite site = localSite();

        // Local override injects temperature when missing
        String overrideNoServer = "{\"model\":\"override-model\",\"stream\":true,\"messages\":[]}";
        var overrideResult = ClientSideLLMExecutor.prepareRequestBody(site, overrideNoServer, true);
        assertTrue(overrideResult.streaming());
        assertEquals(0.7, parse(overrideResult.body()).get("temperature").getAsDouble(), 1e-9);

        // Local override replaces server temperature
        String overrideWithServer = "{\"model\":\"override-model\",\"temperature\":1.1,\"messages\":[]}";
        var overrideReplaceResult = ClientSideLLMExecutor.prepareRequestBody(site, overrideWithServer, true);
        assertEquals(0.7, parse(overrideReplaceResult.body()).get("temperature").getAsDouble(), 1e-9);

        // Local explicit omit (-1) removes server temperature
        String omitWithServer = "{\"model\":\"omit-model\",\"temperature\":0.9,\"messages\":[]}";
        var omitResult = ClientSideLLMExecutor.prepareRequestBody(site, omitWithServer, true);
        assertFalse(parse(omitResult.body()).has("temperature"));

        // Local inherit (null) preserves server temperature
        String inheritWithServer = "{\"model\":\"inherit-model\",\"temperature\":0.8,\"messages\":[]}";
        var inheritResult = ClientSideLLMExecutor.prepareRequestBody(site, inheritWithServer, true);
        assertEquals(0.8, parse(inheritResult.body()).get("temperature").getAsDouble(), 1e-9);
    }

    @Test
    public void prepareRequestBodyStripsAndSkipsTemperatureWhenDisallowed() {
        LLMOpenAISite site = localSite();

        // Does not inject local override when disallowed (e.g. sub-agent or after rejection fallback)
        String noTemp = "{\"model\":\"override-model\",\"messages\":[]}";
        var noTempResult = ClientSideLLMExecutor.prepareRequestBody(site, noTemp, false);
        assertFalse(parse(noTempResult.body()).has("temperature"));

        // Strips any existing temperature field when disallowed
        String withTemp = "{\"model\":\"override-model\",\"temperature\":0.9,\"messages\":[]}";
        var strippedResult = ClientSideLLMExecutor.prepareRequestBody(site, withTemp, false);
        assertFalse(parse(strippedResult.body()).has("temperature"));
    }
}
