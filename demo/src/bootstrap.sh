#!/bin/sh
set -eu
trap 'echo "[demo] Setup failed. Inspect the error above; retry with: sh /mnt/demo/bootstrap.sh"; echo failed > /tmp/swapper-setup-error' EXIT
rm -f /tmp/swapper-setup-error
mkdir -p /opt/swapper-demo
cd /opt/swapper-demo
install_file() {
  cp "$1" "$2.tmp"
  mv "$2.tmp" "$2"
}
if [ -f /mnt/demo/java-version ]; then
  printf '\n[demo] Installing Alpine OpenJDK 17 and glibc compatibility…\n'
  apk add --no-network /mnt/demo/apk/*.apk
  install_file /mnt/demo/java-version java-version
else
  printf '\n[demo] Reusing installed Java…\n'
fi

if [ -f /mnt/demo/demo.jar ]; then
  install_file /mnt/demo/demo.jar demo.jar
  install_file /mnt/demo/demo-version demo-version
fi
if [ -f /mnt/demo/swapper.jar ]; then
  install_file /mnt/demo/swapper.jar swapper.jar
  install_file /mnt/demo/swapper-version swapper-version
elif [ -f /mnt/demo/swapper-download-url ]; then
  printf '\n[demo] Downloading the updated Swapper release through Wisp…\n'
  if curl --fail --location --retry 3 --connect-timeout 30 --max-time 300 "$(cat /mnt/demo/swapper-download-url)" -o swapper.jar.tmp; then
    mv swapper.jar.tmp swapper.jar
    install_file /mnt/demo/swapper-version swapper-version
  elif [ -s swapper.jar ]; then
    printf '\n[demo] Update unavailable; using the installed Swapper release.\n'
  else
    exit 1
  fi
else
  printf '\n[demo] Reusing installed Swapper…\n'
fi
test -s demo.jar && test -s swapper.jar
sync
# A persisted PID file can refer to an unrelated process after a reboot.
pid=$(cat spring.pid 2>/dev/null || true)
if [ -z "$pid" ] || ! grep -zqx 'demo.jar' "/proc/$pid/cmdline" 2>/dev/null; then
  printf '\n[demo] Starting Spring Boot on :8080…\n'
  java -Xms32m -Xmx192m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar demo.jar > spring.log 2>&1 &
  echo $! > spring.pid
fi
# Keep startup output in the webshell and wait for actual HTTP readiness.
tail -f spring.log &
tail_pid=$!
attempt=0
until curl -fs --max-time 10 http://127.0.0.1:8080/hello; do
  if ! kill -0 "$(cat spring.pid)" 2>/dev/null; then kill "$tail_pid"; exit 1; fi
  attempt=$((attempt + 1))
  if [ "$attempt" -ge 180 ]; then kill "$tail_pid"; echo 'Spring startup timed out'; exit 1; fi
  sleep 2
done
kill "$tail_pid" || true
if ! curl -fs --max-time 5 http://127.0.0.1:8000/ >/dev/null; then
  printf '\n[demo] Attaching Swapper to Spring PID %s…\n' "$(cat spring.pid)"
  java -Xms16m -Xmx96m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -jar swapper.jar "$(cat spring.pid)"
fi
printf '\n[demo] Ready! Swapper :8000 · Spring :8080\n'
trap - EXIT
