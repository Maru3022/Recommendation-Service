FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app

COPY pom.xml ./
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 dependency:go-offline

COPY src/ src/
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 clean package -DskipTests

FROM eclipse-temurin:21-jre-noble
WORKDIR /app

RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends ca-certificates curl gosu \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 spring \
    && useradd --system --uid 10001 --gid spring --home-dir /app --shell /usr/sbin/nologin spring
RUN mkdir -p /data/uploads/public /data/uploads/private \
    && chown -R 10001:10001 /data/uploads

COPY --chown=10001:10001 --from=build /app/target/*-exec.jar /app/app.jar
COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
RUN chmod 0755 /usr/local/bin/docker-entrypoint.sh

EXPOSE 8026
ENTRYPOINT ["/usr/local/bin/docker-entrypoint.sh"]
