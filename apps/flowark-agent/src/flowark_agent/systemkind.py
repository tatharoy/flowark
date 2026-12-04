"""Which signals fit which system (docs/design/ai-agents.md section 4c).

Applications (and gateways, workers, functions, services, APIs) write logs and have traces: they are read through logs, trace and
health. Databases, brokers, storage, caches, clusters and load balancers are not expected to push logs to the log tool: they are
judged only from their health (dashboards, monitors, open problems, metrics). A type this module does not know is an application.
"""

from __future__ import annotations

NOT_APPLICABLE_SUMMARY = "No logs for this system. Attach a system dashboard to see its health."

_INFRASTRUCTURE = frozenset(
    {
        "database", "relational_database", "nosql", "nosql_database", "datastore", "data_store", "data_warehouse",
        "messaging", "message_broker", "broker", "queue", "message_queue", "event_streaming", "streaming", "kafka",
        "storage", "object_storage", "bucket", "file_storage", "blob_storage",
        "cache", "redis", "memcached",
        "cluster", "kubernetes", "compute_cluster",
        "loadbalancer", "load_balancer", "network", "cdn", "dns", "proxy",
    }
)  # fmt: skip


def normalise(system_type: str | None) -> str:
    return (system_type or "").strip().lower().replace("-", "_").replace(" ", "_")


def is_infrastructure(system_type: str | None) -> bool:
    """True for a system that is judged from its health only (no log search, no trace)."""
    return normalise(system_type) in _INFRASTRUCTURE
