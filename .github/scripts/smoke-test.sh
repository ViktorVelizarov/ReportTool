#!/usr/bin/env bash
# Starts the Docker image of Report Studio the way CI can, without OpenRemote: with made-up credentials the service
# cannot register with a manager, but it starts, serves its web interface and keeps trying to register. Checks that the
# container becomes healthy, that it serves the page and its scripts, and that no .env file went into the image.
# Usage: smoke-test.sh <image> [port on this machine, default 5000]
set -euo pipefail

image="$1"
port="${2:-5000}"
container=$(docker run --detach --publish "$port:5000" --env OR_CLIENT_ID=ci --env OR_CLIENT_SECRET=ci "$image")

finish() {
  local status=$?
  if [ "$status" -ne 0 ]; then
    echo "--- The log of the container"
    docker logs "$container" 2>&1 | tail -n 50
  fi
  docker rm --force "$container" > /dev/null
}
trap finish EXIT

# The health check of the image asks for the page every 30 seconds
health=starting
for _ in $(seq 1 40); do
  health=$(docker inspect --format '{{.State.Health.Status}}' "$container")
  [ "$health" = healthy ] && break
  if [ "$(docker inspect --format '{{.State.Running}}' "$container")" != true ]; then
    echo "The container stopped."
    exit 1
  fi
  sleep 3
done
if [ "$health" != healthy ]; then
  echo "The container is $health after two minutes."
  exit 1
fi

page=$(curl --fail --silent --show-error "http://localhost:$port/")
if ! grep --quiet '<title>Report Studio</title>' <<< "$page"; then
  echo "The page that the container serves is not Report Studio."
  exit 1
fi
curl --fail --silent --show-error --output /dev/null "http://localhost:$port/js/main.js"

# The settings with the secrets are given to a container when it starts, never built into the image
env_files=$(docker run --rm --entrypoint sh "$image" -c 'find / -xdev -name .env 2> /dev/null || true')
if [ -n "$env_files" ]; then
  echo "The image holds a .env file: $env_files"
  exit 1
fi
echo "The container became healthy and serves the page, and the image holds no .env file."
