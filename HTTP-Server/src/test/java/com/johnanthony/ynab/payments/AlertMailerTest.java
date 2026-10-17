package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.payments.AlertMailer.AlertMailException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class AlertMailerTest {

	private static final String BASE_URL = "https://api.agentmail.to/v0";
	private static final String INBOX = "bot@example.com";

	private RestClient.Builder builder;
	private MockRestServiceServer server;

	@BeforeEach
	void setUp() {
		builder = RestClient.builder();
		server = MockRestServiceServer.bindTo(builder).build();
	}

	private AlertMailer mailer(String apiKey, String fromInbox, String to) {
		return new AlertMailer(builder, BASE_URL, apiKey, fromInbox, to);
	}

	@Test
	@DisplayName("send POSTs to, subject and text as JSON to the inbox's send endpoint with the bearer key")
	void sendsJsonWithBearerKey() {
		server.expect(requestTo(BASE_URL + "/inboxes/" + INBOX + "/messages/send"))
				.andExpect(method(HttpMethod.POST))
				.andExpect(header("Authorization", "Bearer key-1"))
				.andExpect(jsonPath("$.to").value("me@example.com"))
				.andExpect(jsonPath("$.subject").value("s"))
				.andExpect(jsonPath("$.text").value("t"))
				.andRespond(withSuccess("{\"message_id\":\"m1\"}", MediaType.APPLICATION_JSON));

		mailer("key-1", INBOX, "me@example.com").send("s", "t");
		server.verify();
	}

	@Test
	@DisplayName("a non-2xx response throws AlertMailException carrying the status")
	void non2xxThrowsWithStatus() {
		server.expect(requestTo(BASE_URL + "/inboxes/" + INBOX + "/messages/send"))
				.andRespond(withStatus(HttpStatus.UNAUTHORIZED)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"message\":\"invalid api key\"}"));

		assertThatThrownBy(() -> mailer("key-1", INBOX, "me@example.com").send("s", "t"))
				.isInstanceOf(AlertMailException.class)
				.hasMessageContaining("401");
		server.verify();
	}

	@Test
	@DisplayName("a %VAR% left by WinSW is a configuration problem that says to use Machine scope, and send refuses")
	void unexpandedPlaceholderIsAConfigurationProblem() {
		AlertMailer mailer = mailer("%AGENTMAIL_API_KEY%", INBOX, "me@example.com");

		assertThat(mailer.configurationProblems()).singleElement().asString().contains("Machine scope");
		assertThatThrownBy(() -> mailer.send("s", "t")).isInstanceOf(IllegalStateException.class);
		server.verify();
	}

	@Test
	@DisplayName("a blank recipient is a configuration problem naming the setting")
	void blankRecipientIsAConfigurationProblem() {
		AlertMailer mailer = mailer("key-1", INBOX, " ");

		assertThat(mailer.configurationProblems()).singleElement().asString().contains("ynab.card-payments.alert.to");
		assertThatThrownBy(() -> mailer.send("s", "t")).isInstanceOf(IllegalStateException.class);
		server.verify();
	}
}
