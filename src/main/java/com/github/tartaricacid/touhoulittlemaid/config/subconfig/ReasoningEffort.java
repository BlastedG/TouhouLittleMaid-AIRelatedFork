package com.github.tartaricacid.touhoulittlemaid.config.subconfig;

/**
 * Reasoning effort as it travels on the wire.
 * The string is what the API actually receives; keep it in sync with OpenRouter's
 * unified reasoning parameter for the provider you are pinned to.
 */
public enum ReasoningEffort {
    /** Send no reasoning field at all — the pre-patch behaviour, for models that choke on it. */
    OMIT(null),
    NONE("none"),
    MINIMAL("minimal"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max");

    private final String wire;

    ReasoningEffort(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }
}