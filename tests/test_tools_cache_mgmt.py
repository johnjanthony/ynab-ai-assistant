def test_refresh_budget_cache_returns_cleared_families(ctx, fake_client):
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx)
	assert result["budget_id"] == "default-budget"
	assert result["cleared"] == ["accounts", "transactions"]  # per FakeClient impl
	assert "default-budget" in fake_client.cache_cleared


def test_refresh_budget_cache_missing_budget_returns_bad_input(ctx_no_default):
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx_no_default)
	assert result["error"]["type"] == "BadInput"


def test_refresh_budget_cache_explicit_budget_id(ctx, fake_client):
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx, budget_id="other-budget")
	assert result["budget_id"] == "other-budget"
	assert "other-budget" in fake_client.cache_cleared
