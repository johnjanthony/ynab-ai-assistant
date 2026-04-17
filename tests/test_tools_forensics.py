from datetime import date, timedelta


def _today_str() -> str:
    return date.today().isoformat()


def _days_ago(n: int) -> str:
    return (date.today() - timedelta(days=n)).isoformat()


def test_find_last_transactions_matches_payee(ctx, fake_client):
    """find_last_transactions performs a case-insensitive substring match on payee_name so users can search with partial names like "chipotle"."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = [
        {"date": _days_ago(2), "amount": -4250, "payee_name": "Chipotle Mexican Grill",
         "memo": None, "category_name": "Restaurants", "account_name": "Credit",
         "cleared": "cleared", "approved": True},
        {"date": _days_ago(40), "amount": -3150, "payee_name": "Panera Bread",
         "memo": None, "category_name": "Restaurants", "account_name": "Credit",
         "cleared": "cleared", "approved": True},
    ]
    result = find_last_transactions(ctx, query="chipotle")
    assert len(result) == 1
    assert result[0]["payee_name"] == "Chipotle Mexican Grill"


def test_find_last_transactions_matches_memo(ctx, fake_client):
    """Memo text is included in the search scope so transactions like a "cat food - weekly" purchase at Target can be found by memo keyword."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = [
        {"date": _days_ago(2), "amount": -800, "payee_name": "Target",
         "memo": "cat food - weekly", "category_name": "Pets", "account_name": "A",
         "cleared": "cleared", "approved": True},
    ]
    result = find_last_transactions(ctx, query="cat food")
    assert len(result) == 1
    assert "cat food" in result[0]["memo"]


def test_find_last_transactions_matches_category(ctx, fake_client):
    """Category name is included in the search scope, allowing queries like "cat food" to match a category named "Cat Food" even when payee and memo differ."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = [
        {"date": _days_ago(1), "amount": -800, "payee_name": "Generic",
         "memo": None, "category_name": "Cat Food", "account_name": "A",
         "cleared": "cleared", "approved": True},
    ]
    result = find_last_transactions(ctx, query="cat food")
    assert len(result) == 1


def test_find_last_transactions_sorts_desc_by_date(ctx, fake_client):
    """Results are returned newest-first so the most recent matching transaction appears at index 0 without the caller needing to sort."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = [
        {"date": _days_ago(30), "amount": -1000, "payee_name": "Amazon",
         "memo": None, "category_name": "Household", "account_name": "A",
         "cleared": "cleared", "approved": True},
        {"date": _days_ago(1), "amount": -2000, "payee_name": "Amazon",
         "memo": None, "category_name": "Household", "account_name": "A",
         "cleared": "cleared", "approved": True},
        {"date": _days_ago(10), "amount": -1500, "payee_name": "Amazon",
         "memo": None, "category_name": "Household", "account_name": "A",
         "cleared": "cleared", "approved": True},
    ]
    result = find_last_transactions(ctx, query="amazon", limit=3)
    dates = [r["date"] for r in result]
    assert dates == sorted(dates, reverse=True)


