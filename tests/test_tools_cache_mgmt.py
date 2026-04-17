def test_refresh_budget_cache_returns_cleared_families(ctx, fake_client):
	"""refresh_budget_cache clears all cached data families for the configured default budget and returns the list of cleared families so the caller can confirm what was invalidated."""
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx)
	assert result["budget_id"] == "default-budget"
	assert result["cleared"] == ["accounts", "transactions"]  # per FakeClient impl
	assert "default-budget" in fake_client.cache_cleared


def test_refresh_budget_cache_missing_budget_returns_bad_input(ctx_no_default):
	"""Calling refresh_budget_cache when no budget_id is provided and no default is configured returns a BadInput error rather than crashing."""
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx_no_default)
	assert result["error"]["type"] == "BadInput"


def test_refresh_budget_cache_explicit_budget_id(ctx, fake_client):
	"""Passing an explicit budget_id overrides the default and clears cache for that specific budget, enabling targeted cache invalidation without touching other budgets."""
	from tools.cache_mgmt import refresh_budget_cache
	result = refresh_budget_cache(ctx, budget_id="other-budget")
	assert result["budget_id"] == "other-budget"
	assert "other-budget" in fake_client.cache_cleared
