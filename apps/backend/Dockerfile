# apps/backend/Dockerfile

# 1) Build
FROM maven:3.9.16-eclipse-temurin-21 AS build
WORKDIR /src

COPY pom.xml .
RUN mvn -q -DskipTests dependency:go-offline

COPY src ./src
RUN mvn -q -DskipTests package

# 2) Runtime
FROM eclipse-temurin:21.0.13.1_2-jre-alpine
WORKDIR /app

# Fixed numeric UID/GID: Kubernetes' runAsNonRoot can only verify a numeric
# USER (a name could map to root), see infra/k8s/backend.yaml.
RUN apk upgrade --no-cache \
    && apk add --no-cache curl \
    && addgroup -S -g 10001 appgroup && adduser -S -u 10001 -G appgroup appuser

COPY --from=build --chown=10001:10001 /src/target/*.jar app.jar

USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]