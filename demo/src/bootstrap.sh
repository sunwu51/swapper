#!/bin/sh
set -eu
trap 'echo "[demo] Setup failed. Inspect the error above; retry with: sh /mnt/demo/bootstrap.sh"; echo failed > /tmp/swapper-setup-error' EXIT
rm -f /tmp/swapper-setup-error
mkdir -p /opt/swapper-demo
cd /opt/swapper-demo
printf '\n[demo] Installing Alpine OpenJDK 17 and glibc compatibility…\n'
# Signed packages are prefetched by CI and mounted by the host browser.
# Alpine's headless runtime includes jdk.attach and jdk.compiler.
apk add --no-network /mnt/demo/apk/*.apk
printf '\n[demo] Preparing latest Swapper release…\n'
if [ -f /mnt/demo/swapper.jar ]; then
  cp /mnt/demo/swapper.jar swapper.jar
else
  curl --fail --location --retry 3 --connect-timeout 30 --max-time 300 https://github.com/sunwu51/swapper/releases/latest/download/swapper.jar -o swapper.jar.tmp
  mv swapper.jar.tmp swapper.jar
fi
cp /mnt/demo/demo.jar demo.jar
# Reuse a running example after a setup retry.
if [ ! -f spring.pid ] || ! kill -0 "$(cat spring.pid)" 2>/dev/null; then
  printf '\n[demo] Starting Spring Boot on :8080…\n'
  java -Xms32m -Xmx192m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar demo.jar > spring.log 2>&1 &
  echo $! > spring.pid
fi
# Keep startup output in the webshell and wait for actual HTTP readiness.
tail -f spring.log &
tail_pid=$!
attempt=0
until curl -fsS --max-time 10 http://127.0.0.1:8080/hello; do
  if ! kill -0 "$(cat spring.pid)" 2>/dev/null; then kill "$tail_pid"; exit 1; fi
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 180 ]; then kill "$tail_pid"; echo 'Spring startup timed out'; exit 1; fi
  sleep 2
done
kill "$tail_pid" || true
printf '\n[demo] Attaching Swapper to Spring PID %s…\n' "$(cat spring.pid)"
java -Xms16m -Xmx96m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar swapper.jar "$(cat spring.pid)"
printf '\n[demo] Ready! Swapper :8000 · Spring :8080\n'
trap - EXIT
