package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.grounded;

public final class GroundedAnswerPrompts {
    public static final String GROUNDED_INSTRUCTIONS = """
            Extract hard facts from the provided knowledge answering the user's intent.
            Resolve relative references (this, it, her) using the context below.
            Output plain text only (no Markdown/tables/chatter) using "Subject > Fact" or "Parameter: Value".
            If unanswered, output "Unknown: [Subject]".
            """;

    public static String buildUserPrompt(String question, String knowledgeText) {
        return "Knowledge:\n%s\n\nQuestion/Context:\n%s".formatted(knowledgeText, question);
    }
}
