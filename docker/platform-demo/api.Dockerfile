# Build context: app/sovereign-rescue-api
# Override/pin all three images to approved mirrors for your environment.
ARG MAVEN_IMAGE=maven:3.9-eclipse-temurin-21
ARG JAVA_IMAGE=eclipse-temurin:21-jre-jammy
ARG KUBECTL_IMAGE=registry.k8s.io/kubectl:v1.34.1
FROM ${KUBECTL_IMAGE} AS kubectl
FROM ${MAVEN_IMAGE} AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package -DskipTests

FROM ${JAVA_IMAGE}
WORKDIR /app
RUN groupadd --system app && useradd --system --gid app --uid 10001 app \
    && mkdir /data && chown app:app /data
COPY --from=kubectl /bin/kubectl /usr/local/bin/kubectl
COPY --from=build /build/target/sovereign-rescue-api-1.0.0.jar /app/app.jar
ENV SERVER_PORT=8090 \
    SERVER_ADDRESS=0.0.0.0 \
    RESCUE_LIVE_ENABLED=false \
    RESCUE_CLUSTER_READ_ENABLED=false \
    RESCUE_METADATA_PATH=/data/metadata.json \
    HOME=/tmp \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
USER 10001
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
