import os

import pytest

from config import Config, MissingTokenError, resolve_budget_id


@pytest.fixture
def clean_env(monkeypatch):
    """Strip all YNAB_* env vars so each test starts from a clean slate."""
    for key in list(os.environ):
        if key.startswith("YNAB_"):
            monkeypatch.delenv(key, raising=False)


def test_config_requires_token(clean_env):
    """Config.from_env() must raise MissingTokenError when YNAB_PERSONAL_TOKEN is absent — the server cannot function without an API token."""
    with pytest.raises(MissingTokenError):
        Config.from_env()


def test_config_reads_token(clean_env, monkeypatch):
    """With only the mandatory token set, Config defaults apply: no default budget, 30s timeout, 300s TTL, and stdio transport."""
    monkeypatch.setenv("YNAB_PERSONAL_TOKEN", "secret-pat")
    cfg = Config.from_env()
    assert cfg.token == "secret-pat"
    assert cfg.default_budget_id is None
    assert cfg.request_timeout == 30.0
    assert cfg.cache_ttl == 300
    assert cfg.transport == "stdio"


def test_config_reads_all_optional_vars(clean_env, monkeypatch):
    """Every optional environment variable is picked up and mapped to its Config field, so operators can tune all knobs without code changes."""
    monkeypatch.setenv("YNAB_PERSONAL_TOKEN", "secret-pat")
    monkeypatch.setenv("YNAB_DEFAULT_BUDGET_ID", "last-used")
    monkeypatch.setenv("YNAB_REQUEST_TIMEOUT", "60")
    monkeypatch.setenv("YNAB_CACHE_TTL", "900")
    monkeypatch.setenv("YNAB_EXPORT_DIR", "/tmp/exports")
    monkeypatch.setenv("YNAB_MCP_TRANSPORT", "http")
    monkeypatch.setenv("YNAB_MCP_HOST", "0.0.0.0")
    monkeypatch.setenv("YNAB_MCP_PORT", "9000")
    monkeypatch.setenv("YNAB_MCP_API_KEY", "super-secret")
    cfg = Config.from_env()
    assert cfg.default_budget_id == "last-used"
    assert cfg.request_timeout == 60.0
    assert cfg.cache_ttl == 900
    assert cfg.export_dir.endswith("exports") or cfg.export_dir.endswith("exports/")
    assert cfg.transport == "http"
    assert cfg.http_host == "0.0.0.0"
    assert cfg.http_port == 9000
    assert cfg.http_api_key == "super-secret"


def test_http_transport_requires_api_key(clean_env, monkeypatch):
    """Selecting http transport without setting YNAB_MCP_API_KEY is rejected at startup — exposing an unauthenticated HTTP endpoint is a security violation."""
    monkeypatch.setenv("YNAB_PERSONAL_TOKEN", "secret-pat")
    monkeypatch.setenv("YNAB_MCP_TRANSPORT", "http")
    with pytest.raises(ValueError) as exc:
        Config.from_env()
    assert "YNAB_MCP_API_KEY" in str(exc.value)


def test_resolve_budget_id_uses_arg_when_given():
    """An explicit budget_id argument takes priority over the configured default, so per-call overrides always win."""
    cfg_default_set = _make_config(default_budget_id="default-uuid")
    assert resolve_budget_id("passed-uuid", cfg_default_set) == "passed-uuid"


def test_resolve_budget_id_falls_back_to_default():
    """When no budget_id is supplied by the caller, the configured default budget ID is used as the fallback."""
    cfg = _make_config(default_budget_id="default-uuid")
    assert resolve_budget_id(None, cfg) == "default-uuid"


def test_resolve_budget_id_returns_none_when_neither_available():
    """When neither a per-call budget_id nor a default is configured, resolve returns None — the tool layer is responsible for surfacing the error."""
    cfg = _make_config(default_budget_id=None)
    assert resolve_budget_id(None, cfg) is None


def _make_config(default_budget_id):
    return Config(
        token="t",
        default_budget_id=default_budget_id,
        request_timeout=30.0,
        cache_ttl=300,
        export_dir="./exports",
        transport="stdio",
        http_host="127.0.0.1",
        http_port=8765,
        http_api_key=None,
    )
