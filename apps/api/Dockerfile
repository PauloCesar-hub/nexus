# syntax=docker/dockerfile:1

# Base images pinned by digest (ADR-059): a tag can be re-pointed; Dependabot keeps the digests fresh.
FROM eclipse-temurin:25-jdk-alpine@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78 AS build
WORKDIR /workspace
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -B dependency:go-offline
COPY src/ src/
RUN ./mvnw -B package -DskipTests

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
# Apply Alpine security fixes for these runtime libraries while the Temurin base still ships older versions.
RUN apk upgrade --no-cache libexpat zlib \
    && addgroup -S nexus \
    && adduser -S nexus -G nexus
WORKDIR /app
COPY --from=build /workspace/target/nexus-api-*.jar app.jar
USER nexus
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
