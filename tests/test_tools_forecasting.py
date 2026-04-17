from datetime import date, timedelta


def test_list_scheduled_transactions_weekly_expands(ctx, fake_client):
	"""A weekly scheduled transaction is expanded into individual occurrences within the days_ahead window, each with the correct date, formatted amount, and frequency label."""
	from tools.forecasting import list_scheduled_transactions
	today = date.today()
	date_next = (today + timedelta(days=1)).isoformat()
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": date_next, "date_next": date_next,
		 "frequency": "weekly", "amount": -2500, "memo": "Coffee",
		 "account_id": "a1", "account_name": "Credit",
		 "payee_id": "p1", "payee_name": "Starbucks",
		 "category_id": "c1", "category_name": "Dining",
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
	]
	result = list_scheduled_transactions(ctx, days_ahead=21)
	assert len(result) == 3  # weekly -> 1 + 7 + 14 days after today
	assert result[0]["occurs_on"] == date_next
	assert result[0]["amount"] == "-$2.50"
	assert result[0]["amount_milliunits"] == -2500
	assert result[0]["frequency"] == "weekly"


def test_list_scheduled_transactions_skips_deleted(ctx, fake_client):
	"""Deleted scheduled transactions are omitted from the forecast even when their date_next falls within the window — soft-deleted records must not appear."""
	from tools.forecasting import list_scheduled_transactions
	today = date.today()
	future = (today + timedelta(days=5)).isoformat()
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": future, "date_next": future,
		 "frequency": "never", "amount": -100, "memo": None,
		 "account_id": "a1", "account_name": "A",
		 "payee_id": None, "payee_name": "Kept",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
		{"id": "s2", "date_first": future, "date_next": future,
		 "frequency": "never", "amount": -100, "memo": None,
		 "account_id": "a1", "account_name": "A",
		 "payee_id": None, "payee_name": "Dropped",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": True, "subtransactions": []},
	]
	result = list_scheduled_transactions(ctx, days_ahead=30)
	payees = [r["payee_name"] for r in result]
	assert payees == ["Kept"]


def test_list_scheduled_transactions_sorted_ascending(ctx, fake_client):
	"""Results are sorted chronologically (earliest first) regardless of the order the API returns them, so the caller sees the most imminent transaction first."""
	from tools.forecasting import list_scheduled_transactions
	today = date.today()
	a = (today + timedelta(days=3)).isoformat()
	b = (today + timedelta(days=10)).isoformat()
	fake_client.scheduled["default-budget"] = [
		{"id": "s-later", "date_first": b, "date_next": b, "frequency": "never",
		 "amount": -100, "memo": None, "account_id": "a1", "account_name": "A",
		 "payee_id": None, "payee_name": "Later",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
		{"id": "s-earlier", "date_first": a, "date_next": a, "frequency": "never",
		 "amount": -100, "memo": None, "account_id": "a1", "account_name": "A",
		 "payee_id": None, "payee_name": "Earlier",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
	]
	result = list_scheduled_transactions(ctx, days_ahead=30)
	payees = [r["payee_name"] for r in result]
	assert payees == ["Earlier", "Later"]


def test_list_scheduled_transactions_rejects_bad_days_ahead(ctx):
	"""days_ahead values outside the valid range (1–365) are rejected with BadInput — 0 days is meaningless and more than a year is beyond useful forecast horizon."""
	from tools.forecasting import list_scheduled_transactions
	result = list_scheduled_transactions(ctx, days_ahead=0)
	assert result["error"]["type"] == "BadInput"
	result = list_scheduled_transactions(ctx, days_ahead=366)
	assert result["error"]["type"] == "BadInput"


def test_list_scheduled_transactions_skips_past_date_next(ctx, fake_client):
	"""Scheduled transactions whose date_next is already in the past are excluded — they are overdue entries that YNAB hasn't entered yet, not future forecasted items."""
	from tools.forecasting import list_scheduled_transactions
	today = date.today()
	past = (today - timedelta(days=10)).isoformat()
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": past, "date_next": past, "frequency": "never",
		 "amount": -100, "memo": None, "account_id": "a1", "account_name": "A",
		 "payee_id": None, "payee_name": "Old",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
	]
	result = list_scheduled_transactions(ctx, days_ahead=30)
	assert result == []


def test_project_account_balance_single_account(ctx, fake_client):
	"""project_account_balance starts from the current account balance, applies each scheduled transaction within the window, and reports the ending balance, minimum balance date, and whether the account dipped below zero."""
	from tools.forecasting import project_account_balance
	today = date.today()
	future = (today + timedelta(days=10)).isoformat()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-check", "name": "Checking", "type": "checking", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 100000},  # $100.00
	]
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": future, "date_next": future, "frequency": "never",
		 "amount": -25000, "memo": "rent", "account_id": "a-check", "account_name": "Checking",
		 "payee_id": None, "payee_name": "Landlord", "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
	]
	result = project_account_balance(ctx, through_date=through, account="Checking")
	assert len(result) == 1
	row = result[0]
	assert row["account_name"] == "Checking"
	assert row["starting_balance_milliunits"] == 100000
	assert row["ending_balance_milliunits"] == 75000
	assert row["min_balance_milliunits"] == 75000
	assert row["min_balance_date"] == future
	assert row["below_zero"] is False
	assert row["applied_transaction_count"] == 1


