#!/bin/sh
# Makes the sign-in to Keycloak's administration use the address the console has on this server
# (KEYCLOAK_ADMIN_PORT) instead of the public one, where it is not served. KC_HOSTNAME_ADMIN alone does
# not do that: Keycloak takes the address of a sign-in page from the realm.
#
# Run it from infra/ once after the first start, and again after changing KEYCLOAK_ADMIN_PORT:
#   sh keycloak/admin-console.sh              signs in with the first administrator from .env
#   sh keycloak/admin-console.sh <username>   signs in with another one and asks for the password
set -eu

if [ $# -gt 0 ]; then
  printf 'Password of %s: ' "$1" >&2
  trap 'stty echo 2>/dev/null || true' EXIT
  stty -echo 2>/dev/null || true
  IFS= read -r KC_CLI_PASSWORD
  stty echo 2>/dev/null || true
  echo >&2
  export KC_CLI_PASSWORD
  set -- -e KC_CLI_PASSWORD -e "ADMIN_USER=$1"
fi

# The settings come from inside the container, so they are the ones Keycloak is running with.
docker compose exec -T "$@" keycloak bash -c '
  export KC_CLI_PASSWORD="${KC_CLI_PASSWORD-$KC_BOOTSTRAP_ADMIN_PASSWORD}"
  /opt/keycloak/bin/kcadm.sh update realms/master -s "attributes.frontendUrl=$KC_HOSTNAME_ADMIN" \
    --no-config --server http://localhost:8080/auth --realm master --user "${ADMIN_USER-$KC_BOOTSTRAP_ADMIN_USERNAME}" &&
  echo "The administration is at $KC_HOSTNAME_ADMIN/admin/ on this server."'
