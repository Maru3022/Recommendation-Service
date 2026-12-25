# Local FitFlow observability

This repository provides the Prometheus, Grafana, Loki, and Promtail portion of
the local stack. The FitFlow Compose project supplies PostgreSQL, Redis, Kafka,
Elasticsearch, Eureka, Gateway, business services, Jaeger, and the OTel
Collector. The observability Compose file joins the existing
`fitflow-local_default` network; it does not start or recreate FitFlow services.

## Credentials and local-only bindings

Copy `.env.example` to `.env`. Set unique, randomly generated values for
`RECOMMENDATION_POSTGRES_PASSWORD` (needed by the full Recommendation Compose
file) and `GRAFANA_ADMIN_PASSWORD`. Keep `.env` untracked. A PowerShell-safe
example for generating two independent values without printing them:

```powershell
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $postgresBytes = New-Object byte[] 32
    $grafanaBytes = New-Object byte[] 32
    $rng.GetBytes($postgresBytes)
    $rng.GetBytes($grafanaBytes)
    $postgresPassword = [Convert]::ToBase64String($postgresBytes)
    $grafanaPassword = [Convert]::ToBase64String($grafanaBytes)
} finally {
    $rng.Dispose()
}
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
Add-Content .env "RECOMMENDATION_POSTGRES_PASSWORD=$postgresPassword"
Add-Content .env "GRAFANA_ADMIN_PASSWORD=$grafanaPassword"
Remove-Variable postgresPassword, grafanaPassword, postgresBytes, grafanaBytes
```

In the integrated setup, first create/start the FitFlow project and its
`fitflow-local_default` network using its staged smoke instructions. Then, from
this repository, start only the observability services:

```powershell
docker compose -f docker-compose.observability.yml --env-file .env up -d loki prometheus promtail grafana
```

Grafana (`127.0.0.1:3000`) and Prometheus (`127.0.0.1:9090`) bind only to
loopback. Loki has no host-published port and is reachable only by containers
on its Docker network. Grafana authentication and signup restrictions remain
enabled. Prometheus, Jaeger, and the Collector do not provide authentication;
FitFlow publishes Jaeger/Collector ports only on loopback. Do not expose the
Docker network or daemon API to untrusted clients.

Loki does not provide built-in HTTP authentication in this setup. Its
single-tenant `auth_enabled` setting is not an authentication mechanism; Loki
is therefore not published to the host and is reachable only over the local
Compose network by Grafana and Promtail.

Promtail reads Docker container logs through the local Docker socket. Its
discovery is restricted to the `fitflow-local` and `recommendation-service`
Compose projects, it drops Linux capabilities, uses a read-only root
filesystem, and has `no-new-privileges`. A read-only socket mount does not
make Docker's API read-only; run this local-only component only where access
to the Docker daemon is trusted.

## Targets, dashboards, and logs

Prometheus scrapes `/actuator/prometheus` from `api-gateway:8075`,
`training-service:8085`, `trains-service:8035`, and
`recommendation-service:8026`, plus the OTel Collector's internal metrics at
`otel-collector:8888`. The two FitFlow business services must expose the
Prometheus Actuator endpoint; the local Compose environment restricts their
management exposure to health, info, metrics, and Prometheus. A configured
target is not evidence that it is live: use **Status → Targets** and require
`UP` after startup.

Grafana provisions Prometheus and Loki datasources and two file dashboards:

- **FitFlow Service Overview**: target health, JVM heap, HTTP request rate,
  application CPU, HTTP 5xx rate, and service logs.
- **Recommendation Service Logs**: JSON log level, correlation ID, and trace ID
  filters for Recommendation-Service.

Promtail labels streams with the Compose service (`job`), container name, and
stream. It does not promote correlation or trace IDs to Loki labels, avoiding
high-cardinality indexing. Recommendation-Service Docker-profile logs include
`traceId`, `spanId`, `correlationId`, and `requestId` as JSON fields. For example:

```logql
{job="recommendation-service"} | json | traceId="TRACE_ID"
{job="recommendation-service"} | json | correlationId="CORRELATION_ID"
{job=~"api-gateway|training-service|trains-service|recommendation-service"}
```

The Gateway logging pattern includes trace and span IDs. The local Compose
configuration points Gateway and Recommendation-Service at OTLP. Training
currently has a Zipkin exporter dependency while the shared Collector config
accepts OTLP only and the FitFlow Compose file does not configure a Training
trace-export endpoint; therefore no Training trace is claimed. These settings
prepare some log/trace correlation, but only a live request followed by a
matching Jaeger trace and Loki entry can prove it. Kafka/Temporal event tracing
is not established by these HTTP-oriented settings.

## Manual checks

After startup, verify:

```powershell
Invoke-WebRequest http://127.0.0.1:3000/api/health
Invoke-RestMethod http://127.0.0.1:9090/api/v1/targets
docker compose -f docker-compose.observability.yml logs --tail 50 prometheus promtail loki grafana
```

Log queries are run through Grafana Explore using the Loki datasource. Use the
Jaeger UI supplied by FitFlow at `http://127.0.0.1:16686`. These configuration
checks do not replace live verification of target health, log ingestion,
dashboards, trace propagation, or persistence across restarts.

Observability data uses named volumes `recommendation-service_loki-data`,
`recommendation-service_prometheus-data`, `recommendation-service_grafana-data`,
and `recommendation-service_promtail-positions`. This project does not mount
or alter FitFlow's PostgreSQL or Elasticsearch data volumes.
