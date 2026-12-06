FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /workspace/backend
COPY backend/gradlew backend/settings.gradle backend/build.gradle ./
COPY backend/gradle ./gradle
RUN chmod +x gradlew
COPY backend/src ./src
COPY demo ../demo
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar receiverDistribution

FROM eclipse-temurin:21-jre-jammy AS runtime
WORKDIR /app
LABEL dev.flowhook.signing-keys="1"
RUN groupadd --gid 10001 flowhook && useradd --uid 10001 --gid flowhook --no-create-home flowhook \
    && mkdir /app/.local /app/protection /app/receiver-keys \
    && chown 10001:10001 /app/.local /app/protection /app/receiver-keys
USER 10001:10001

FROM runtime AS receiver
COPY --from=builder /workspace/backend/build/receiver-distribution /app/receiver
ENV RECEIVER_BIND_ADDRESS=0.0.0.0
EXPOSE 9090
ENTRYPOINT ["java", "-cp", "/app/receiver/classes:/app/receiver/lib/*", "Receiver"]

FROM runtime AS app
COPY --from=builder /workspace/backend/build/libs/flowhook-*.jar /app/flowhook.jar
ENV SERVER_ADDRESS=0.0.0.0
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/flowhook.jar"]
