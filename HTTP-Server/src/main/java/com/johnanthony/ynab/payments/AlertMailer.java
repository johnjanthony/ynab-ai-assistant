package com.johnanthony.ynab.payments;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Emails the card payment scheduler's problems through AgentMail's REST API. The inbox address goes
 * into the path as-is, as the working Python sender in John's mail-tool does.
 */
@Component
@Profile("http")
@ConditionalOnProperty(name = "ynab.card-payments.enabled", havingValue = "true")
public class AlertMailer {

	/** The email was not sent. */
	public static class AlertMailException extends RuntimeException {
		public AlertMailException(String message) {
			super(message);
		}

		public AlertMailException(String message, Throwable cause) {
			super(message, cause);
		}
	}

	private final RestClient restClient;
	private final String apiKey;
	private final String fromInbox;
	private final String to;

	public AlertMailer(RestClient.Builder builder,
	                   @Value("${ynab.card-payments.alert.base-url:https://api.agentmail.to/v0}") String baseUrl,
	                   @Value("${ynab.card-payments.alert.api-key:}") String apiKey,
	                   @Value("${ynab.card-payments.alert.from-inbox:}") String fromInbox,
	                   @Value("${ynab.card-payments.alert.to:}") String to) {
		this.restClient = builder.baseUrl(baseUrl).build();
		this.apiKey = apiKey;
		this.fromInbox = fromInbox;
		this.to = to;
	}

	/** Why an email cannot be sent with the current settings; empty when it can. */
	public List<String> configurationProblems() {
		return Stream.of(
						EnvValues.problem("ynab.card-payments.alert.api-key", apiKey),
						EnvValues.problem("ynab.card-payments.alert.from-inbox", fromInbox),
						EnvValues.problem("ynab.card-payments.alert.to", to))
				.flatMap(Optional::stream)
				.toList();
	}

	public void send(String subject, String text) {
		List<String> problems = configurationProblems();
		if (!problems.isEmpty()) throw new IllegalStateException("Alert email is not configured: " + String.join("; ", problems));

		String path = "/inboxes/" + fromInbox.trim() + "/messages/send";
		ResponseEntity<String> response;
		try {
			response = restClient.post()
					.uri(path)
					.header("Authorization", "Bearer " + apiKey.trim())
					.header("User-Agent", "ynab-ai-server (card payment alerts)")
					.contentType(MediaType.APPLICATION_JSON)
					.body(Map.of("to", to.trim(), "subject", subject, "text", text))
					.retrieve()
					.onStatus(status -> true, (req, res) -> {})
					.toEntity(String.class);
		} catch (RestClientException e) {
			throw new AlertMailException("POST " + path + " failed: " + e.getMessage(), e);
		}

		int status = response.getStatusCode().value();
		if (status < 200 || status >= 300) {
			String body = response.getBody() != null ? response.getBody() : "";
			throw new AlertMailException("POST " + path + " -> HTTP " + status + ": " + body.substring(0, Math.min(300, body.length())));
		}
	}
}
