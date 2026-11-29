# Loka AI web preview
#
# Builds a small JVM server that runs the Android app's own Kotlin engine
# (app/src/main/kotlin: engine, safety gate, reply strings, news gateway, Sarvam client)
# and serves the phone UI on port 3000. No Android SDK, emulator or KVM required.

# ---- build ----------------------------------------------------------------
FROM gradle:8.9-jdk17 AS build
WORKDIR /src
ENV JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true" \
    GRADLE_OPTS="-Dorg.gradle.daemon=false -Dorg.gradle.welcome=never"

# Resolve the Kotlin plugin and dependencies first so code edits reuse this layer.
COPY server/settings.gradle.kts server/build.gradle.kts server/
RUN gradle -p server --quiet dependencies > /dev/null

# Shared app sources (only the Android-free packages are compiled; see server/build.gradle.kts).
COPY app/src/main/kotlin app/src/main/kotlin
COPY app/src/main/assets/loka_app_icon.svg app/src/main/assets/loka_app_icon.svg
COPY server/src server/src
RUN gradle -p server --quiet installDist

# ---- runtime --------------------------------------------------------------
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S loka && adduser -S -G loka loka \
    && mkdir -p /data && chown loka:loka /data
WORKDIR /app
COPY --from=build /src/server/build/install/loka-web /app
COPY releases/loka-ai-v1.0.apk /app/loka-ai.apk

ENV HOST=0.0.0.0 \
    PORT=3000 \
    DATA_DIR=/data \
    APK_PATH=/app/loka-ai.apk \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -Djava.net.preferIPv4Stack=true"

USER loka
EXPOSE 3000
VOLUME ["/data"]
HEALTHCHECK --interval=30s --timeout=3s --start-period=15s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:3000/healthz || exit 1

CMD ["/app/bin/loka-web"]
