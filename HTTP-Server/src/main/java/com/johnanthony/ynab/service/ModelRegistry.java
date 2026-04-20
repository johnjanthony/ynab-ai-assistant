package com.johnanthony.ynab.service;

import com.johnanthony.ynab.tools.BadInputException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Authoritative source for which Gemini models the chat endpoint is allowed
 * to use at runtime. The Chrome extension fetches the list via
 * {@code GET /api/models} to populate its model-selector dropdown; the
 * server validates incoming per-request {@code model} overrides against
 * the same list before handing the call to Spring AI.
 *
 * <p>Both the default and the allow-list are sourced from properties so a
 * new model can be enabled without a code change (edit
 * {@code application.properties}, rebuild + restart).
 *
 * <ul>
 *   <li>{@code spring.ai.google.genai.chat.options.model} — the server's
 *       default when the request carries no {@code model} field. Already
 *       read by Spring AI's Google GenAI auto-config; we read the same
 *       property here so the default visibly matches what Spring will
 *       actually use when no override is supplied.</li>
 *   <li>{@code ynab.allowed-models} — comma-separated allow-list of model
 *       ids. If the default isn't in the list, it's added
 *       automatically on startup so "use the default" remains callable.</li>
 * </ul>
 */
@Component
public class ModelRegistry {

	private final String defaultModel;
	private final List<String> allowedModels;
	private final Set<String> allowedSet;

	public ModelRegistry(
			@Value("${spring.ai.google.genai.chat.options.model:gemini-2.5-flash}") String defaultModel,
			@Value("${ynab.allowed-models:gemini-2.5-flash,gemini-2.5-pro,gemini-3.1-flash-lite-preview}") List<String> allowedModels) {
		this.defaultModel = defaultModel;
		// Ensure the default is always selectable even if the allow-list omits it.
		List<String> combined = new java.util.ArrayList<>(allowedModels);
		if (!combined.contains(defaultModel)) combined.add(0, defaultModel);
		this.allowedModels = List.copyOf(combined);
		this.allowedSet = Set.copyOf(combined);
	}

	public String defaultModel() {
		return defaultModel;
	}

	public List<String> allowedModels() {
		return allowedModels;
	}

	public boolean isAllowed(String model) {
		return model != null && allowedSet.contains(model);
	}

	/**
	 * Resolves an optional requested model to the exact model id to use on
	 * the call. Null / blank → default; matches allow-list → request value;
	 * otherwise → {@code BadInputException} with the allow-list as
	 * candidates so the LLM (or the extension, post-ProblemDetail) can
	 * self-correct.
	 */
	public String resolve(String requested) {
		if (requested == null || requested.isBlank()) return defaultModel;
		if (allowedSet.contains(requested)) return requested;
		throw new BadInputException(
				"Unknown model '" + requested + "'. Allowed: " + allowedModels,
				"model",
				allowedModels);
	}
}
