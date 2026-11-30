FROM maven:3.9.16-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS build
RUN apk upgrade --no-cache
WORKDIR /app

COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY src/ src/
RUN mvn -B -ntp clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine-3.24@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
RUN apk upgrade --no-cache && \
    addgroup -S spring && adduser -S spring -G spring
WORKDIR /app
COPY --from=build /app/target/*-exec.jar app.jar
RUN chown spring:spring /app/app.jar
USER spring
EXPOSE 8026
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget --no-verbose --tries=1 --spider http://localhost:8026/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
