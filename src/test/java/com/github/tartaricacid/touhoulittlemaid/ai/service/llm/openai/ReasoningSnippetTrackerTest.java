package com.github.tartaricacid.touhoulittlemaid.ai.service.llm.openai;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ReasoningSnippetTrackerTest {
    @Test
    public void buildsSlowTrickleAndRollsSequentiallyOnNewSentence() {
        ReasoningSnippetTracker tracker = new ReasoningSnippetTracker();

        tracker.append("**Checking** ");
        assertEquals("Checking", tracker.pollNextSnippet());

        // No new deltas -> returns null
        assertNull(tracker.pollNextSnippet());

        tracker.append("the nearby chest");
        assertEquals("Checking the nearby chest", tracker.pollNextSnippet());

        // Duplicate identical cleaned output -> suppressed
        tracker.append("   ");
        assertNull(tracker.pollNextSnippet());

        // New sentence after break advances sequentially
        tracker.append(".\nNow craft iron");
        String next = tracker.pollNextSnippet();
        assertEquals("Now craft iron", next);
    }

    @Test
    public void clampsLongBurstsWithinMaxCharsAtWordBoundary() {
        ReasoningSnippetTracker tracker = new ReasoningSnippetTracker();

        tracker.append("First I should inspect the surrounding area very carefully before taking any action on the player request");
        String snippet = tracker.pollNextSnippet();

        assertNotNull(snippet);
        assertTrue(snippet.length() <= ReasoningSnippetTracker.MAX_SNIPPET_CHARS);
        assertTrue(snippet.startsWith("…"));
        assertFalse(snippet.endsWith(" "));
        assertTrue(snippet.contains("player request"));
    }

    @Test
    public void stripsMarkdownAndCollapsesWhitespace() {
        ReasoningSnippetTracker tracker = new ReasoningSnippetTracker();

        tracker.append("###  - `analyze_world`   status");
        String snippet = tracker.pollNextSnippet();

        assertEquals("- analyze_world status", snippet);
    }
}
