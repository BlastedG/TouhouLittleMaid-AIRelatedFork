package com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.grounded;

public final class WebSearchPrompts {
    public static final String WEB_SEARCH_INSTRUCTIONS = """
            Search the web for the query and extract verified facts (dates, names, numbers) matching the context.
            Resolve relative references (this, it, her) from the context below.
            Output plain text only (no Markdown/code fences/chatter/roleplay) using "Subject > Fact" or "Parameter: Value".
            If nothing reliable is found, output "Unknown: [Query]".
            """;

    private WebSearchPrompts() {
    }

    public static String buildUserPrompt(String query, String questionContext) {
        return "Query:\n%s\n\nQuestion/Context:\n%s".formatted(query, questionContext);
    }
}

