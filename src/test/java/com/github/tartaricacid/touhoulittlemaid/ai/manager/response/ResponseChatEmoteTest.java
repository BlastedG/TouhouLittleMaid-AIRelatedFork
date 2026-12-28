package com.github.tartaricacid.touhoulittlemaid.ai.manager.response;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ResponseChatEmoteTest {
    @Test
    public void parsesSquareBracketEmoteFormats() {
        ResponseChat emotionOnly = new ResponseChat("Hello there! [emote:happy]");
        assertTrue(emotionOnly.hasEmote());
        assertEquals("happy", emotionOnly.getEmotion());
        assertEquals("none", emotionOnly.getMotion());
        assertEquals("Hello there!", emotionOnly.getChatText());

        ResponseChat emotionAndMotion = new ResponseChat("Welcome back! [emote:happy,wave]");
        assertTrue(emotionAndMotion.hasEmote());
        assertEquals("happy", emotionAndMotion.getEmotion());
        assertEquals("wave", emotionAndMotion.getMotion());
        assertEquals("Welcome back!", emotionAndMotion.getChatText());

        ResponseChat spacedMotion = new ResponseChat("Right away. [emote: look ]");
        assertTrue(spacedMotion.hasEmote());
        assertNull(spacedMotion.getEmotion());
        assertEquals("look", spacedMotion.getMotion());
        assertEquals("Right away.", spacedMotion.getChatText());

        ResponseChat waveOnly = new ResponseChat("See you! [emote:wave]");
        assertTrue(waveOnly.hasEmote());
        assertNull(waveOnly.getEmotion());
        assertEquals("wave", waveOnly.getMotion());
        assertEquals("See you!", waveOnly.getChatText());

        ResponseChat noneAndHop = new ResponseChat("Whoa! [emote:none,hop]");
        assertTrue(noneAndHop.hasEmote());
        assertNull(noneAndHop.getEmotion());
        assertEquals("hop", noneAndHop.getMotion());
        assertEquals("Whoa!", noneAndHop.getChatText());

        ResponseChat reversedOrder = new ResponseChat("Yay! [emote:wave,happy]");
        assertTrue(reversedOrder.hasEmote());
        assertEquals("happy", reversedOrder.getEmotion());
        assertEquals("wave", reversedOrder.getMotion());
        assertEquals("Yay!", reversedOrder.getChatText());

        ResponseChat emotionAndNone = new ResponseChat("Glad to help. [emote:happy,none]");
        assertTrue(emotionAndNone.hasEmote());
        assertEquals("happy", emotionAndNone.getEmotion());
        assertEquals("none", emotionAndNone.getMotion());
        assertEquals("Glad to help.", emotionAndNone.getChatText());

        ResponseChat noneOnly = new ResponseChat("Understood. [emote:none]");
        assertFalse(noneOnly.hasEmote());
        assertNull(noneOnly.getEmotion());
        assertEquals("none", noneOnly.getMotion());
        assertEquals("Understood.", noneOnly.getChatText());
    }

    @Test
    public void parsesLegacyAngleBracketFormats() {
        ResponseChat cheerful = new ResponseChat("Good morning! <emote:cheerful>");
        assertTrue(cheerful.hasEmote());
        assertEquals("cheerful", cheerful.getEmotion());
        assertEquals("none", cheerful.getMotion());
        assertEquals("Good morning!", cheerful.getChatText());

        ResponseChat loveHop = new ResponseChat("Thank you! <emote:love,hop>");
        assertTrue(loveHop.hasEmote());
        assertEquals("love", loveHop.getEmotion());
        assertEquals("hop", loveHop.getMotion());
        assertEquals("Thank you!", loveHop.getChatText());

        ResponseChat lookOnly = new ResponseChat("Over here. <emote:look>");
        assertTrue(lookOnly.hasEmote());
        assertNull(lookOnly.getEmotion());
        assertEquals("look", lookOnly.getMotion());
        assertEquals("Over here.", lookOnly.getChatText());

        ResponseChat selfClosing = new ResponseChat("Nice! <emote:happy/>");
        assertTrue(selfClosing.hasEmote());
        assertEquals("happy", selfClosing.getEmotion());
        assertEquals("none", selfClosing.getMotion());
        assertEquals("Nice!", selfClosing.getChatText());

        ResponseChat xmlAttrs = new ResponseChat("Hmph! <emote emotion=\"angry\" motion=\"look\"/>");
        assertTrue(xmlAttrs.hasEmote());
        assertEquals("angry", xmlAttrs.getEmotion());
        assertEquals("look", xmlAttrs.getMotion());
        assertEquals("Hmph!", xmlAttrs.getChatText());
    }

    @Test
    public void parsesAndStripsMalformedClosingTagFormats() {
        ResponseChat brokenXmlLook = new ResponseChat("Right away! <emote:look</emote>");
        assertTrue(brokenXmlLook.hasEmote());
        assertNull(brokenXmlLook.getEmotion());
        assertEquals("look", brokenXmlLook.getMotion());
        assertEquals("Right away!", brokenXmlLook.getChatText());
        assertEquals("Right away!", brokenXmlLook.getTtsText());
        assertEquals("Right away!", brokenXmlLook.toString());

        ResponseChat wrappedXml = new ResponseChat("Hello! <emote:happy,wave></emote>");
        assertTrue(wrappedXml.hasEmote());
        assertEquals("happy", wrappedXml.getEmotion());
        assertEquals("wave", wrappedXml.getMotion());
        assertEquals("Hello!", wrappedXml.getChatText());
        assertEquals("Hello!", wrappedXml.getTtsText());
        assertEquals("Hello!", wrappedXml.toString());

        ResponseChat bodyXml = new ResponseChat("Whoa! <emote>amazed,hop</emote>");
        assertTrue(bodyXml.hasEmote());
        assertEquals("amazed", bodyXml.getEmotion());
        assertEquals("hop", bodyXml.getMotion());
        assertEquals("Whoa!", bodyXml.getChatText());
        assertEquals("Whoa!", bodyXml.getTtsText());
        assertEquals("Whoa!", bodyXml.toString());

        ResponseChat wrappedBracket = new ResponseChat("Oh well. [emote:sigh][/emote]");
        assertTrue(wrappedBracket.hasEmote());
        assertEquals("sigh", wrappedBracket.getEmotion());
        assertEquals("none", wrappedBracket.getMotion());
        assertEquals("Oh well.", wrappedBracket.getChatText());
        assertEquals("Oh well.", wrappedBracket.getTtsText());
        assertEquals("Oh well.", wrappedBracket.toString());

        ResponseChat brokenBracketLook = new ResponseChat("Look over there. [emote:look[/emote]");
        assertTrue(brokenBracketLook.hasEmote());
        assertNull(brokenBracketLook.getEmotion());
        assertEquals("look", brokenBracketLook.getMotion());
        assertEquals("Look over there.", brokenBracketLook.getChatText());
        assertEquals("Look over there.", brokenBracketLook.getTtsText());
        assertEquals("Look over there.", brokenBracketLook.toString());

        ResponseChat bodyBracket = new ResponseChat("I appreciate it! [emote]love[/emote]");
        assertTrue(bodyBracket.hasEmote());
        assertEquals("love", bodyBracket.getEmotion());
        assertEquals("none", bodyBracket.getMotion());
        assertEquals("I appreciate it!", bodyBracket.getChatText());
        assertEquals("I appreciate it!", bodyBracket.getTtsText());
        assertEquals("I appreciate it!", bodyBracket.toString());

        ResponseChat strayClosing = new ResponseChat("All done.</emote> Let's go.[/emote]");
        assertFalse(strayClosing.hasEmote());
        assertEquals("All done. Let's go.", strayClosing.getChatText());
        assertEquals("All done. Let's go.", strayClosing.getTtsText());
        assertEquals("All done. Let's go.", strayClosing.toString());
    }

    @Test
    public void stripsTagsFromBothPartsOfTwoPartResponses() {
        ResponseChat response = new ResponseChat("*smiles* Good morning! [emote:happy,wave]\n---\nGood morning! [emote:happy,wave]");
        assertTrue(response.hasEmote());
        assertEquals("happy", response.getEmotion());
        assertEquals("wave", response.getMotion());
        assertEquals("*smiles* Good morning!", response.getChatText());
        assertEquals("Good morning!", response.getTtsText());
        assertEquals("*smiles* Good morning!", response.toString());
    }

    @Test
    public void handlesMultipleTagsWithFirstValidWinning() {
        ResponseChat twoValid = new ResponseChat("First [emote:happy] then [emote:angry,hop]");
        assertTrue(twoValid.hasEmote());
        assertEquals("happy", twoValid.getEmotion());
        assertEquals("none", twoValid.getMotion());
        assertEquals("First then", twoValid.getChatText());

        ResponseChat invalidThenValid = new ResponseChat("First [emote:bogus] then [emote:look]");
        assertTrue(invalidThenValid.hasEmote());
        assertNull(invalidThenValid.getEmotion());
        assertEquals("look", invalidThenValid.getMotion());
        assertEquals("First then", invalidThenValid.getChatText());
    }

    @Test
    public void preservesNonEmoteBracketsAndAngleBrackets() {
        String raw = "*smiles* [really] a < b > c <emotes>";
        ResponseChat response = new ResponseChat(raw);
        assertFalse(response.hasEmote());
        assertNull(response.getEmotion());
        assertEquals("none", response.getMotion());
        assertEquals(raw, response.getChatText());
        assertEquals(raw, response.getTtsText());
    }

    @Test
    public void handlerHelpersValidateActionableMotionsAndHasEmote() {
        assertFalse(MaidEmoteHandler.isActionableMotion(null));
        assertFalse(MaidEmoteHandler.isActionableMotion("none"));
        assertFalse(MaidEmoteHandler.isActionableMotion("invalid"));
        assertTrue(MaidEmoteHandler.isActionableMotion("look"));
        assertTrue(MaidEmoteHandler.isActionableMotion(" WAVE "));
        assertTrue(MaidEmoteHandler.isActionableMotion("hop"));

        assertFalse(MaidEmoteHandler.hasEmote(null, null));
        assertFalse(MaidEmoteHandler.hasEmote(null, "none"));
        assertFalse(MaidEmoteHandler.hasEmote("bogus", "none"));
        assertTrue(MaidEmoteHandler.hasEmote("happy", "none"));
        assertTrue(MaidEmoteHandler.hasEmote(null, "look"));
        assertTrue(MaidEmoteHandler.hasEmote("sigh", "wave"));
    }
}
