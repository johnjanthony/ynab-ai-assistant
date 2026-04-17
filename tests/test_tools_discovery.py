from tools.discovery import list_budgets, list_accounts, list_categories


def test_list_budgets_returns_summaries(ctx, fake_client):
    fake_client.budgets = [
        {"id": "b1", "name": "My Budget", "last_modified_on": "2026-04-15T12:00:00Z",
         "currency_format": {"iso_code": "USD"}},
    ]
    result = list_budgets(ctx)
    assert result == [
        {"id": "b1", "name": "My Budget", "last_modified_on": "2026-04-15T12:00:00Z",
         "currency_iso_code": "USD"},
    ]


def test_list_budgets_handles_null_currency_format(ctx, fake_client):
    fake_client.budgets = [{"id": "b1", "name": "B", "last_modified_on": "t", "currency_format": None}]
    result = list_budgets(ctx)
    assert result[0]["currency_iso_code"] is None


def test_list_accounts_default_budget(ctx, fake_client):
    fake_client.accounts["default-budget"] = [
        {"id": "a1", "name": "Checking", "type": "checking", "on_budget": True,
         "closed": False, "deleted": False,
         "balance": 125000, "cleared_balance": 120000, "uncleared_balance": 5000},
    ]
    result = list_accounts(ctx)
    assert result == [{
        "id": "a1", "name": "Checking", "type": "checking", "on_budget": True, "closed": False,
        "balance": "$125.00", "cleared_balance": "$120.00", "uncleared_balance": "$5.00",
    }]


def test_list_accounts_filters_closed_by_default(ctx, fake_client):
    fake_client.accounts["default-budget"] = [
        {"id": "a1", "name": "Open", "type": "checking", "on_budget": True,
         "closed": False, "deleted": False, "balance": 0, "cleared_balance": 0, "uncleared_balance": 0},
        {"id": "a2", "name": "Closed", "type": "checking", "on_budget": True,
         "closed": True, "deleted": False, "balance": 0, "cleared_balance": 0, "uncleared_balance": 0},
    ]
    result = list_accounts(ctx)
    assert [a["name"] for a in result] == ["Open"]


def test_list_accounts_include_closed(ctx, fake_client):
    fake_client.accounts["default-budget"] = [
        {"id": "a1", "name": "Open", "type": "checking", "on_budget": True,
         "closed": False, "deleted": False, "balance": 0, "cleared_balance": 0, "uncleared_balance": 0},
        {"id": "a2", "name": "Closed", "type": "checking", "on_budget": True,
         "closed": True, "deleted": False, "balance": 0, "cleared_balance": 0, "uncleared_balance": 0},
    ]
    result = list_accounts(ctx, include_closed=True)
    assert [a["name"] for a in result] == ["Open", "Closed"]


def test_list_accounts_missing_budget_returns_bad_input(ctx_no_default):
    result = list_accounts(ctx_no_default)
    assert result["error"]["type"] == "BadInput"
    assert result["error"]["field"] == "budget_id"


def test_list_categories_groups_and_flags(ctx, fake_client):
    fake_client.category_groups["default-budget"] = [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c1", "name": "Groceries", "deleted": False, "hidden": False,
             "budgeted": 50000, "activity": -42000, "balance": 8000},
            {"id": "c2", "name": "Restaurants", "deleted": False, "hidden": False,
             "budgeted": 20000, "activity": -25000, "balance": -5000},
        ]},
        {"name": "Credit Card Payments", "deleted": False, "hidden": False, "categories": []},
        {"name": "Hidden", "deleted": False, "hidden": True, "categories": []},
    ]
    result = list_categories(ctx)
    assert len(result["groups"]) == 1
    assert result["groups"][0]["group_name"] == "Everyday"
    cats = result["groups"][0]["categories"]
    assert cats[0] == {
        "id": "c1", "name": "Groceries",
        "budgeted": "$50.00", "activity": "-$42.00", "balance": "$8.00",
        "balance_milliunits": 8000, "overdrawn": False,
    }
    assert cats[1]["overdrawn"] is True