def test_project_account_balance_flags_below_zero(ctx, fake_client):
	"""When scheduled outflows temporarily drive the balance negative before an income deposit recovers it, below_zero=True and below_zero_first_date record the first date the balance goes negative."""
	from tools.forecasting import project_account_balance
	today = date.today()
	d1 = (today + timedelta(days=5)).isoformat()
	d2 = (today + timedelta(days=20)).isoformat()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-check", "name": "Checking", "type": "checking", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 10000},  # $10.00
	]
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": d1, "date_next": d1, "frequency": "never",
		 "amount": -15000, "memo": None, "account_id": "a-check", "account_name": "Checking",
		 "payee_id": None, "payee_name": "Bill A", "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
		{"id": "s2", "date_first": d2, "date_next": d2, "frequency": "never",
		 "amount": 20000, "memo": None, "account_id": "a-check", "account_name": "Checking",
		 "payee_id": None, "payee_name": "Paycheck", "category_id": None, "category_name": None,
		 "transfer_account_id": None, "deleted": False, "subtransactions": []},
	]
	result = project_account_balance(ctx, through_date=through, account="Checking")
	row = result[0]
	assert row["below_zero"] is True
	assert row["below_zero_first_date"] == d1
	assert row["min_balance_milliunits"] == -5000
	assert row["ending_balance_milliunits"] == 15000


def test_project_account_balance_all_accounts_when_none(ctx, fake_client):
	"""When no account filter is provided, all open on-budget accounts are projected — closed accounts and off-budget (tracking) accounts are excluded as they cannot have scheduled transactions applied."""
	from tools.forecasting import project_account_balance
	today = date.today()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-check", "name": "Checking", "type": "checking", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 100000},
		{"id": "a-save", "name": "Savings", "type": "savings", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 500000},
		{"id": "a-closed", "name": "Old", "type": "checking", "on_budget": True,
		 "closed": True, "deleted": False, "balance": 0},
		{"id": "a-offbudget", "name": "Brokerage", "type": "otherAsset", "on_budget": False,
		 "closed": False, "deleted": False, "balance": 1000000},
	]
	result = project_account_balance(ctx, through_date=through)
	names = [r["account_name"] for r in result]
	assert set(names) == {"Checking", "Savings"}  # skip closed and off-budget


def test_project_account_balance_transfer_applies_opposite_side(ctx, fake_client):
	"""A scheduled transfer between two on-budget accounts is applied as a debit on the source account and a credit on the destination account — both sides of the transfer are projected simultaneously."""
	from tools.forecasting import project_account_balance
	today = date.today()
	d1 = (today + timedelta(days=5)).isoformat()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-check", "name": "Checking", "type": "checking", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 100000},
		{"id": "a-save", "name": "Savings", "type": "savings", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 200000},
	]
	fake_client.scheduled["default-budget"] = [
		{"id": "s1", "date_first": d1, "date_next": d1, "frequency": "never",
		 "amount": -30000, "memo": "transfer", "account_id": "a-check", "account_name": "Checking",
		 "payee_id": None, "payee_name": "Transfer : Savings",
		 "category_id": None, "category_name": None,
		 "transfer_account_id": "a-save", "deleted": False, "subtransactions": []},
	]
	result = project_account_balance(ctx, through_date=through)
	row_by_name = {r["account_name"]: r for r in result}
	assert row_by_name["Checking"]["ending_balance_milliunits"] == 70000
	assert row_by_name["Savings"]["ending_balance_milliunits"] == 230000


def test_project_account_balance_rejects_bad_through_date(ctx):
	"""A through_date that isn't a valid YYYY-MM-DD date (e.g. "next month") is rejected with BadInput before any API calls are made."""
	from tools.forecasting import project_account_balance
	result = project_account_balance(ctx, through_date="next month")
	assert result["error"]["type"] == "BadInput"


def test_project_account_balance_credit_card_not_flagged_below_zero(ctx, fake_client):
	"""Credit cards (and other debt-type accounts) have naturally negative balances — owing money, not overdraft. The below_zero flag should suppress for these account types."""
	from tools.forecasting import project_account_balance
	today = date.today()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-cc", "name": "Credit Card", "type": "creditCard", "on_budget": True,
		 "closed": False, "deleted": False, "balance": -50000},
		{"id": "a-check", "name": "Checking", "type": "checking", "on_budget": True,
		 "closed": False, "deleted": False, "balance": 10000},
	]
	result = project_account_balance(ctx, through_date=through)
	row_by_name = {r["account_name"]: r for r in result}
	# Credit card: negative balance is normal, NOT flagged
	assert row_by_name["Credit Card"]["below_zero"] is False
	assert row_by_name["Credit Card"]["below_zero_first_date"] is None
	# But min_balance still reports the actual value
	assert row_by_name["Credit Card"]["min_balance_milliunits"] == -50000
	# Checking account with positive balance: also not flagged (not below zero)
	assert row_by_name["Checking"]["below_zero"] is False


def test_project_account_balance_mortgage_not_flagged_below_zero(ctx, fake_client):
	"""Loan accounts (mortgage, autoLoan, etc.) also have naturally negative balances. Same suppression."""
	from tools.forecasting import project_account_balance
	today = date.today()
	through = (today + timedelta(days=30)).isoformat()
	fake_client.accounts["default-budget"] = [
		{"id": "a-mort", "name": "Mortgage", "type": "mortgage", "on_budget": True,
		 "closed": False, "deleted": False, "balance": -350000000},  # -$350,000
	]
	result = project_account_balance(ctx, through_date=through)
	row = result[0]
	assert row["below_zero"] is False
	assert row["below_zero_first_date"] is None
