#!/bin/sh
set -eu

mkdir -p /data/uploads/public /data/uploads/private
chown -R 10001:10001 /data/uploads
exec gosu 10001:10001 java -XX:MaxRAMPercentage=75.0 -jar /app/app.jar
