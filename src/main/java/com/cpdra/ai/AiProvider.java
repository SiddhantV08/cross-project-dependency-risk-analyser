package com.cpdra.ai;

import java.io.IOException;

/**
 * Where an explanation comes from (Strategy pattern): Claude, a free cloud model with the user's own free key
 * (Google Gemini or any OpenAI-compatible service), a local Ollama model, or the built-in, offline explainer.
 * {@link FindingExplainer} does the anonymising and caching once, for all of them.
 */
public interface AiProvider {

    /** Short name for the UI, e.g. "Google Gemini (gemini-flash-latest)". */
    String name();

    /** Where the text goes, for the consent dialog, e.g. "generativelanguage.googleapis.com"; null = stays on this computer. */
    String destination();

    /** Part of the cache key: answers from different models are cached separately. */
    String cacheId();

    /** Returns the answer text; throws IOException with a message meant for the user. */
    String complete(String system, String prompt) throws IOException;
}
