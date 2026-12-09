FROM maven:3.9.12-eclipse-temurin-21 AS build
WORKDIR /app

COPY pom.xml ./
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 dependency:go-offline

COPY src/ src/
RUN mvn -B -ntp -Dmaven.wagon.http.retryHandler.count=3 clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN apk upgrade --no-cache && apk add --no-cache curl
RUN addgroup -S spring && adduser -S spring -G spring
COPY --from=build /app/target/*-exec.jar app.jar
RUN chown spring:spring /app/app.jar
USER spring
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
