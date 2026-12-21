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

The current route in `apisix.yaml` matches requests under `/users/`. APISIX looks up the service named `AUTHENTICATION-SERVICE` using Eureka and load-balances across the discovered instances with `roundrobin`. The route does not define a URI rewrite, so the matched request path is forwarded as-is. Requests to `/groups` and `/groups/*` go to `GROUP-SERVICE`, and `/notifications` and `/notifications/*` go to `NOTIFICATION-SERVICE`, in the same way. Any other path has no route configured here.

## What the gateway checks

| Feature | Plugin | Applies to | Setting |
|---|---|---|---|
| Token check | `openid-connect` | Everything except `/users/login` and `/users/register` | Needs `Authorization: Bearer <token>`, otherwise `401` |
| Rate limit | `limit-count` | `/users/login` and `/users/register` together | 10 requests per minute for each IP address, then `429` |
| Rate limit | `limit-count` | Routes that need a token | 100 requests per minute for each token, then `429` |
| CORS | `cors` | Every request | Allows `http://localhost:3000` and `http://localhost:5173` |
| Request id | `request-id` | Every request | Adds `X-Request-Id` to the request, the response and the log |

- **Tokens:** the gateway checks the signature with authentication-service's public key, so it can check tokens but not create them. It accepts a token for up to 2 minutes after it expires, to allow for clock differences. The services still do their own checks.
- **CORS:** add your frontend's address to `allow_origins` in `apisix.yaml`. Do not also set up CORS in the services, because browsers reject duplicate CORS headers.
- **Rate limits:** counts are kept in memory, so they reset when APISIX restarts and are not shared between several gateways. With Docker Desktop, all requests from your computer can appear to come from one IP address.
- **Logs:** `docker compose logs apisix` shows one JSON line per request. An empty `service` means the gateway answered without calling a service. Tokens are not logged.

## Requirements

- Docker Engine and the Docker Compose plugin.
- A Docker network named `circleup-network` shared with the Eureka server and backend services.
- Eureka reachable from the gateway container at `http://eureka-server:8761`.
- The public key at `secrets/jwt-public.pem` in the repository root (see the main README). The gateway does not start without it.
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

Send a request through the gateway (without the header, the gateway answers `401`):

```sh
curl -i http://localhost:9080/groups -H "Authorization: Bearer <token from /users/login>"
```

The response comes from the backend route. A connection failure or gateway error can indicate that the backend is not registered, Eureka is unreachable, or the service is not reachable on the shared Docker network.

Stop the gateway with:

```sh
docker compose down
```

## Configuration files

### `docker-compose.yaml`

Runs the APISIX container, maps host port `9080` to container port `9080`, mounts the configuration files and the public key, and attaches the container to the external `circleup-network`. The container restarts unless stopped.

### `config.yaml`

Sets APISIX to `data_plane` mode with the YAML configuration provider. It configures Eureka discovery at `http://eureka-server:8761`, polling every 10 seconds, with connection, send, and read timeouts of 2, 2, and 5 seconds respectively. It also sets the access log format.

### `apisix.yaml`

- `global_rules`: plugins for every request.
- `plugin_configs`: the `logged-in` group of plugins, shared by routes that need a token.
- `routes`: which paths go to which Eureka service. `/users/login` and `/users/register` have their own route because they work without a token.

Keep `#END` as the last line, or APISIX ignores the file.

## Adding a route

Add another item under `routes` in `apisix.yaml`. Give it a unique `id`, set the incoming `uri`, and configure an `upstream` with the exact Eureka service name and discovery type. For example:

```yaml
  - id: example-service
    uri: /example/*
    plugin_config_id: logged-in   # leave this out only if the route should work without a token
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

This configuration exposes the APISIX HTTP listener on port `9080`. It does not configure TLS, URI rewriting, or routes beyond `/users/*`, `/groups` and `/notifications`; those need to be added explicitly if required. The root `docker-compose.yml` also publishes the services on ports `8081`, `8082` and `8086`, and requests sent there skip the gateway's checks.
