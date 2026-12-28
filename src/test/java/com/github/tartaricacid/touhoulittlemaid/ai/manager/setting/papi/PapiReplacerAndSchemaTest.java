package com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.prompts.MaidContexts;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.FunctionTool;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.ObjectParameter;
import com.github.tartaricacid.touhoulittlemaid.ai.service.function.schema.parameter.StringParameter;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PapiReplacerAndSchemaTest {
    private static final Gson GSON = new Gson();

    @Test
    public void defaultSameLanguageSettingIsCompactAndSinglePart() {
        String prompt = PapiReplacer.replaceSetting(
                "A cheerful shrine maiden.",
                "Reimu",
                "en_us",
                "en_us",
                "No skills are currently available.",
                "1.21.1",
                true
        );

        assertTrue("Expected compact prompt < 6200 chars, got " + prompt.length(), prompt.length() < 6200);
        assertFalse(prompt.contains("${"));
        assertFalse(prompt.contains("Part 1"));
        assertFalse(prompt.contains("Part 2"));
        assertFalse(prompt.contains("\n---\n"));
        assertTrue(prompt.contains("timeskip"));
        assertTrue(prompt.contains("[emote:emotion,motion]"));
        assertTrue(prompt.contains("Character Setting wins"));
        assertTrue(prompt.contains("Reimu"));
        assertTrue(prompt.contains("1.21.1"));
        assertTrue(prompt.contains("single roleplay reply"));
    }

    @Test
    public void normalizedLanguageAndTtsDisabledUseSinglePart() {
        String normalized = PapiReplacer.replaceSetting(
                "Test persona.",
                "Master",
                "en-US",
                "en_us",
                "No skills are currently available.",
                "1.21.1",
                true
        );
        assertFalse(normalized.contains("Part 1"));
        assertFalse(normalized.contains("\n---\n"));

        String ttsDisabled = PapiReplacer.replaceSetting(
                "Test persona.",
                "Master",
                "en_us",
                "ja_jp",
                "No skills are currently available.",
                "1.21.1",
                false
        );
        assertFalse(ttsDisabled.contains("Part 1"));
        assertFalse(ttsDisabled.contains("\n---\n"));
    }

    @Test
    public void differentLanguageWithTtsEnabledUsesTwoPartFormat() {
        String prompt = PapiReplacer.replaceSetting(
                "Test persona.",
                "Master",
                "en_us",
                "ja_jp",
                "No skills are currently available.",
                "1.21.1",
                true
        );

        assertFalse(prompt.contains("${"));
        assertTrue(prompt.contains("Part 1"));
        assertTrue(prompt.contains("Part 2"));
        assertTrue(prompt.contains("\n---\n"));
        assertTrue(prompt.contains("Japanese"));
    }

    @Test
    public void formatHealthOmitsFractionForWholeNumbers() {
        assertEquals("20/20", MaidContexts.formatHealth(20.0F, 20.0F));
        assertEquals("18.5/20", MaidContexts.formatHealth(18.5F, 20.0F));
        assertEquals("12/19.5", MaidContexts.formatHealth(12.0F, 19.5F));
    }

    @Test
    public void objectParameterPreservesOrderAndOmitsEmptyRequired() {
        ObjectParameter params = ObjectParameter.create()
                .addProperties("zeta", StringParameter.create().setDescription("z"), false)
                .addProperties("alpha", StringParameter.create().setDescription("a"), false)
                .addProperties("middle", StringParameter.create().setDescription("m"), false);

        JsonObject json = JsonParser.parseString(GSON.toJson(params)).getAsJsonObject();
        assertFalse(json.has("required"));
        List<String> keys = List.copyOf(json.getAsJsonObject("properties").keySet());
        assertEquals(List.of("zeta", "alpha", "middle"), keys);

        params.addRequired("alpha");
        JsonObject withRequired = JsonParser.parseString(GSON.toJson(params)).getAsJsonObject();
        assertTrue(withRequired.has("required"));
        assertEquals("alpha", withRequired.getAsJsonArray("required").get(0).getAsString());
    }

    @Test
    public void functionToolOmitsStrictByDefault() {
        FunctionTool tool = FunctionTool.create()
                .setName("sample_tool")
                .setDescription("desc")
                .setParameters(ObjectParameter.create());

        JsonObject json = JsonParser.parseString(GSON.toJson(tool)).getAsJsonObject();
        assertFalse(json.has("strict"));

        tool.setStrict(true);
        JsonObject explicitJson = JsonParser.parseString(GSON.toJson(tool)).getAsJsonObject();
        assertTrue(explicitJson.get("strict").getAsBoolean());
    }
}
