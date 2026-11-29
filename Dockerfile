# Build the actual Kotlin Android app. The resulting APK is copied into a
# Compose-managed volume and installed into the Android emulator container.
FROM ghcr.io/cirruslabs/android-sdk:35 AS apk-builder

WORKDIR /workspace

COPY . .

ARG SARVAM_API_KEY=
ARG SARVAM_BACKUP_API_KEY=
ENV SARVAM_API_KEY=${SARVAM_API_KEY}
ENV SARVAM_BACKUP_API_KEY=${SARVAM_BACKUP_API_KEY}
ENV JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"

RUN curl -4 -fSL https://services.gradle.org/distributions/gradle-8.9-bin.zip -o /tmp/gradle-8.9-bin.zip \
    && mkdir -p /opt/gradle \
    && unzip -q /tmp/gradle-8.9-bin.zip -d /opt/gradle \
    && rm -f /tmp/gradle-8.9-bin.zip \
    && /opt/gradle/gradle-8.9/bin/gradle --no-daemon assembleDebug \
    && mkdir -p /artifacts \
    && cp app/build/outputs/apk/debug/app-debug.apk /artifacts/loka-ai.apk

# Utility stage used by Compose to copy the APK into its named volume.
FROM alpine:3.21 AS apk-export
RUN apk add --no-cache coreutils
COPY --from=apk-builder /artifacts/loka-ai.apk /loka-ai.apk
CMD ["cp", "/loka-ai.apk", "/artifacts/loka-ai.apk"]
