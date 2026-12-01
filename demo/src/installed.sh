#!/bin/sh
# Empty version lines indicate missing or incomplete files.
cd /opt/swapper-demo 2>/dev/null || cd /
if apk info -e openjdk17-jre-headless curl gcompat >/dev/null 2>&1 && command -v java >/dev/null 2>&1; then
  echo yes
else
  echo no
fi
for entry in 'java-version java-version' 'demo.jar demo-version' 'swapper.jar swapper-version'; do
  set -- $entry
  if [ -s "$1" ] && [ -s "$2" ]; then
    printf '%s\n' "$(cat "$2")"
  else
    echo
  fi
done