def test_find_last_transactions_limits(ctx, fake_client):
    """The limit parameter caps the number of results returned, preventing the LLM context from being flooded by a high-volume payee."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = [
        {"date": _days_ago(i), "amount": -100, "payee_name": "X",
         "memo": None, "category_name": "Y", "account_name": "A",
         "cleared": "cleared", "approved": True}
        for i in range(10)
    ]
    result = find_last_transactions(ctx, query="x", limit=3)
    assert len(result) == 3


def test_find_last_transactions_widens_to_3_years_on_no_match(ctx, fake_client):
    """When the default 1-year window finds nothing, the search automatically widens to 3 years to surface infrequent or old transactions."""
    from tools.forensics import find_last_transactions
    since_365 = (date.today() - timedelta(days=365)).isoformat()
    since_3y = (date.today() - timedelta(days=365 * 3)).isoformat()
    fake_client.transactions_by_since[("default-budget", since_365)] = []
    fake_client.transactions_by_since[("default-budget", since_3y)] = [
        {"date": _days_ago(500), "amount": -800, "payee_name": "Specialty Pet Store",
         "memo": None, "category_name": "Pets", "account_name": "A",
         "cleared": "cleared", "approved": True},
    ]
    result = find_last_transactions(ctx, query="pet store")
    assert len(result) == 1


def test_find_last_transactions_empty_when_no_match_ever(ctx, fake_client):
    """When neither the 1-year nor 3-year window contains a matching transaction, an empty list is returned rather than an error."""
    from tools.forensics import find_last_transactions
    # both windows empty -> return []
    result = find_last_transactions(ctx, query="never happened")
    assert result == []


def test_find_last_transactions_rejects_empty_query(ctx, fake_client):
    """An empty query string is rejected with a BadInput error — an empty search would match everything and is almost certainly a mistake."""
    from tools.forensics import find_last_transactions
    result = find_last_transactions(ctx, query="")
    assert result["error"]["type"] == "BadInput"


def test_find_last_transactions_rejects_bad_limit(ctx, fake_client):
    """Limit values outside the valid range (1–50) are rejected with BadInput to prevent zero-result or excessively large responses."""
    from tools.forensics import find_last_transactions
    result = find_last_transactions(ctx, query="x", limit=0)
    assert result["error"]["type"] == "BadInput"
    result2 = find_last_transactions(ctx, query="x", limit=51)
    assert result2["error"]["type"] == "BadInput"


# ---- spending_summary ----

INCOME_GROUP_NAMES = {"Inflow: Ready to Assign", "Income v1", "Income v2"}


def _set_budget_categories(fake_client, budget_id, groups):
    fake_client.category_groups[budget_id] = groups


def test_spending_summary_groups_by_category(ctx, fake_client):
    """spending_summary aggregates transaction amounts by category and returns per-category outflow totals plus a grand total — the primary use case for monthly budget review."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
            {"id": "c-rest", "name": "Restaurants", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-15", "amount": -4000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-02-03", "amount": -3000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Kroger",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-01-20", "amount": -2000, "category_id": "c-rest",
         "category_name": "Restaurants", "payee_name": "Chipotle",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-02-28")
    assert result["group_by"] == "category"
    keys = [row["key"] for row in result["rows"]]
    assert "Groceries" in keys
    totals = {row["key"]: row["total_milliunits"] for row in result["rows"]}
    assert totals["Groceries"] == 7000  # outflow-positive
    assert totals["Restaurants"] == 2000
    assert result["grand_total_milliunits"] == 9000
    assert result["grand_total"] == "$9.00"


def test_spending_summary_uses_subtransactions_for_splits(ctx, fake_client):
    """For split transactions the parent is ignored and each subtransaction is attributed to its own category — ensuring per-category totals are accurate even when a single purchase spans multiple budgets."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
            {"id": "c-house", "name": "Household", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -5000, "category_id": None,
         "category_name": "Split", "payee_name": "Target",
         "transfer_account_id": None, "deleted": False,
         "subtransactions": [
             {"amount": -3000, "category_name": "Groceries", "category_id": "c-groc", "deleted": False},
             {"amount": -2000, "category_name": "Household", "category_id": "c-house", "deleted": False},
         ]},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31")
    totals = {row["key"]: row["total_milliunits"] for row in result["rows"]}
    assert totals == {"Groceries": 3000, "Household": 2000}


def test_spending_summary_refund_nets_in_category(ctx, fake_client):
    """Net-by-category rule: a positive-amount (refund) transaction in an expense category reduces that category's outflow rather than being counted as inflow. $200 charge + $50 refund to Household → $150 Household outflow."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-house", "name": "Household", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": -20000, "category_id": "c-house",
         "category_name": "Household", "payee_name": "Amazon",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-01-10", "amount": 5000, "category_id": "c-house",
         "category_name": "Household", "payee_name": "Amazon",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31")
    totals = {row["key"]: row["total_milliunits"] for row in result["rows"]}
    assert totals == {"Household": 15000}  # net outflow after refund


def test_spending_summary_excludes_income(ctx, fake_client):
    """Income transactions (category name `Inflow: Ready to Assign`) are routed to inflow_total instead of rows. Matches real YNAB structure: category name is the income marker; group name is the hidden `Internal Master Category`."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        # Real YNAB structure: income category lives under the hidden "Internal Master Category" group.
        {"name": "Internal Master Category", "deleted": False, "hidden": False, "categories": [
            {"id": "c-inflow", "name": "Inflow: Ready to Assign", "deleted": False, "hidden": False},
        ]},
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": 500000, "category_id": "c-inflow",
         "category_name": "Inflow: Ready to Assign", "payee_name": "Employer",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-01-15", "amount": -5000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31")
    keys = [row["key"] for row in result["rows"]]
    assert "Inflow: Ready to Assign" not in keys
    assert result["inflow_total_milliunits"] == 500000
    assert result["inflow_total"] == "$500.00"


def test_spending_summary_excludes_transfers(ctx, fake_client):
    """Transfer transactions (with transfer_account_id set) are excluded from both category rows and inflow_total — they are internal moves between accounts, not spending or income."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -50000, "category_id": None,
         "category_name": None, "payee_name": "Transfer: Savings",
         "transfer_account_id": "a-savings", "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31")
    assert result["rows"] == []
    assert result["inflow_total_milliunits"] == 0


