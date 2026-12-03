import pytest

from flowark_agent.systemkind import is_infrastructure


@pytest.mark.parametrize(
    "kind",
    [
        "database",
        "Database",
        "relational_database",
        "messaging",
        "message-broker",
        "event streaming",
        "storage",
        "bucket",
        "cache",
        "cluster",
        "loadbalancer",
        "load_balancer",
    ],
)
def test_infrastructure_types_are_judged_from_health_only(kind: str) -> None:
    assert is_infrastructure(kind)


@pytest.mark.parametrize(
    "kind", ["application", "gateway", "worker", "function", "service", "api", "other", "", None, "crm"]
)
def test_applications_and_unknown_types_are_read_through_logs(kind: str | None) -> None:
    assert not is_infrastructure(kind)
