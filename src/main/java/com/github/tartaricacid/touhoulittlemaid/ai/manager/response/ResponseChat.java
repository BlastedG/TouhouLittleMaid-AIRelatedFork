package com.github.tartaricacid.touhoulittlemaid.ai.manager.response;

import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ResponseChat {
    private static final Pattern EMOTE_TAG_PATTERN = Pattern.compile(
            "(?i)"
            + "\\[\\s*emote(?:(?:\\s*:\\s*|\\s+)([^\\[\\]\\r\\n]{0,64}?)(?:\\s*\\](?:\\s*\\[\\s*/\\s*emote\\s*\\])?|\\s*\\[\\s*/\\s*emote\\s*\\])|\\s*\\]\\s*([^\\[\\]\\r\\n]{0,64}?)\\s*\\[\\s*/\\s*emote\\s*\\])"
            + "|"
            + "<\\s*emote(?:(?:\\s*:\\s*|\\s+)([^<>\\r\\n]{0,64}?)(?:\\s*/?\\s*>(?:\\s*<\\s*/\\s*emote\\s*>)?|\\s*<\\s*/\\s*emote\\s*>)|\\s*>\\s*([^<>\\r\\n]{0,64}?)\\s*<\\s*/\\s*emote\\s*>)"
    );
    private static final Pattern STRAY_CLOSING_EMOTE_PATTERN = Pattern.compile(
            "(?i)(?:<\\s*/\\s*emote\\s*>|\\[\\s*/\\s*emote\\s*\\])"
    );
    private static final Pattern EMOTE_TOKEN_SPLIT = Pattern.compile("[,;/|\\s]+");
    private static final Pattern HORIZONTAL_SPACES = Pattern.compile("[ \\t]{2,}");
    private static final Pattern TRAILING_LINE_SPACES = Pattern.compile("[ \\t]+(\\r?\\n)");
    private static final Pattern LEADING_LINE_SPACES = Pattern.compile("(\\r?\\n)[ \\t]+");

    public String chatText;
    public String ttsText;
    @Nullable
    private final String emotion;
    private final String motion;

    public ResponseChat(String input) {
        if (input == null) {
            this.chatText = "";
            this.ttsText = "";
            this.emotion = null;
            this.motion = "none";
            return;
        }

        String parsedEmotion = null;
        String parsedMotion = "none";
        Matcher matcher = EMOTE_TAG_PATTERN.matcher(input);
        while (matcher.find()) {
            String payload = extractEmotePayload(matcher);
            if (payload == null || (parsedEmotion != null || !"none".equals(parsedMotion))) {
                continue;
            }
            String candidateEmotion = null;
            String candidateMotion = "none";
            for (String rawToken : EMOTE_TOKEN_SPLIT.split(payload)) {
                String token = normalizeEmoteToken(rawToken);
                if (token.isEmpty()) {
                    continue;
                }
                if (candidateEmotion == null && MaidEmoteHandler.isValidEmotion(token)) {
                    candidateEmotion = token;
                } else if ("none".equals(candidateMotion) && MaidEmoteHandler.isActionableMotion(token)) {
                    candidateMotion = token;
                }
            }
            if (MaidEmoteHandler.hasEmote(candidateEmotion, candidateMotion)) {
                parsedEmotion = candidateEmotion;
                parsedMotion = candidateMotion;
            }
        }
        this.emotion = parsedEmotion;
        this.motion = parsedMotion;

        String cleaned = EMOTE_TAG_PATTERN.matcher(input).replaceAll("");
        cleaned = STRAY_CLOSING_EMOTE_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = HORIZONTAL_SPACES.matcher(cleaned).replaceAll(" ");
        cleaned = TRAILING_LINE_SPACES.matcher(cleaned).replaceAll("$1");
        cleaned = LEADING_LINE_SPACES.matcher(cleaned).replaceAll("$1");

        // Split by the '---' separator if present, taking only the main chat content
        String[] split = cleaned.trim().split("---", 2);
        this.chatText = split[0].replaceAll("---", "").trim();

        // We restore the fallback here so the mod doesn't throw the "TTS is Empty" error.
        // Because toString() was modified to only return chatText, this duplicate
        // will NEVER be saved to NBT history or pollute future LLM prompts!
        this.ttsText = split.length > 1 ? split[1].replaceAll("---", "").trim() : this.chatText;

        if (StringUtils.isBlank(this.ttsText)) {
            this.ttsText = this.chatText;
        }
    }

    public ResponseChat(String chatText, String ttsText) {
        this.chatText = chatText != null ? chatText : "";
        this.ttsText = ttsText != null ? ttsText : "";
        this.emotion = null;
        this.motion = "none";
    }

    /**
     * Wraps raw LLM output without dialogue emote stripping, whitespace normalization, or {@code ---} splitting.
     */
    public static ResponseChat raw(@Nullable String content) {
        String safe = content != null ? content : "";
        return new ResponseChat(safe, safe);
    }

    public String getChatText() {
        return chatText;
    }

    public String getTtsText() {
        return ttsText;
    }

    @Nullable
    public String getEmotion() {
        return emotion;
    }

    public String getMotion() {
        return motion;
    }

    public boolean hasEmote() {
        return MaidEmoteHandler.hasEmote(this.emotion, this.motion);
    }

    @Nullable
    private static String extractEmotePayload(Matcher matcher) {
        for (int i = 1; i <= 4; i++) {
            String group = matcher.group(i);
            if (group != null) {
                return group;
            }
        }
        return null;
    }

    private static String normalizeEmoteToken(String rawToken) {
        String token = rawToken.trim().toLowerCase(Locale.ROOT);
        int eqIndex = token.indexOf('=');
        if (eqIndex >= 0) {
            token = token.substring(eqIndex + 1);
        }
        return token.replace("\"", "").replace("'", "").trim();
    }

    /**
     * Serializes this response for NBT chat history and subsequent LLM prompt injection.
     * Returning only chatText ensures that no TTS text or '---' dividers pollute future prompt contexts.
     */
    @Override
    public String toString() {
        return chatText;
    }
}