# The API image for Cloud Run. Built by deploy/deploy-backend.sh from `./gradlew :backend:installDist` output only, so the
# build context never contains the repo (no .env, no keys). Gradle runs on the Mac because the shared module needs the
# Android SDK to configure.
FROM eclipse-temurin:21-jre-noble
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY backend/ /app/
USER app
# Small instances: cap the heap to the container, serial GC, faster start-up (C1 only) for scale-to-zero.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
EXPOSE 8080
ENTRYPOINT ["/app/bin/backend"]
