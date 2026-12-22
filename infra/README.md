# Running MISH APP

The whole application runs from this directory — UI, backend, database and identity provider.
No other repository is needed.

## Quick start

```bash
cp .env.example .env
docker compose up -d --build
```

Then open <https://localhost> and accept the self-signed certificate warning. If you need the Keycloak admin console,
run one more command, see [Keycloak administration](#keycloak-administration).

Test accounts come from the imported Keycloak realm:

| User    | Password   | Role    |
|---------|------------|---------|
| `alice` | `password` | teacher |
| `bart`  | `password` | student |

Five wrong passwords lock an account for a minute, and Keycloak then rejects even the correct one with
the same "Invalid username or password." How to unlock it is in
[docs/deployment.md](../docs/deployment.md#ochrana-přihlašování-proti-hádání-hesel). The realm is
imported on first start only, so a stack created earlier keeps its old settings.

The import files must be named `<realm>-realm.json` (hence `mock-realm-realm.json`), otherwise Keycloak
refuses to start. Leave `keycloakVersion` in `mock-realm-realm.json` at the version the file was exported
from: Keycloak uses it to decide what to add during import, such as the `basic` scope that puts `sub`
into access tokens.

### Keycloak administration

The gateway serves only the realm in `KEYCLOAK_REALM` and the files of its sign-in pages. The admin console is
on a port of its own, bound to 127.0.0.1. Once after the first start run

```bash
sh keycloak/admin-console.sh
```

and open <http://localhost:8180/auth/admin/> (`admin` / `local-dev-only-admin`). The script sets the *Frontend URL*
of the `master` realm; `KC_HOSTNAME_ADMIN` moves only the console, and without the script its sign-in would still go
to the public address, which does not serve it: the console then stops with "Timeout when waiting for 3rd party check
iframe message." Run it again after changing `KEYCLOAK_ADMIN_PORT` or dropping the
Keycloak database. A second stack on the same machine needs its own `KEYCLOAK_ADMIN_PORT`. On a server, reach the port through an SSH tunnel:
[docs/deployment.md](../docs/deployment.md#administrace-keycloaku-přes-ssh-tunel).

### Keycloak data from an older version

Keycloak upgrades its own database on start, and a stack last run with 21.1.1 comes up on 26.8.4 with its
realms and users intact. There is no way back to the older version afterwards. To start clean instead, and
pick up the current realm files, drop just the Keycloak database (accounts and settings made in the admin
console are lost; chapters and models stay, but their authors are tied to the old accounts):

```bash
docker compose down
docker volume rm mish_keycloak-db-data
docker compose up -d
```

`.env.example` is a development file with throwaway credentials. For anything reachable from a
network start from [`.env.production.example`](.env.production.example) instead — it has no usable
values, so nothing can be left at a default by accident.

## What runs

| Service       | Purpose                                                        |
|---------------|----------------------------------------------------------------|
| `gateway`     | nginx: TLS termination and the single entry point              |
| `app`         | the MISH application — Vaadin UI and backend in one process    |
| `mongo`       | application data and uploaded model files (GridFS)             |
| `keycloak`    | login, roles and the users                                     |
| `keycloak-db` | PostgreSQL behind Keycloak                                     |
| `cert-init`   | one-off: generates the gateway's self-signed certificate       |

Only the gateway publishes ports to the network. MongoDB is reachable from the other containers only, Keycloak
also from this machine itself (`KEYCLOAK_ADMIN_PORT`).

## Configuration

Every credential is required — `docker compose` refuses to start and names the missing variable
rather than falling back to a default. The application does the same: it has no built-in database
URL or client secret, so a misconfigured deployment fails at start-up instead of silently running
against the wrong database.

`KEYCLOAK_COMMAND` works the same way and is the one variable that is not a credential:

| Environment | Value                                                | Why                                                                                     |
|-------------|------------------------------------------------------|-----------------------------------------------------------------------------------------|
| development | `start-dev --import-realm --http-relative-path=/auth` | Dev mode, and the demo realms in `keycloak/realms` are imported on first start           |
| production  | `start --http-enabled=true --http-relative-path=/auth` | Keeps the checks dev mode turns off, and without `--import-realm` the demo users stay out |

Keycloak is told its full public URL explicitly (`KC_HOSTNAME`) and keeps
`KC_HOSTNAME_BACKCHANNEL_DYNAMIC` off, so the issuer, the login redirect and the token endpoint it
advertises cannot be steered by a forged `Host` header. `KC_HOSTNAME_ADMIN` is the one other address, for the
administration only. It trusts the `X-Forwarded-*` headers
(`KC_PROXY_HEADERS`) because the gateway replaces or drops whatever the client sent in them; if you put another
proxy in front of the gateway, its address would be logged as every user's, so tell nginx to take the real one
from that proxy (`set_real_ip_from` and `real_ip_header`). TLS is terminated at the gateway, which is why Keycloak itself
serves plain HTTP on the internal network.

The gateway answers to any hostname, but redirects only to `EXTERNAL_BASE_URL`, and that is also the address
it reports to the application and Keycloak. The value must therefore be exactly what the browser uses,
including the port if `HTTPS_PORT` is not 443 (`https://localhost:8443`). Only `https://host` and
`https://host:port` are accepted, without a path or a trailing slash; the host may be an IP address
(IPv6 in brackets). With any other value redirects lead to `misconfigured.invalid`.

An internationalised hostname has to be written in its ASCII form (`xn--…`).

After changing `.env`, run `docker compose up -d` and then `docker compose restart gateway`. After pulling a new version, run

```bash
docker compose up -d --build
docker compose restart gateway
```

or, with a prebuilt image, `docker compose pull app && docker compose up -d` in place of the first line. Both
steps are needed. `restart` alone keeps the old container with its old settings and mounts, and the gateway may
then not start. `up` alone does not notice a changed `nginx.conf`, and a gateway that was not restarted after the
app was recreated answers 502.

After changing `KEYCLOAK_ADMIN_PORT`, or updating from a version that did not have `keycloak/admin-console.sh`, run that script
too ([Keycloak administration](#keycloak-administration)). Until then only the admin console is unavailable.

A header meant for the services behind the gateway belongs to the shared list in `nginx/nginx.conf`, never
to a single `location`: nginx would then stop sending the shared ones there.

The application container runs as an unprivileged user (`mish`, uid 1001), not as root.

Generate secrets with:

```bash
openssl rand -base64 32
```

## Using the hostname `mish`

The end-to-end tests and the production deployment use a real hostname. To match that locally, add

```
127.0.0.1 mish
```

to your hosts file, then set `EXTERNAL_BASE_URL=https://mish` and `EXTERNAL_HOSTNAME=mish` in `.env`
and restart with `docker compose up -d`.

The gateway also answers to `mish` **inside** the Docker network, whatever `EXTERNAL_BASE_URL` says. That matters because Keycloak
issues tokens under the browser-facing URL, and the application has to reach the same host.

## Common tasks

```bash
docker compose logs -f app
```

```bash
docker compose down
```

Add `-v` to `down` to also drop the database and the generated certificate.

## Using a real certificate

Replace `fullchain.pem` and `privkey.pem` in the `gateway-certs` volume, then restart the gateway.
`cert-init` only generates a certificate when none is present, so it will leave yours alone.

```bash
docker run --rm -v mish_gateway-certs:/certs -v /etc/letsencrypt/live/DOMAIN:/le:ro alpine \
  sh -c "cp /le/fullchain.pem /certs/ && cp /le/privkey.pem /certs/"
docker compose restart gateway
```

## Production

See [docs/deployment.md](../docs/deployment.md) for deploying from GitHub, handling secrets and
running the stack on a Raspberry Pi, including the checklist to work through before going live.
