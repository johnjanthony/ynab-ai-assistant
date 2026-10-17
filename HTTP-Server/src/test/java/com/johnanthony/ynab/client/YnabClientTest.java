package com.johnanthony.ynab.client;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Budget;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import com.johnanthony.ynab.client.YnabModels.SaveScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.ScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class YnabClientTest {

	private static final String BASE_URL = "https://api.ynab.com/v1";
	private static final String TOKEN = "test-token";

	// Mirrors Spring Boot's auto-configured mapper, which disables FAIL_ON_UNKNOWN_PROPERTIES.
	// Without this the tests diverge from production: a naming mismatch would throw here
	// but silently yield null (then an empty list) in the running server.
	private final ObjectMapper objectMapper = new ObjectMapper()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	private MockRestServiceServer server;
	private YnabClient client;

	@BeforeEach
	void setUp() {
		initClient(300);
	}

	private void initClient(int ttlSeconds) {
		RestClient.Builder builder = RestClient.builder()
				.baseUrl(BASE_URL)
				.defaultHeader("Authorization", "Bearer " + TOKEN)
				.defaultHeader("Accept", "application/json");
		server = MockRestServiceServer.bindTo(builder).build();
		client = new YnabClient(builder.build(), objectMapper, ttlSeconds);
	}

	@Test
	@DisplayName("client attaches Bearer token header and uses canonical YNAB v1 base URL")
	void clientSetsAuthorizationHeader() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andExpect(method(HttpMethod.GET))
				.andExpect(header("Authorization", "Bearer " + TOKEN))
				.andRespond(withSuccess("{\"data\":{\"budgets\":[]}}", MediaType.APPLICATION_JSON));

		client.getBudgets();
		server.verify();
	}

	@Test
	@DisplayName("401 translates to InvalidTokenError with the API's detail in the message")
	void translates401ToInvalidToken() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.UNAUTHORIZED)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"id\":\"401\",\"name\":\"unauthorized\",\"detail\":\"bad token\"}}"));

		assertThatThrownBy(() -> client.getBudgets())
				.isInstanceOf(YnabError.InvalidTokenError.class)
				.hasMessageContaining("bad token");
		server.verify();
	}

	@Test
	@DisplayName("404 translates to NotFoundError so callers distinguish missing from auth/server errors")
	void translates404ToNotFound() {
		server.expect(requestTo(BASE_URL + "/budgets/missing-uuid"))
				.andRespond(withStatus(HttpStatus.NOT_FOUND)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"id\":\"404.2\",\"name\":\"resource_not_found\",\"detail\":\"no such budget\"}}"));

		assertThatThrownBy(() -> client.getBudget("missing-uuid"))
				.isInstanceOf(YnabError.NotFoundError.class);
		server.verify();
	}

	@Test
	@DisplayName("403 translates to UpstreamError — account restriction, not an auth token problem")
	void translates403ToUpstream() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.FORBIDDEN)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"id\":\"403.1\",\"name\":\"subscription_lapsed\",\"detail\":\"subscription inactive\"}}"));

		assertThatThrownBy(() -> client.getBudgets())
				.isInstanceOf(YnabError.UpstreamError.class);
		server.verify();
	}

	@Test
	@DisplayName("getBudgets unwraps the {data: {budgets: [...]}} envelope and returns the inner list")
	void getBudgetsReturnsDataList() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withSuccess("{\"data\":{\"budgets\":[{\"id\":\"b1\",\"name\":\"My Budget\"}]}}", MediaType.APPLICATION_JSON));

		List<Budget> budgets = client.getBudgets();
		assertThat(budgets).hasSize(1);
		assertThat(budgets.get(0).id()).isEqualTo("b1");
		assertThat(budgets.get(0).name()).isEqualTo("My Budget");
		server.verify();
	}

	@Test
	@DisplayName("getAccounts: second call within TTL is served from cache (no second HTTP call)")
	void getAccountsCachesWithinTtl() {
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts"))
				.andRespond(withSuccess("{\"data\":{\"accounts\":[{\"id\":\"a1\",\"name\":\"Checking\"}]}}", MediaType.APPLICATION_JSON));

		client.getAccounts("b1");
		client.getAccounts("b1");
		server.verify();
	}

	@Test
	@DisplayName("getAccounts: refetches after TTL expiry — stale data is not served past the TTL window")
	void getAccountsRefetchesAfterTtl() throws InterruptedException {
		initClient(1);
		String body = "{\"data\":{\"accounts\":[{\"id\":\"a1\",\"name\":\"Checking\"}]}}";
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

		client.getAccounts("b1");
		Thread.sleep(1100);
		client.getAccounts("b1");
		server.verify();
	}

	@Test
	@DisplayName("getTransactionsSince: cache keyed by since_date — different date ranges cached independently")
	void transactionsCacheKeyedBySinceDate() {
		String empty = "{\"data\":{\"transactions\":[]}}";
		server.expect(requestTo(startsWith(BASE_URL + "/budgets/b1/transactions")))
				.andExpect(queryParam("since_date", "2026-01-01"))
				.andRespond(withSuccess(empty, MediaType.APPLICATION_JSON));
		server.expect(requestTo(startsWith(BASE_URL + "/budgets/b1/transactions")))
				.andExpect(queryParam("since_date", "2025-01-01"))
				.andRespond(withSuccess(empty, MediaType.APPLICATION_JSON));

		client.getTransactionsSince("b1", "2026-01-01");
		client.getTransactionsSince("b1", "2026-01-01");
		client.getTransactionsSince("b1", "2025-01-01");
		server.verify();
	}

	@Test
	@DisplayName("getTransactionsSince: narrower window served by filtering the cached wider superset — no second HTTP call")
	void transactionsSupersetReuse() {
		String wideBody = "{\"data\":{\"transactions\":["
				+ "{\"id\":\"t1\",\"date\":\"2024-06-01\",\"amount\":-1000,\"deleted\":false},"
				+ "{\"id\":\"t2\",\"date\":\"2026-02-01\",\"amount\":-2000,\"deleted\":false}]}}";
		server.expect(requestTo(startsWith(BASE_URL + "/budgets/b1/transactions")))
				.andExpect(queryParam("since_date", "2024-01-01"))
				.andRespond(withSuccess(wideBody, MediaType.APPLICATION_JSON));

		client.getTransactionsSince("b1", "2024-01-01");
		List<Transaction> narrow = client.getTransactionsSince("b1", "2026-01-01");
		assertThat(narrow).hasSize(1);
		assertThat(narrow.get(0).id()).isEqualTo("t2");
		server.verify();
	}

	@Test
	@DisplayName("clearBudgetCache: removes cached entries; next call fetches fresh; returns cleared families")
	void clearBudgetCacheRemovesEntries() {
		String body = "{\"data\":{\"accounts\":[{\"id\":\"a1\",\"name\":\"Checking\"}]}}";
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

		client.getAccounts("b1");
		List<String> cleared = client.clearBudgetCache("b1");
		client.getAccounts("b1");

		assertThat(cleared).contains("accounts");
		server.verify();
	}

	@Test
	@DisplayName("404 on a budget endpoint invalidates that budget's cache — next call refetches")
	void notFoundInvalidatesCache() {
		String accountsBody = "{\"data\":{\"accounts\":[{\"id\":\"a1\",\"name\":\"Checking\"}]}}";
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(accountsBody, MediaType.APPLICATION_JSON));
		server.expect(requestTo(BASE_URL + "/budgets/b1"))
				.andRespond(withStatus(HttpStatus.NOT_FOUND)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"name\":\"not_found\",\"detail\":\"gone\"}}"));
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(accountsBody, MediaType.APPLICATION_JSON));

		client.getAccounts("b1");
		assertThatThrownBy(() -> client.getBudget("b1")).isInstanceOf(YnabError.NotFoundError.class);
		client.getAccounts("b1");
		server.verify();
	}

	@Test
	@DisplayName("superset reuse: narrow entry inherits wider's fetched_at — TTL bounds age at one window, not two")
	void supersetReuseInheritsWiderTimestamp() throws InterruptedException {
		initClient(1);
		String wideBody = "{\"data\":{\"transactions\":["
				+ "{\"id\":\"t-old\",\"date\":\"2024-06-01\",\"amount\":-1000,\"deleted\":false},"
				+ "{\"id\":\"t-new\",\"date\":\"2026-02-01\",\"amount\":-2000,\"deleted\":false}]}}";
		String refetchBody = "{\"data\":{\"transactions\":[{\"id\":\"t-refetched\",\"date\":\"2026-02-01\",\"amount\":-2000,\"deleted\":false}]}}";
		server.expect(requestTo(startsWith(BASE_URL + "/budgets/b1/transactions")))
				.andExpect(queryParam("since_date", "2024-01-01"))
				.andRespond(withSuccess(wideBody, MediaType.APPLICATION_JSON));
		server.expect(requestTo(startsWith(BASE_URL + "/budgets/b1/transactions")))
				.andExpect(queryParam("since_date", "2026-01-01"))
				.andRespond(withSuccess(refetchBody, MediaType.APPLICATION_JSON));

		client.getTransactionsSince("b1", "2024-01-01");
		Thread.sleep(500);
		client.getTransactionsSince("b1", "2026-01-01");
		Thread.sleep(600);
		List<Transaction> refetched = client.getTransactionsSince("b1", "2026-01-01");

		assertThat(refetched).hasSize(1);
		assertThat(refetched.get(0).id()).isEqualTo("t-refetched");
		server.verify();
	}

	@Test
	@DisplayName("404 is not retried — it is a deterministic client error, not a transient server fault")
	void noRetryOn404() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.NOT_FOUND)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"name\":\"not_found\"}}"));

		assertThatThrownBy(() -> client.getBudgets()).isInstanceOf(YnabError.NotFoundError.class);
		server.verify();
	}

	@Test
	@DisplayName("retries on 429 up to limit and returns the successful response when rate-limit lifts")
	void retriesOn429ThenSucceeds() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withSuccess("{\"data\":{\"budgets\":[{\"id\":\"b1\"}]}}", MediaType.APPLICATION_JSON));

		List<Budget> result = client.getBudgets();
		assertThat(result).hasSize(1);
		assertThat(result.get(0).id()).isEqualTo("b1");
		server.verify();
	}

	@Test
	@DisplayName("exhausted retries raise RateLimitError after exactly `retries` attempts — no infinite loop")
	void retriesExhaustedRaisesRateLimit() {
		for (int i = 0; i < 3; i++) {
			server.expect(requestTo(BASE_URL + "/budgets"))
					.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
		}

		assertThatThrownBy(() -> client.getBudgets()).isInstanceOf(YnabError.RateLimitError.class);
		server.verify();
	}

	@Test
	@DisplayName("persistent 5xx after retries wraps in UpstreamError — caller knows fault is upstream, not local")
	void translates500ToUpstream() {
		for (int i = 0; i < 3; i++) {
			server.expect(requestTo(BASE_URL + "/budgets"))
					.andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
							.header("Retry-After", "0")
							.contentType(MediaType.APPLICATION_JSON)
							.body("{\"error\":{\"name\":\"internal_server_error\"}}"));
		}

		assertThatThrownBy(() -> client.getBudgets()).isInstanceOf(YnabError.UpstreamError.class);
		server.verify();
	}

	@Test
	@DisplayName("Retry-After header is respected: client sleeps for exactly that many seconds, not its own backoff")
	void retriesRespectRetryAfterHeader() {
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "2"));
		server.expect(requestTo(BASE_URL + "/budgets"))
				.andRespond(withSuccess("{\"data\":{\"budgets\":[]}}", MediaType.APPLICATION_JSON));

		long start = System.nanoTime();
		client.getBudgets();
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

		assertThat(elapsedMs).as("Retry-After=2 must drive a ~2s wait, longer than default backoff (1.0-1.5s at attempt 0)").isGreaterThanOrEqualTo(1800L);
		server.verify();
	}

	@Test
	@DisplayName("getCategories maps the snake_case data.category_groups envelope key")
	void getCategoriesDeserializesEnvelope() {
		String json = """
				{"data":{"category_groups":[
				  {"id":"g1","name":"Estate","deleted":false,"hidden":false,
				   "categories":[
				     {"id":"c1","name":"Attorney fees","category_group_name":"Estate",
				      "deleted":false,"hidden":false,"budgeted":0,"activity":-1000,"balance":0}]}
				]}}""";
		server.expect(requestTo(BASE_URL + "/budgets/b1/categories"))
				.andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

		List<CategoryGroup> groups = client.getCategories("b1");

		assertThat(groups).as("data.category_groups must deserialize; an empty list here means the envelope record is missing @JsonNaming").hasSize(1);
		assertThat(groups.getFirst().name()).isEqualTo("Estate");
		assertThat(groups.getFirst().categories()).hasSize(1);
		assertThat(groups.getFirst().categories().getFirst().name()).isEqualTo("Attorney fees");
		server.verify();
	}

	@Test
	@DisplayName("getScheduledTransactions maps the snake_case data.scheduled_transactions envelope key")
	void getScheduledTransactionsDeserializesEnvelope() {
		String json = """
				{"data":{"scheduled_transactions":[
				  {"id":"s1","date_first":"2026-01-01","date_next":"2026-09-01","frequency":"monthly",
				   "amount":-150000,"memo":null,"account_id":"a1","account_name":"UMB Checking",
				   "payee_id":"p1","payee_name":"Mortgage Co","category_id":"c1","category_name":"Mortgage",
				   "transfer_account_id":null,"deleted":false,"subtransactions":[]}
				]}}""";
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions"))
				.andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

		List<ScheduledTransaction> scheduled = client.getScheduledTransactions("b1");

		assertThat(scheduled).as("data.scheduled_transactions must deserialize; an empty list here means the envelope record is missing @JsonNaming").hasSize(1);
		assertThat(scheduled.getFirst().dateNext()).isEqualTo("2026-09-01");
		assertThat(scheduled.getFirst().categoryName()).isEqualTo("Mortgage");
		server.verify();
	}

	@Test
	@DisplayName("Account maps note, transfer_payee_id and the direct-import flags")
	void accountDeserializesNoteTransferPayeeAndImportFlags() {
		String json = """
				{"data":{"accounts":[
				  {"id":"card-1","name":"Test Card","type":"creditCard","note":"statement: closes 22, due 16",
				   "transfer_payee_id":"payee-card","direct_import_linked":true,"direct_import_in_error":false}
				]}}""";
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts"))
				.andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

		Account account = client.getAccounts("b1").getFirst();

		assertThat(account.note()).isEqualTo("statement: closes 22, due 16");
		assertThat(account.transferPayeeId()).isEqualTo("payee-card");
		assertThat(account.directImportLinked()).isTrue();
		assertThat(account.directImportInError()).isFalse();
		server.verify();
	}

	private static SaveScheduledTransaction payment(long amount) {
		return new SaveScheduledTransaction("card-1", "2026-11-16", amount, "payee-chk", "auto: statement closed 2026-10-22 ($512.34)", "never");
	}

	@Test
	@DisplayName("createScheduledTransaction POSTs a snake_case body wrapped in scheduled_transaction, with no category")
	void createScheduledTransactionPostsSnakeCaseBody() {
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions"))
				.andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.scheduled_transaction.account_id").value("card-1"))
				.andExpect(jsonPath("$.scheduled_transaction.payee_id").value("payee-chk"))
				.andExpect(jsonPath("$.scheduled_transaction.amount").value(512340))
				.andExpect(jsonPath("$.scheduled_transaction.date").value("2026-11-16"))
				.andExpect(jsonPath("$.scheduled_transaction.frequency").value("never"))
				.andExpect(jsonPath("$.scheduled_transaction.memo").value("auto: statement closed 2026-10-22 ($512.34)"))
				.andExpect(jsonPath("$.scheduled_transaction.category_id").doesNotExist())
				.andRespond(withStatus(HttpStatus.CREATED)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"data\":{\"scheduled_transaction\":{\"id\":\"st-1\",\"amount\":512340}}}"));

		ScheduledTransaction created = client.createScheduledTransaction("b1", payment(512_340));

		assertThat(created.id()).isEqualTo("st-1");
		server.verify();
	}

	@Test
	@DisplayName("updateScheduledTransaction PUTs to the entry's own ID and returns the parsed record")
	void updateScheduledTransactionPutsToItsId() {
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions/st-1"))
				.andExpect(method(HttpMethod.PUT))
				.andExpect(jsonPath("$.scheduled_transaction.amount").value(480000))
				.andRespond(withSuccess("{\"data\":{\"scheduled_transaction\":{\"id\":\"st-1\",\"amount\":480000}}}", MediaType.APPLICATION_JSON));

		ScheduledTransaction updated = client.updateScheduledTransaction("b1", "st-1", payment(480_000));

		assertThat(updated.id()).isEqualTo("st-1");
		assertThat(updated.amount()).isEqualTo(480_000L);
		server.verify();
	}

	@Test
	@DisplayName("deleteScheduledTransaction sends DELETE to the entry's own ID")
	void deleteScheduledTransactionSendsDelete() {
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions/st-1"))
				.andExpect(method(HttpMethod.DELETE))
				.andRespond(withSuccess("{\"data\":{\"scheduled_transaction\":{\"id\":\"st-1\",\"deleted\":true}}}", MediaType.APPLICATION_JSON));

		client.deleteScheduledTransaction("b1", "st-1");
		server.verify();
	}

	@Test
	@DisplayName("a write is never retried on 5xx — a retried create could record a payment twice")
	void createScheduledTransactionIsNotRetriedOn5xx() {
		server.expect(once(), requestTo(BASE_URL + "/budgets/b1/scheduled_transactions"))
				.andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "0"));

		assertThatThrownBy(() -> client.createScheduledTransaction("b1", payment(512_340)))
				.isInstanceOf(YnabError.UpstreamError.class);
		server.verify();
	}

	@Test
	@DisplayName("a rejected write carries YNAB's error detail in the message")
	void writeFailureCarriesYnabDetail() {
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions"))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST)
						.contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"id\":\"400\",\"name\":\"bad_request\",\"detail\":\"date must be in the future\"}}"));

		assertThatThrownBy(() -> client.createScheduledTransaction("b1", payment(512_340)))
				.isInstanceOf(YnabError.class)
				.hasMessageContaining("date must be in the future");
		server.verify();
	}

	@Test
	@DisplayName("a write invalidates the budget's cache so the next read sees the new entry")
	void writeInvalidatesBudgetCache() {
		String accounts = "{\"data\":{\"accounts\":[{\"id\":\"a1\",\"name\":\"Checking\"}]}}";
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(accounts, MediaType.APPLICATION_JSON));
		server.expect(requestTo(BASE_URL + "/budgets/b1/scheduled_transactions"))
				.andRespond(withSuccess("{\"data\":{\"scheduled_transaction\":{\"id\":\"st-1\"}}}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(BASE_URL + "/budgets/b1/accounts")).andRespond(withSuccess(accounts, MediaType.APPLICATION_JSON));

		client.getAccounts("b1");
		client.createScheduledTransaction("b1", payment(512_340));
		client.getAccounts("b1");
		server.verify();
	}
}
