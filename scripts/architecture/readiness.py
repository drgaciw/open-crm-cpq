"""Bounded, read-only deployment checks for the isolated frontend-uat stack."""
import json
import math
import os
import sys
import time
from http.client import HTTPConnection
from pathlib import Path
from uuid import uuid4

# Cover the CRM, quote and catalog read paths through the gateway, not just /actuator.
READS = ("organizations", "quotes", "products")


def summarize(observations, budget_ms=None):
    if not observations:
        raise ValueError("no latency samples")
    values = sorted(ms for ms, _ in observations)
    metrics = {f"p{p}_ms": round(values[math.ceil(len(values) * p / 100) - 1], 2)
               for p in (50, 95, 99)}
    metrics.update(samples=len(values), correlated=sum(bool(trace) for _, trace in observations))
    if budget_ms is not None and metrics["p95_ms"] > budget_ms:
        raise ValueError(f"p95 {metrics['p95_ms']} ms exceeds configured {budget_ms} ms")
    return metrics


def fetch(port, path):
    # A direct loopback connection cannot follow redirects to a different stack.
    connection = HTTPConnection("127.0.0.1", port, timeout=10)
    try:
        correlation = str(uuid4())
        connection.request("GET", path, headers={"X-Correlation-Id": correlation})
        response = connection.getresponse()
        if response.status != 200:
            raise RuntimeError(f"GET {path} returned HTTP {response.status}")
        body = json.loads(response.read())
        return body, response.getheader("X-Correlation-Id") == correlation
    finally:
        connection.close()


def main():
    if os.environ.get("UAT_ISOLATED") != "1":
        sys.exit("Only run from the isolated frontend-uat stage")
    ports = {name: int(port) for name, port in (item.split("=") for item in sys.argv[1:])}
    report = {"health": {}, "reads": {}}
    for name, port in ports.items():
        body, _ = fetch(port, "/actuator/health")
        if body.get("status") != "UP":
            sys.exit(f"{name} health was not UP")
        report["health"][name] = "UP"

    limit = os.environ.get("UAT_READ_P95_MS")
    if limit and (not math.isfinite(float(limit)) or float(limit) <= 0):
        sys.exit("UAT_READ_P95_MS must be positive and finite")
    for resource in READS:
        samples = []
        for i in range(101):
            start = time.perf_counter()
            body, trace = fetch(ports["gateway-service"], f"/api/v1/{resource}?page=0&size=1")
            elapsed = time.perf_counter() - start
            if body.get("success") is not True or body.get("data") is None:
                sys.exit(f"invalid {resource} list envelope")
            if i:  # one warm-up per route
                samples.append((elapsed * 1000, trace))
            time.sleep(max(0, 0.04 - elapsed))  # below the dev gateway rate limit
        report["reads"][resource] = summarize(samples, float(limit) if limit else None)
    destination = Path(os.environ["UAT_ARTIFACT_DIR"]) / "architecture.json"
    destination.write_text(json.dumps(report, indent=2) + "\n")
    print("Architecture probes", report)
    if any(row["correlated"] != row["samples"] for row in report["reads"].values()):
        sys.exit("A gateway response lost the supplied X-Correlation-Id")


if __name__ == "__main__":
    main()
