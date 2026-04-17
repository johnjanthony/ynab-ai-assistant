package com.johnanthony.ynab.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
@SuppressWarnings("unchecked")
public class YnabClient {

    private final RestClient restClient;
    private final int retries = 3;
    private final long cacheTtlNanos;

    private record CacheEntry(Object payload, long fetchedAtNanos) {}
    private final ConcurrentHashMap<List<String>, CacheEntry> cache = new ConcurrentHashMap<>();

    private static final Set<Integer> RETRYABLE_STATUSES = Set.of(429, 500, 502, 503, 504);

    public YnabClient(RestClient ynabRestClient,
                      @Value("${ynab.cache-ttl-seconds:300}") int cacheTtlSeconds) {
        this.restClient = ynabRestClient;
        this.cacheTtlNanos = cacheTtlSeconds * 1_000_000_000L;
    }

    private String ynabDetail(Map<String, Object> body) {
        if (body != null && body.get("error") instanceof Map<?, ?> err) {
            Object detail = err.get("detail");
            if (detail != null) return detail.toString();
            Object name = err.get("name");
            if (name != null) return name.toString();
        }
        return "";
    }

    private String familyOf(String keyPrefix) {
        return switch (keyPrefix) {
            case "accounts", "categories", "scheduled_transactions", "transactions", 
                 "account_transactions", "category_transactions" -> keyPrefix.endsWith("transactions") ? "transactions" : keyPrefix;
            default -> keyPrefix;
        };
    }