def test_spending_summary_group_by_month(ctx, fake_client):
    """group_by="month" pivots the summary to show total spending per calendar month, enabling trend analysis across a date range."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
        ]},
    ])
    # Three months of groceries
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -40000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-02-12", "amount": -35000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        {"date": "2026-03-08", "amount": -42000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-03-31",
                              group_by="month", filter_category="Groceries")
    keys = [row["key"] for row in result["rows"]]
    assert keys == ["2026-01", "2026-02", "2026-03"]
    totals = {row["key"]: row["total_milliunits"] for row in result["rows"]}
    assert totals == {"2026-01": 40000, "2026-02": 35000, "2026-03": 42000}


def test_spending_summary_filter_month_shortcut(ctx, fake_client):
    """Passing filter_month as a YYYY-MM shortcut automatically derives start_date and end_date as the first and last day of that month."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-03-01")] = [
        {"date": "2026-03-15", "amount": -25000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, filter_month="2026-03")
    assert result["start_date"] == "2026-03-01"
    assert result["end_date"] == "2026-03-31"


def test_spending_summary_uncategorized_bucket(ctx, fake_client):
    """Transactions with no category are collected into an "(Uncategorized)" bucket rather than being silently dropped, so the grand total stays accurate."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -1500, "category_id": None,
         "category_name": None, "payee_name": "Mystery",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31")
    keys = [row["key"] for row in result["rows"]]
    assert "(Uncategorized)" in keys


def test_spending_summary_bad_group_by(ctx):
    """An unrecognised group_by value is rejected with BadInput rather than silently defaulting to category grouping."""
    from tools.forensics import spending_summary
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31", group_by="weirdly")
    assert result["error"]["type"] == "BadInput"


def test_spending_summary_payee_grouping_uses_parent_payee_for_splits(ctx, fake_client):
    """When grouping by payee, all subtransactions of a split inherit the parent transaction's payee_name — the parent's payee always wins over any subtransaction-level payee field."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -5000, "category_id": None,
         "category_name": "Split", "payee_name": "Target",
         "transfer_account_id": None, "deleted": False,
         "subtransactions": [
             {"amount": -3000, "category_name": "Groceries", "payee_name": "DIFFERENT", "deleted": False},
             {"amount": -2000, "category_name": "Household", "payee_name": None, "deleted": False},
         ]},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31", group_by="payee")
    keys = [row["key"] for row in result["rows"]]
    # Spec: subtransactions inherit parent's payee_name. Parent always wins.
    assert keys == ["Target"]
    assert result["rows"][0]["total_milliunits"] == 5000


def test_spending_summary_no_payee_bucket(ctx, fake_client):
    """Transactions with no payee name are grouped under a "(No Payee)" bucket when grouping by payee, preventing silent omission."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [])
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-10", "amount": -1500, "category_id": None,
         "category_name": None, "payee_name": None,
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
    ]
    result = spending_summary(ctx, start_date="2026-01-01", end_date="2026-01-31", group_by="payee")
    keys = [row["key"] for row in result["rows"]]
    assert keys == ["(No Payee)"]


def test_get_month_budget_returns_formatted_view(ctx, fake_client):
    """get_month_budget() formats all monetary fields as currency strings, preserves age_of_money as an integer, and annotates categories with an overdrawn flag for quick triage."""
    from tools.forensics import get_month_budget
    fake_client.months[("default-budget", "2026-03-01")] = {
        "month": "2026-03-01",
        "income": 500000,
        "budgeted": 480000,
        "activity": -420000,
        "to_be_budgeted": 20000,
        "age_of_money": 45,
        "categories": [
            {"category_group_name": "Everyday", "name": "Groceries", "deleted": False, "hidden": False,
             "budgeted": 60000, "activity": -55000, "balance": 5000},
            {"category_group_name": "Everyday", "name": "Restaurants", "deleted": False, "hidden": False,
             "budgeted": 20000, "activity": -25000, "balance": -5000},
        ],
    }
    result = get_month_budget(ctx, month="2026-03")
    assert result["month"] == "2026-03-01"
    assert result["income"] == "$500.00"
    assert result["budgeted"] == "$480.00"
    assert result["activity"] == "-$420.00"
    assert result["to_be_budgeted"] == "$20.00"
    assert result["age_of_money"] == 45
    assert len(result["categories"]) == 2
    assert result["categories"][1]["overdrawn"] is True


def test_get_month_budget_accepts_current(ctx, fake_client):
    """The sentinel value "current" is forwarded to the YNAB API and returns this month's budget data, so callers don't need to know today's date."""
    from tools.forensics import get_month_budget
    fake_client.months[("default-budget", "current")] = {
        "month": "2026-04-01",
        "income": 0, "budgeted": 0, "activity": 0, "to_be_budgeted": 0,
        "age_of_money": None, "categories": [],
    }
    result = get_month_budget(ctx, month="current")
    assert result["month"] == "2026-04-01"


