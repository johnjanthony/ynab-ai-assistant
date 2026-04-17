from tools._tx_format import format_transaction_row


def test_format_transaction_row_basic():
    """A fully-populated raw YNAB transaction is formatted with the currency amount as a human-readable string and cleared/approved as booleans."""
    raw = {
        "id": "t1", "date": "2026-04-15", "amount": -4250,
        "payee_name": "Chipotle", "memo": "lunch",
        "category_name": "Restaurants", "account_name": "Credit Card",
        "cleared": "cleared", "approved": True,
    }
    assert format_transaction_row(raw) == {
        "date": "2026-04-15",
        "payee_name": "Chipotle",
        "memo": "lunch",
        "category_name": "Restaurants",
        "account_name": "Credit Card",
        "amount": "-$4.25",
        "cleared": True,
        "approved": True,
    }


def test_format_transaction_row_uncleared():
    """An uncleared, unapproved transaction with null fields formats cleanly — nulls pass through and "uncleared" maps to `cleared=False`."""
    raw = {
        "date": "2026-04-15", "amount": 0, "payee_name": None, "memo": None,
        "category_name": None, "account_name": "A",
        "cleared": "uncleared", "approved": False,
    }
    row = format_transaction_row(raw)
    assert row["cleared"] is False
    assert row["approved"] is False
    assert row["amount"] == "$0.00"


def test_format_transaction_row_reconciled_is_cleared():
    """YNAB's "reconciled" cleared state is treated as cleared=True — reconciled is a stricter form of cleared, not a separate state."""
    raw = {
        "date": "2026-04-15", "amount": -1000, "payee_name": "X", "memo": None,
        "category_name": "Y", "account_name": "Z",
        "cleared": "reconciled", "approved": True,
    }
    assert format_transaction_row(raw)["cleared"] is True
