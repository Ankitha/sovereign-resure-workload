# ---------------------------------------------------------------------------
# BASELINE image — deliberately external.
#
# Both the build stage and the runtime base come from public Docker Hub, and
# dependencies resolve from public Maven Central. This is the image the
# baseline assessment scores. It looks fine until the boundary is enforced,
# at which point BOTH the rebuild path and the pull path break.
#
# Sovereign Rescue should flag this file, not just the running pod.
# ---------------------------------------------------------------------------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
# External package feed dependency: resolves from repo.maven.apache.org
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q clean package -DskipTests

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app

RUN groupadd --system app && useradd --system --gid app --uid 10001 app \
    && mkdir -p /var/backup/orders && chown -R app:app /var/backup

COPY --from=build /build/target/orders-api-1.0.0.jar /app/app.jar

# Provenance labels the workload reports back through /recovery/provenance.
ARG IMAGE_REFERENCE=docker.io/library/orders-api:baseline
ARG BUILD_SOURCE_FEED=https://repo.maven.apache.org/maven2/
ENV IMAGE_REFERENCE=${IMAGE_REFERENCE} \
    BUILD_SOURCE_FEED=${BUILD_SOURCE_FEED} \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC"

LABEL org.opencontainers.image.title="orders-api" \
      org.opencontainers.image.description="Sovereign Rescue reference workload (baseline, external supply chain)" \
      sovereignrescue.boundary="external-supply-chain" \
      sovereignrescue.base-image="docker.io/library/eclipse-temurin:17-jre-jammy" \
      sovereignrescue.package-feed="https://repo.maven.apache.org/maven2/"

USER app
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/liveness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