    private ResponseEntity<Map<String, Object>> requestWithRetry(String path, MultiValueMap<String, String> params) {
        ResponseEntity<Map<String, Object>> lastResponse = null;

        for (int attempt = 0; attempt < retries; attempt++) {
            try {
                var uriSpec = restClient.get().uri(uriBuilder -> uriBuilder.path(path).queryParams(params).build());
                lastResponse = uriSpec.retrieve()
                        .onStatus(status -> true, (req, res) -> {}) // Catch all statuses without throwing
                        .toEntity(new ParameterizedTypeReference<Map<String, Object>>() {});
                
                int status = lastResponse.getStatusCode().value();
                if (!RETRYABLE_STATUSES.contains(status)) {
                    return lastResponse;
                }
                if (attempt == retries - 1) {
                    return lastResponse;
                }

                String retryAfter = lastResponse.getHeaders().getFirst("Retry-After");
                double delaySec;
                if (retryAfter != null) {
                    try {
                        delaySec = Double.parseDouble(retryAfter);
                    } catch (NumberFormatException e) {
                        delaySec = Math.pow(2, attempt);
                    }
                } else {
                    delaySec = Math.pow(2, attempt) + Math.random() * 0.5;
                }
                Thread.sleep((long) (delaySec * 1000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new YnabError.UpstreamError("Interrupted during retry backoff", e);
            } catch (Exception e) {
                throw new YnabError.UpstreamError("Network error calling " + path + ": " + e.getMessage(), e);
            }
        }
        return lastResponse;
    }

    private Map<String, Object> get(String path, MultiValueMap<String, String> params) {
        if (params == null) {
            params = new LinkedMultiValueMap<>();
        }
        ResponseEntity<Map<String, Object>> response = requestWithRetry(path, params);
        if (response == null) {
            throw new YnabError.UpstreamError("Failed to get response from " + path);
        }

        int status = response.getStatusCode().value();
        Map<String, Object> body = response.getBody();
        if (body == null) body = Collections.emptyMap();

        if (status == 401) throw new YnabError.InvalidTokenError("YNAB rejected the token: " + ynabDetail(body));
        if (status == 404) throw new YnabError.NotFoundError("YNAB resource not found at " + path + ": " + ynabDetail(body));
        if (status == 429) throw new YnabError.RateLimitError("Rate limited by YNAB on " + path);
        if (status == 403 || (status >= 500 && status < 600)) throw new YnabError.UpstreamError("YNAB returned " + status + " on " + path + ": " + ynabDetail(body));
        if (status < 200 || status >= 300) throw new YnabError.UpstreamError("Unexpected " + status + " on " + path);

        Object data = body.get("data");
        if (!(data instanceof Map)) {
            throw new YnabError.UpstreamError("Unexpected response shape from " + path + ": missing 'data' object");
        }
        return (Map<String, Object>) data;
    }

    // --- cache plumbing ---

    private Object cacheGet(List<String> key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) return null;
        if (System.nanoTime() - entry.fetchedAtNanos() >= cacheTtlNanos) {
            cache.remove(key);
            return null;
        }
        return entry.payload();
    }

    private void cachePut(List<String> key, Object payload) {
        cache.put(key, new CacheEntry(payload, System.nanoTime()));
    }

    private void cachePutAt(List<String> key, Object payload, long fetchedAtNanos) {
        cache.put(key, new CacheEntry(payload, fetchedAtNanos));
    }

    private List<String> invalidateBudget(String budgetId) {
        Set<String> cleared = new HashSet<>();
        for (List<String> key : cache.keySet()) {
            if (key.size() >= 2 && budgetId.equals(key.get(1))) {
                cleared.add(familyOf(key.get(0)));
                cache.remove(key);
            }
        }
        return cleared.stream().sorted().collect(Collectors.toList());
    }

    public List<String> clearBudgetCache(String budgetId) {
        return invalidateBudget(budgetId);
    }

    // --- endpoint wrappers ---

    public List<Map<String, Object>> getBudgets() {
        Map<String, Object> data = get("/budgets", null);
        return (List<Map<String, Object>>) data.getOrDefault("budgets", Collections.emptyList());
    }

    public Map<String, Object> getBudget(String budgetId) {
        try {
            Map<String, Object> data = get("/budgets/" + budgetId, null);
            return (Map<String, Object>) data.getOrDefault("budget", Collections.emptyMap());
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getAccounts(String budgetId) {
        List<String> key = List.of("accounts", budgetId);
        Object cached = cacheGet(key);
        if (cached != null) return (List<Map<String, Object>>) cached;

        try {
            Map<String, Object> data = get("/budgets/" + budgetId + "/accounts", null);
            List<Map<String, Object>> accounts = (List<Map<String, Object>>) data.getOrDefault("accounts", Collections.emptyList());
            cachePut(key, accounts);
            return accounts;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getCategories(String budgetId) {
        List<String> key = List.of("categories", budgetId);
        Object cached = cacheGet(key);
        if (cached != null) return (List<Map<String, Object>>) cached;

        try {
            Map<String, Object> data = get("/budgets/" + budgetId + "/categories", null);
            List<Map<String, Object>> groups = (List<Map<String, Object>>) data.getOrDefault("category_groups", Collections.emptyList());
            cachePut(key, groups);
            return groups;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getScheduledTransactions(String budgetId) {
        List<String> key = List.of("scheduled_transactions", budgetId);
        Object cached = cacheGet(key);
        if (cached != null) return (List<Map<String, Object>>) cached;

        try {
            Map<String, Object> data = get("/budgets/" + budgetId + "/scheduled_transactions", null);
            List<Map<String, Object>> txns = (List<Map<String, Object>>) data.getOrDefault("scheduled_transactions", Collections.emptyList());
            cachePut(key, txns);
            return txns;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getTransactionsSince(String budgetId, String sinceDate) {
        List<String> exactKey = List.of("transactions", budgetId, sinceDate);
        Object cached = cacheGet(exactKey);
        if (cached != null) return (List<Map<String, Object>>) cached;

        for (Map.Entry<List<String>, CacheEntry> e : cache.entrySet()) {
            List<String> k = e.getKey();
            if (k.size() == 3 && "transactions".equals(k.get(0)) && budgetId.equals(k.get(1)) && k.get(2).compareTo(sinceDate) <= 0) {
                CacheEntry entry = e.getValue();
                if (System.nanoTime() - entry.fetchedAtNanos() >= cacheTtlNanos) continue;
                
                List<Map<String, Object>> wider = (List<Map<String, Object>>) entry.payload();
                List<Map<String, Object>> filtered = wider.stream()
                        .filter(t -> {
                            String date = (String) t.getOrDefault("date", "");
                            return date.compareTo(sinceDate) >= 0;
                        })
                        .collect(Collectors.toList());
                cachePutAt(exactKey, filtered, entry.fetchedAtNanos());
                return filtered;
            }
        }

        try {
            MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
            params.add("since_date", sinceDate);
            Map<String, Object> data = get("/budgets/" + budgetId + "/transactions", params);
            List<Map<String, Object>> txns = (List<Map<String, Object>>) data.getOrDefault("transactions", Collections.emptyList());
            cachePut(exactKey, txns);
            return txns;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getAccountTransactions(String budgetId, String accountId, String sinceDate) {
        List<String> key = List.of("account_transactions", budgetId, accountId, sinceDate);
        Object cached = cacheGet(key);
        if (cached != null) return (List<Map<String, Object>>) cached;

        try {
            MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
            params.add("since_date", sinceDate);
            Map<String, Object> data = get("/budgets/" + budgetId + "/accounts/" + accountId + "/transactions", params);
            List<Map<String, Object>> txns = (List<Map<String, Object>>) data.getOrDefault("transactions", Collections.emptyList());
            cachePut(key, txns);
            return txns;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public List<Map<String, Object>> getCategoryTransactions(String budgetId, String categoryId, String sinceDate) {
        List<String> key = List.of("category_transactions", budgetId, categoryId, sinceDate);
        Object cached = cacheGet(key);
        if (cached != null) return (List<Map<String, Object>>) cached;

        try {
            MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
            params.add("since_date", sinceDate);
            Map<String, Object> data = get("/budgets/" + budgetId + "/categories/" + categoryId + "/transactions", params);
            List<Map<String, Object>> txns = (List<Map<String, Object>>) data.getOrDefault("transactions", Collections.emptyList());
            cachePut(key, txns);
            return txns;
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }

    public Map<String, Object> getMonth(String budgetId, String month) {
        try {
            Map<String, Object> data = get("/budgets/" + budgetId + "/months/" + month, null);
            return (Map<String, Object>) data.getOrDefault("month", Collections.emptyMap());
        } catch (YnabError e) {
            invalidateBudget(budgetId);
            throw e;
        }
    }
}