def test_get_month_budget_invalid_format(ctx):
    """A free-text month like "March 2026" is rejected with BadInput rather than forwarded to the API, catching the error before it reaches the network."""
    from tools.forensics import get_month_budget
    result = get_month_budget(ctx, month="March 2026")
    assert result["error"]["type"] == "BadInput"


def test_get_month_budget_not_found(ctx, fake_client):
    """Requesting a month that has no YNAB budget data (e.g. far in the past) returns a NotFound error so the LLM can tell the user no data exists for that period."""
    from tools.forensics import get_month_budget
    # No month payload configured -> FakeClient.get_month raises NotFoundError
    result = get_month_budget(ctx, month="1990-01")
    assert result["error"]["type"] == "NotFound"


def test_get_month_budget_skips_deleted_and_hidden_categories(ctx, fake_client):
    """Deleted and hidden categories are stripped from the month budget view so only budget-relevant categories are shown to the user."""
    from tools.forensics import get_month_budget
    fake_client.months[("default-budget", "2026-03-01")] = {
        "month": "2026-03-01", "income": 0, "budgeted": 0, "activity": 0,
        "to_be_budgeted": 0, "age_of_money": None,
        "categories": [
            {"category_group_name": "G", "name": "Kept", "deleted": False, "hidden": False,
             "budgeted": 1000, "activity": 0, "balance": 1000},
            {"category_group_name": "G", "name": "Deleted", "deleted": True, "hidden": False,
             "budgeted": 1000, "activity": 0, "balance": 1000},
            {"category_group_name": "G", "name": "Hidden", "deleted": False, "hidden": True,
             "budgeted": 1000, "activity": 0, "balance": 1000},
        ],
    }
    result = get_month_budget(ctx, month="2026-03")
    names = [c["name"] for c in result["categories"]]
    assert names == ["Kept"]


def test_search_transactions_full_endpoint_no_filters(ctx, fake_client):
    """With no account or category filter, search_transactions fetches from the full-budget endpoint and returns all transactions in the date range."""
    from tools.forensics import search_transactions
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-15", "amount": -4250, "payee_name": "Chipotle", "memo": None,
         "category_name": "Restaurants", "account_name": "Credit", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(ctx, start_date="2026-01-01", end_date="2026-01-31")
    assert len(result) == 1
    assert result[0]["payee_name"] == "Chipotle"


