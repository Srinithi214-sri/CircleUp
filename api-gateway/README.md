# CircleUp API Gateway

This directory runs [Apache APISIX](https://apisix.apache.org/) as the HTTP entry point for CircleUp services. APISIX reads its routes from local YAML and discovers service instances through Eureka. There is no application code in this repository; the gateway behavior is defined by `apisix.yaml`, `config.yaml`, and `docker-compose.yaml`.

## Request flow

```text
Client
  │ HTTP :9080
  ▼
APISIX ── matches /users/* ──► Eureka discovery (eureka-server:8761)
  │                                  │
  └────────────── forwards to a discovered AUTHENTICATION-SERVICE instance
```

The current route in `apisix.yaml` matches requests under `/users/`. APISIX looks up the service named `AUTHENTICATION-SERVICE` using Eureka and load-balances across the discovered instances with `roundrobin`. The route does not define a URI rewrite, so the matched request path is forwarded as-is. Requests to `/groups` and `/groups/*` go to `GROUP-SERVICE` in the same way. Any other path has no route configured here.

## Requirements

- Docker Engine and the Docker Compose plugin.
- A Docker network named `circleup-network` shared with the Eureka server and backend services.
- Eureka reachable from the gateway container at `http://eureka-server:8761`.
- The authentication service registered in Eureka as `AUTHENTICATION-SERVICE` and reachable on its registered address and port.

The Compose file declares `circleup-network` as external, so it must already exist. Create it if needed:

```sh
docker network create circleup-network
```

If the network already exists, do not create it again. Start Eureka and the backend on this same network before sending gateway requests.

## Run the gateway

From this directory:

```sh
docker compose up -d
```

This starts `apache/apisix:3.9.1-debian`, mounts the two YAML configuration files read-only, and publishes the gateway's HTTP listener on host port `9080`.

Check startup and discovery-related logs:

```sh
docker compose ps
docker compose logs -f apisix
```

Send a request through the gateway (replace the path with an endpoint supported by the authentication service):

```sh
curl -i http://localhost:9080/users/
```

The response comes from the backend route. A connection failure or gateway error can indicate that the backend is not registered, Eureka is unreachable, or the service is not reachable on the shared Docker network.

Stop the gateway with:

```sh
docker compose down
```

## Configuration files

### `docker-compose.yaml`

Runs the APISIX container, maps host port `9080` to container port `9080`, mounts the configuration files, and attaches the container to the external `circleup-network`. The container restarts unless stopped.

### `config.yaml`

Sets APISIX to `data_plane` mode with the YAML configuration provider. It configures Eureka discovery at `http://eureka-server:8761`, polling every 10 seconds, with connection, send, and read timeouts of 2, 2, and 5 seconds respectively.

### `apisix.yaml`

Contains declarative routes. The existing `authentication-service` route maps `/users/*` to the Eureka service `AUTHENTICATION-SERVICE` using round-robin balancing.

## Adding a route

Add another item under `routes` in `apisix.yaml`. Give it a unique `id`, set the incoming `uri`, and configure an `upstream` with the exact Eureka service name and discovery type. For example:

```yaml
  - id: example-service
    uri: /example/*
    upstream:
      service_name: EXAMPLE-SERVICE
      discovery_type: eureka
      type: roundrobin
```

Ensure the target service registers with Eureka under that name and shares `circleup-network`. Restart APISIX after changing the mounted YAML so it loads the updated declarative configuration:

```sh
docker compose restart apisix
```

## Current scope

This configuration exposes the APISIX HTTP listener on port `9080`. It does not configure TLS, authentication or rate limiting at the gateway, URI rewriting, or routes beyond `/users/*` and `/groups`; those need to be added explicitly if required.
