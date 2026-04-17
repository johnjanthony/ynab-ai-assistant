import csv
import json
import os
from pathlib import Path

import pytest

from config import Config
from tools._context import ToolContext


@pytest.fixture
def export_ctx(tmp_path, fake_client):
	cfg = Config(
		token="t",
		default_budget_id="default-budget",
		request_timeout=30.0,
		cache_ttl=300,
		export_dir=str(tmp_path),
		transport="stdio",
		http_host="127.0.0.1",
		http_port=8765,
		http_api_key=None,
	)
	return ToolContext(client=fake_client, cfg=cfg)


def _sample_tx(date_s, amount, payee, category="Groceries"):
	return {
		"id": f"t-{date_s}", "date": date_s, "amount": amount,
		"payee_name": payee, "memo": None, "category_name": category,
		"account_name": "Credit", "cleared": "cleared", "approved": True,
		"deleted": False, "transfer_account_id": None, "subtransactions": [],
	}


def test_export_writes_csv_with_expected_columns(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx("2026-01-15", -4250, "Chipotle", "Restaurants"),
		_sample_tx("2026-02-03", -3150, "Panera", "Restaurants"),
	]
	result = export_transactions(export_ctx, start_date="2026-01-01", end_date="2026-02-28")
	assert result["count"] == 2
	assert result["truncated"] is False
	assert "date" in result["columns"]
	assert "amount" in result["columns"]
	assert "amount_milliunits" in result["columns"]
	assert "is_subtransaction" not in result["columns"]
	path = Path(result["path"])
	assert path.exists()
	with open(path, newline="", encoding="utf-8") as fh:
		rows = list(csv.DictReader(fh))
	assert len(rows) == 2
	assert rows[0]["amount"] == "-4.25"
	assert rows[0]["amount_milliunits"] == "-4250"


def test_export_json_format(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx("2026-01-15", -4250, "Chipotle"),
	]
	result = export_transactions(
		export_ctx, start_date="2026-01-01", end_date="2026-01-31", format="json",
	)
	assert result["path"].endswith(".json")
	with open(result["path"], encoding="utf-8") as fh:
		payload = json.load(fh)
	assert len(payload) == 1
	assert payload[0]["amount"] == -4.25
	assert payload[0]["amount_milliunits"] == -4250


def test_export_filename_deterministic(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx("2026-01-15", -4250, "Chipotle"),
	]
	r1 = export_transactions(export_ctx, start_date="2026-01-01", end_date="2026-01-31")
	r2 = export_transactions(export_ctx, start_date="2026-01-01", end_date="2026-01-31")
	assert r1["path"] == r2["path"]


def test_export_filter_in_filename(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.category_groups["default-budget"] = [
		{"name": "Everyday", "deleted": False, "hidden": False, "categories": [
			{"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
		]},
	]
	fake_client.category_transactions[("default-budget", "c-groc", "2026-01-01")] = [
		_sample_tx("2026-01-15", -5000, "Aldi"),
	]
	result = export_transactions(
		export_ctx, start_date="2026-01-01", end_date="2026-01-31", category="Groceries",
	)
	assert "Groceries" in os.path.basename(result["path"])


def test_export_expand_splits(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		{"id": "tx-split", "date": "2026-01-10", "amount": -5000,
		 "payee_name": "Target", "memo": None, "category_name": "Split",
		 "account_name": "Credit", "cleared": "cleared", "approved": True,
		 "deleted": False, "transfer_account_id": None,
		 "subtransactions": [
			 {"amount": -3000, "category_name": "Groceries", "memo": None, "deleted": False},
			 {"amount": -2000, "category_name": "Household", "memo": None, "deleted": False},
		 ]},
	]
	result = export_transactions(
		export_ctx, start_date="2026-01-01", end_date="2026-01-31", expand_splits=True,
	)
	assert "is_subtransaction" in result["columns"]
	assert result["count"] == 2  # one row per subtransaction


def test_export_fields_projection(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx("2026-01-15", -4250, "Chipotle"),
	]
	result = export_transactions(
		export_ctx, start_date="2026-01-01", end_date="2026-01-31",
		fields=["date", "amount_milliunits", "category_name"],
	)
	assert result["columns"] == ["date", "amount_milliunits", "category_name"]
	with open(result["path"], newline="", encoding="utf-8") as fh:
		rows = list(csv.DictReader(fh))
	assert set(rows[0].keys()) == {"date", "amount_milliunits", "category_name"}


def test_export_10k_cap_truncates(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx(f"2026-01-{(i % 28) + 1:02d}", -100, f"P{i}")
		for i in range(12000)
	]
	result = export_transactions(export_ctx, start_date="2026-01-01", end_date="2026-12-31")
	assert result["count"] == 10000
	assert result["truncated"] is True


def test_export_rejects_invalid_format(export_ctx):
	from tools.export import export_transactions
	result = export_transactions(
		export_ctx, start_date="2026-01-01", end_date="2026-01-31", format="xml",
	)
	assert result["error"]["type"] == "BadInput"


def test_export_first_row_preview_included(export_ctx, fake_client, tmp_path):
	from tools.export import export_transactions
	fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
		_sample_tx("2026-01-15", -4250, "Chipotle"),
	]
	result = export_transactions(export_ctx, start_date="2026-01-01", end_date="2026-01-31")
	assert result["first_row_preview"]["payee_name"] == "Chipotle"
	assert result["first_row_preview"]["amount_milliunits"] == -4250