def test_search_transactions_routes_by_account(ctx, fake_client):
    """When an account filter is provided, search_transactions uses the per-account endpoint rather than the full-budget endpoint, proving the routing logic is correct."""
    from tools.forensics import search_transactions
    fake_client.accounts["default-budget"] = [
        {"id": "a-credit", "name": "Credit", "closed": False, "deleted": False},
    ]
    fake_client.account_transactions[("default-budget", "a-credit", "2026-01-01")] = [
        {"date": "2026-01-15", "amount": -4250, "payee_name": "Chipotle", "memo": None,
         "category_name": "Restaurants", "account_name": "Credit", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    # Also populate full-budget endpoint to prove we did NOT use it
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-01", "amount": -1, "payee_name": "SHOULD NOT APPEAR",
         "memo": None, "category_name": None, "account_name": "Other",
         "cleared": "cleared", "approved": True, "deleted": False,
         "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(
        ctx, start_date="2026-01-01", end_date="2026-01-31", account="Credit",
    )
    payees = [r["payee_name"] for r in result]
    assert "Chipotle" in payees
    assert "SHOULD NOT APPEAR" not in payees


def test_search_transactions_routes_by_category_when_no_account(ctx, fake_client):
    """When a category filter is provided without an account filter, search_transactions uses the per-category endpoint for efficiency instead of pulling all transactions."""
    from tools.forensics import search_transactions
    fake_client.category_groups["default-budget"] = [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
        ]},
    ]
    fake_client.category_transactions[("default-budget", "c-groc", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": -5000, "payee_name": "Aldi", "memo": None,
         "category_name": "Groceries", "account_name": "Credit", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(
        ctx, start_date="2026-01-01", end_date="2026-01-31", category="Groceries",
    )
    assert len(result) == 1


def test_search_transactions_query_filters_payee_or_memo(ctx, fake_client):
    """A text query filters results by case-insensitive substring match on payee_name or memo, so "amazon" finds Amazon purchases but not unrelated transactions."""
    from tools.forensics import search_transactions
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": -100, "payee_name": "Aldi", "memo": None,
         "category_name": "Groceries", "account_name": "Credit", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
        {"date": "2026-01-07", "amount": -200, "payee_name": "Amazon", "memo": "usb cable",
         "category_name": "Household", "account_name": "Credit", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(
        ctx, start_date="2026-01-01", end_date="2026-01-31", query="amazon",
    )
    assert [r["payee_name"] for r in result] == ["Amazon"]


def test_search_transactions_min_max_amount_magnitude(ctx, fake_client):
    """min_amount and max_amount filter by the absolute dollar magnitude of each transaction, so "$10 to $100" filters out both tiny ($5) and large ($150) amounts regardless of sign."""
    from tools.forensics import search_transactions
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": -12000, "payee_name": "A", "memo": None,
         "category_name": "X", "account_name": "Y", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
        {"date": "2026-01-06", "amount": -150000, "payee_name": "B", "memo": None,
         "category_name": "X", "account_name": "Y", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
        {"date": "2026-01-07", "amount": -5000, "payee_name": "C", "memo": None,
         "category_name": "X", "account_name": "Y", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(
        ctx, start_date="2026-01-01", end_date="2026-01-31",
        min_amount=10.0, max_amount=100.0,
    )
    assert [r["payee_name"] for r in result] == ["A"]


def test_search_transactions_end_date_client_filtered(ctx, fake_client):
    """Transactions after end_date are filtered out client-side (the YNAB API only takes a since_date, not a through_date), ensuring the date range is honoured precisely."""
    from tools.forensics import search_transactions
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": "2026-01-05", "amount": -1000, "payee_name": "In range", "memo": None,
         "category_name": "X", "account_name": "Y", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
        {"date": "2026-03-20", "amount": -1000, "payee_name": "Out of range", "memo": None,
         "category_name": "X", "account_name": "Y", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []},
    ]
    result = search_transactions(ctx, start_date="2026-01-01", end_date="2026-02-28")
    payees = [r["payee_name"] for r in result]
    assert payees == ["In range"]


def test_search_transactions_limit(ctx, fake_client):
    """The limit parameter caps the result set size, preventing large transaction volumes from overwhelming the LLM context window."""
    from tools.forensics import search_transactions
    fake_client.transactions_by_since[("default-budget", "2026-01-01")] = [
        {"date": f"2026-01-{i:02d}", "amount": -100, "payee_name": "X", "memo": None,
         "category_name": "Y", "account_name": "Z", "cleared": "cleared",
         "approved": True, "deleted": False, "transfer_account_id": None, "subtransactions": []}
        for i in range(1, 11)
    ]
    result = search_transactions(ctx, start_date="2026-01-01", end_date="2026-01-31", limit=3)
    assert len(result) == 3


def test_search_transactions_rejects_bad_limit(ctx):
    """A limit above the maximum allowed value (200) is rejected with BadInput to prevent runaway memory use."""
    from tools.forensics import search_transactions
    result = search_transactions(ctx, start_date="2026-01-01", end_date="2026-01-31", limit=201)
    assert result["error"]["type"] == "BadInput"


def test_search_transactions_unresolvable_account(ctx, fake_client):
    """When the account argument cannot be resolved to a known account, a structured BadInput error is returned with the field name set to "account" so the LLM can prompt for a valid choice."""
    from tools.forensics import search_transactions
    fake_client.accounts["default-budget"] = [
        {"id": "a1", "name": "Checking", "closed": False, "deleted": False},
    ]
    result = search_transactions(
        ctx, start_date="2026-01-01", end_date="2026-01-31", account="Nonexistent",
    )
    assert result["error"]["type"] == "BadInput"
    assert result["error"]["field"] == "account"


def test_spending_summary_filter_category_includes_matching_split_subs(ctx, fake_client):
    """Regression for a real-world Costco undercount: when filter_category matches a subtransaction inside a split, the transaction's matching portion contributes — not zero. Before this fix, Split parents were dropped at the filter step regardless of their subtransactions."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
            {"id": "c-house", "name": "Household", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-02-01")] = [
        # Non-split grocery transaction
        {"date": "2026-02-05", "amount": -5000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        # Costco-style split: $200 groceries + $50 household (parent $250)
        {"date": "2026-02-10", "amount": -25000, "category_id": None,
         "category_name": "Split", "payee_name": "Costco",
         "transfer_account_id": None, "deleted": False,
         "subtransactions": [
             {"amount": -20000, "category_name": "Groceries", "category_id": "c-groc", "deleted": False},
             {"amount": -5000, "category_name": "Household", "category_id": "c-house", "deleted": False},
         ]},
    ]
    # group_by='category' with filter_category='Groceries': expect $50 Aldi + $200 Costco-groceries = $250
    result = spending_summary(
        ctx, start_date="2026-02-01", end_date="2026-02-28",
        group_by="category", filter_category="Groceries",
    )
    totals = {row["key"]: row["total_milliunits"] for row in result["rows"]}
    assert totals == {"Groceries": 25000}  # $250, outflow-positive
    # count should be 2 (one non-split + one matching sub of the split)
    counts = {row["key"]: row["count"] for row in result["rows"]}
    assert counts == {"Groceries": 2}


def test_spending_summary_filter_category_group_by_month_with_splits(ctx, fake_client):
    """For group_by='month' + filter_category, a split contributes only the SUM of its matching subs (count stays 1 per transaction, so the filter-on vs filter-off count is consistent for the same transaction)."""
    from tools.forensics import spending_summary
    _set_budget_categories(fake_client, "default-budget", [
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c-groc", "name": "Groceries", "deleted": False, "hidden": False},
            {"id": "c-house", "name": "Household", "deleted": False, "hidden": False},
        ]},
    ])
    fake_client.transactions_by_since[("default-budget", "2026-02-01")] = [
        # Aldi $50 groceries (non-split)
        {"date": "2026-02-05", "amount": -5000, "category_id": "c-groc",
         "category_name": "Groceries", "payee_name": "Aldi",
         "transfer_account_id": None, "deleted": False, "subtransactions": []},
        # Costco split: $200 groceries + $50 household
        {"date": "2026-02-10", "amount": -25000, "category_id": None,
         "category_name": "Split", "payee_name": "Costco",
         "transfer_account_id": None, "deleted": False,
         "subtransactions": [
             {"amount": -20000, "category_name": "Groceries", "category_id": "c-groc", "deleted": False},
             {"amount": -5000, "category_name": "Household", "category_id": "c-house", "deleted": False},
         ]},
    ]
    result = spending_summary(
        ctx, start_date="2026-02-01", end_date="2026-02-28",
        group_by="month", filter_category="Groceries",
    )
    assert result["rows"] == [
        {"key": "2026-02", "total": "$25.00", "total_milliunits": 25000, "count": 2},
    ]


def test_get_month_budget_skips_internal_master_category_but_keeps_credit_card_payments(ctx, fake_client):
    """Internal Master Category entries (Deferred Income SubCategory etc.) clutter the month view and are filtered. Credit Card Payments are user-relevant and retained."""
    from tools.forensics import get_month_budget
    fake_client.months[("default-budget", "2026-03-01")] = {
        "month": "2026-03-01", "income": 0, "budgeted": 0, "activity": 0,
        "to_be_budgeted": 0, "age_of_money": None,
        "categories": [
            {"category_group_name": "Everyday", "name": "Groceries", "deleted": False, "hidden": False,
             "budgeted": 1000, "activity": 0, "balance": 1000},
            {"category_group_name": "Internal Master Category", "name": "Deferred Income SubCategory",
             "deleted": False, "hidden": False,
             "budgeted": 0, "activity": 0, "balance": 0},
            {"category_group_name": "Credit Card Payments", "name": "Visa", "deleted": False, "hidden": False,
             "budgeted": 500, "activity": -500, "balance": 0},
        ],
    }
    result = get_month_budget(ctx, month="2026-03")
    names = [c["name"] for c in result["categories"]]
    assert "Groceries" in names
    assert "Visa" in names  # Credit Card Payments preserved
    assert "Deferred Income SubCategory" not in names  # Internal Master Category filtered
