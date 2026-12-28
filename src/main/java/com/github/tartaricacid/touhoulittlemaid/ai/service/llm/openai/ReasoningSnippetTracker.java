package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import org.apache.commons.lang3.StringUtils;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Buffers streamed reasoning deltas and produces short, readable rolling snippets
 * for the maid's waiting chat bubble without expanding the bubble.
 */
public class ReasoningSnippetTracker {
    public static final int MAX_SNIPPET_CHARS = 44;

    private static final int MAX_BUFFER_CHARS = 600;
    private static final int MIN_SENTENCE_BREAK_CHARS = 12;
    private static final Pattern MARKDOWN_PREFIX = Pattern.compile("^\\s*(?:#{1,6}\\s+|[-*+]\\s+)");
    private static final Pattern MARKDOWN_EMPHASIS = Pattern.compile("(\\*\\*|__|`)");
    private static final Pattern HORIZONTAL_SPACES = Pattern.compile("[ \\t\\f\\x0B]+");

    private final StringBuilder rawBuffer = new StringBuilder();
    private int cursor = 0;
    private boolean dirty = false;
    @Nullable
    private String lastEmitted;

    public synchronized void append(@Nullable String delta) {
        if (StringUtils.isEmpty(delta)) {
            return;
        }
        String normalizedNewlines = delta.replace("\r\n", "\n").replace('\r', '\n');
        this.rawBuffer.append(normalizedNewlines);
        if (this.rawBuffer.length() > MAX_BUFFER_CHARS) {
            int drop = this.rawBuffer.length() - MAX_BUFFER_CHARS;
            this.rawBuffer.delete(0, drop);
            this.cursor = Math.max(0, this.cursor - drop);
        }
        this.dirty = true;
    }

    @Nullable
    public synchronized String pollNextSnippet() {
        if (!this.dirty || this.cursor >= this.rawBuffer.length()) {
            return null;
        }
        this.dirty = false;

        String unread = this.rawBuffer.substring(this.cursor);
        List<Segment> segments = splitSegments(unread);

        Segment latestNonEmpty = null;
        for (Segment segment : segments) {
            if (!segment.cleaned.isEmpty()) {
                latestNonEmpty = segment;
            }
        }
        if (latestNonEmpty == null) {
            this.cursor = this.rawBuffer.length();
            return null;
        }

        // Advance cursor to the start of the latest non-empty segment so older finished
        // sentences are discarded and subsequent chunks continue sequentially from here.
        this.cursor += latestNonEmpty.rawStart;

        String candidate = fitWithinLimit(latestNonEmpty.cleaned);
        if (StringUtils.isBlank(candidate) || candidate.equals(this.lastEmitted)) {
            return null;
        }
        this.lastEmitted = candidate;
        return candidate;
    }

    private static List<Segment> splitSegments(String text) {
        List<Segment> segments = new ArrayList<>();
        int segStart = 0;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            boolean isBreak = false;
            int breakEnd = i + 1;

            if (c == '\n') {
                isBreak = true;
            } else if (c == '。' || c == '！' || c == '？') {
                isBreak = true;
            } else if ((c == '.' || c == '!' || c == '?') && i + 1 < len && Character.isWhitespace(text.charAt(i + 1))) {
                int segLen = i - segStart;
                boolean looksLikeListNumber = c == '.' && i > segStart && Character.isDigit(text.charAt(i - 1));
                if (segLen >= MIN_SENTENCE_BREAK_CHARS && !looksLikeListNumber) {
                    isBreak = true;
                    breakEnd = i + 2;
                }
            }

            if (isBreak) {
                String cleaned = cleanText(text.substring(segStart, i + 1));
                segments.add(new Segment(segStart, cleaned));
                segStart = breakEnd;
                i = breakEnd - 1;
            }
        }

        if (segStart < len) {
            String cleaned = cleanText(text.substring(segStart));
            segments.add(new Segment(segStart, cleaned));
        }
        return segments;
    }

    private static String cleanText(String raw) {
        String s = raw.replace('\n', ' ');
        s = MARKDOWN_EMPHASIS.matcher(s).replaceAll("");
        s = MARKDOWN_PREFIX.matcher(s).replaceFirst("");
        s = HORIZONTAL_SPACES.matcher(s).replaceAll(" ");
        return s.trim();
    }

    private static String fitWithinLimit(String text) {
        if (text.length() <= MAX_SNIPPET_CHARS) {
            return text;
        }
        int window = MAX_SNIPPET_CHARS - 1;
        int start = Math.max(0, text.length() - window);
        int spaceIdx = text.indexOf(' ', start);
        if (spaceIdx > start && spaceIdx < start + window / 2 && spaceIdx + 1 < text.length()) {
            start = spaceIdx + 1;
        }
        return "…" + text.substring(start).trim();
    }

    private record Segment(int rawStart, String cleaned) {
    }
}
