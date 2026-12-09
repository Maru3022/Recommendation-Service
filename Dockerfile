FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app

COPY pom.xml ./
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 dependency:go-offline

COPY src/ src/
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN apk upgrade --no-cache && apk add --no-cache curl
RUN addgroup -S -g 10001 spring && adduser -S -D -H -u 10001 -G spring spring
COPY --chown=10001:10001 --from=build /app/target/*-exec.jar app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
